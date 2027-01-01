from __future__ import annotations

import json
import re

import httpx
from fastapi import APIRouter, Depends, HTTPException, Request, Response, status
from fastapi.responses import RedirectResponse, StreamingResponse

from ..deps import AppServices, get_services

router = APIRouter(tags=["proxy"])

HOP_BY_HOP_HEADERS = {
    "connection",
    "keep-alive",
    "proxy-authenticate",
    "proxy-authorization",
    "te",
    "trailers",
    "transfer-encoding",
    "upgrade",
    "host",
    "content-length",
    "accept-encoding",
}

_BASE_TAG_RE = re.compile(r'(<base\b[^>]*\bhref\s*=\s*)(["\'])/\2', re.IGNORECASE)
_HEAD_OPEN_RE = re.compile(r"(<head\b[^>]*>)", re.IGNORECASE)
_CSS_URL_RE = re.compile(r'url\(\s*(["\']?)(/(?!/)[^)\'"]+)\1\s*\)', re.IGNORECASE)


def _rewrite_path_for_prefix(path: str, prefix: str) -> str:
    if not path.startswith("/") or path.startswith("//"):
        return path
    if path == prefix or path.startswith(f"{prefix}/") or path.startswith("/sso/"):
        return path
    return f"{prefix}{path}"


def _build_subpath_shim(prefix: str) -> str:
    prefix_js = json.dumps(prefix)
    importmap_json = json.dumps(
        {"imports": {f"{prefix}/": f"{prefix}/", "/": f"{prefix}/"}},
        separators=(",", ":"),
    )
    return (
        f'<script type="importmap" data-sb-importmap="1">{importmap_json}</script>'
        '<script data-sb-subpath-shim="1">'
        "(function(){"
        f"var P={prefix_js},PS=P+'/';"
        "function rw(u){"
        "if(typeof u!=='string'||!u)return u;"
        "if(u.charCodeAt(0)===47){"
        "if(u.charCodeAt(1)===47)return u;"
        "if(u===P||u.indexOf(PS)===0||u.indexOf('/sso/')===0)return u;"
        "return P+u;}"
        "var o=location.origin;"
        "if(u.indexOf(o+'/')===0){"
        "var r=u.slice(o.length);"
        "if(r===P||r.indexOf(PS)===0||r.indexOf('/sso/')===0)return u;"
        "return o+P+r;}"
        "return u;}"
        "function rwCss(v){"
        "if(typeof v!=='string'||v.indexOf('url(')===-1)return v;"
        "return v.replace(/url\\(\\s*(['\"]?)(\\/(?!\\/)[^)'\"]+)\\1\\s*\\)/gi,function(m,q,p){return 'url('+q+rw(p)+q+')';});}"
        "function rwHtml(h){"
        "if(typeof h!=='string'||h.indexOf('<')===-1)return h;"
        "return h.replace(/<[^>]+>/g,function(t){"
        "return t.replace(/(\\s(?:src|href|action|poster)\\s*=\\s*)(['\"])(\\/(?!\\/)[^'\"]*)\\2/gi,function(m,a,q,p){return a+q+rw(p)+q;});});}"
        "var of=window.fetch;"
        "if(of){window.fetch=function(i,n){"
        "if(typeof i==='string'){i=rw(i);}"
        "else if(typeof URL!=='undefined'&&i instanceof URL){i=new URL(rw(i.href));}"
        "else if(typeof Request!=='undefined'&&i instanceof Request){var nu=rw(i.url);if(nu!==i.url)i=new Request(nu,i);}"
        "return of.call(this,i,n);};}"
        "var oo=XMLHttpRequest.prototype.open;"
        "XMLHttpRequest.prototype.open=function(m,u){"
        "if(typeof u==='string')arguments[1]=rw(u);"
        "else if(typeof URL!=='undefined'&&u instanceof URL)arguments[1]=rw(u.href);"
        "return oo.apply(this,arguments);};"
        "if(window.EventSource){var OES=window.EventSource;"
        "window.EventSource=function(u,c){return new OES(typeof u==='string'?rw(u):u,c);};"
        "window.EventSource.prototype=OES.prototype;}"
        "if(window.WebSocket){var OWS=window.WebSocket;"
        "window.WebSocket=function(u,p){"
        "if(typeof u==='string'){"
        "var wo=(location.protocol==='https:'?'wss://':'ws://')+location.host;"
        "if(u.indexOf(wo+'/')===0){var r=u.slice(wo.length);if(r!==P&&r.indexOf(PS)!==0)u=wo+P+r;}}"
        "return p!==undefined?new OWS(u,p):new OWS(u);};"
        "window.WebSocket.prototype=OWS.prototype;}"
        "if(navigator.sendBeacon){var ob=navigator.sendBeacon.bind(navigator);"
        "navigator.sendBeacon=function(u,d){return ob(typeof u==='string'?rw(u):u,d);};}"
        "var osa=Element.prototype.setAttribute;"
        "Element.prototype.setAttribute=function(k,v){"
        "if(typeof k==='string'&&typeof v==='string'){"
        "var l=k.toLowerCase();"
        "if(l==='src'||l==='href'||l==='action'||l==='poster')v=rw(v);"
        "else if(l==='style')v=rwCss(v);}"
        "return osa.call(this,k,v);};"
        "function pp(pr,k){if(!pr)return;var d=Object.getOwnPropertyDescriptor(pr,k);"
        "if(!d||!d.set||!d.configurable)return;"
        "Object.defineProperty(pr,k,{configurable:true,enumerable:d.enumerable,get:d.get,"
        "set:function(v){return d.set.call(this,typeof v==='string'?rw(v):v);}});}"
        "pp(HTMLImageElement.prototype,'src');pp(HTMLScriptElement.prototype,'src');"
        "pp(HTMLLinkElement.prototype,'href');pp(HTMLMediaElement.prototype,'src');"
        "pp(HTMLSourceElement.prototype,'src');pp(HTMLIFrameElement.prototype,'src');"
        "pp(HTMLFormElement.prototype,'action');"
        "var osp=CSSStyleDeclaration.prototype.setProperty;"
        "CSSStyleDeclaration.prototype.setProperty=function(k,v,p){return osp.call(this,k,typeof v==='string'?rwCss(v):v,p);};"
        "['backgroundImage','background','mask','maskImage'].forEach(function(k){"
        "var d=Object.getOwnPropertyDescriptor(CSSStyleDeclaration.prototype,k);"
        "if(d&&d.set&&d.configurable){Object.defineProperty(CSSStyleDeclaration.prototype,k,{configurable:true,enumerable:d.enumerable,get:d.get,"
        "set:function(v){return d.set.call(this,typeof v==='string'?rwCss(v):v);}});}});"
        "var ih=Object.getOwnPropertyDescriptor(Element.prototype,'innerHTML');"
        "if(ih&&ih.set&&ih.configurable){Object.defineProperty(Element.prototype,'innerHTML',{configurable:true,enumerable:ih.enumerable,get:ih.get,"
        "set:function(v){return ih.set.call(this,typeof v==='string'?rwHtml(v):v);}});}"
        "var oah=Element.prototype.insertAdjacentHTML;"
        "if(oah){Element.prototype.insertAdjacentHTML=function(p,t){return oah.call(this,p,typeof t==='string'?rwHtml(t):t);};}"
        "})();"
        "</script>"
    )


def _rewrite_html(html: str, prefix: str) -> str:
    # 1. Rewrite <base href="/"> -> <base href="/prefix/">
    html = _BASE_TAG_RE.sub(lambda m: f"{m.group(1)}{m.group(2)}{prefix}/{m.group(2)}", html)

    # 2. Rewrite root-relative src/href/action/poster attributes inside tags
    attr_re = re.compile(r'(\b(?:src|href|action|poster)\s*=\s*)(["\'])(/(?!/)[^"\']*)\2', re.IGNORECASE)

    def _attr_sub(m: re.Match[str]) -> str:
        rewritten = _rewrite_path_for_prefix(m.group(3), prefix)
        return f"{m.group(1)}{m.group(2)}{rewritten}{m.group(2)}"

    html = attr_re.sub(_attr_sub, html)

    # 3. Inject subpath runtime shim as the first script in <head>
    shim = _build_subpath_shim(prefix)
    if _HEAD_OPEN_RE.search(html):
        html = _HEAD_OPEN_RE.sub(lambda m: f"{m.group(1)}{shim}", html, count=1)
    else:
        html = shim + html
    return html


def _rewrite_css(css: str, prefix: str) -> str:
    return _CSS_URL_RE.sub(
        lambda m: f"url({m.group(1)}{_rewrite_path_for_prefix(m.group(2), prefix)}{m.group(1)})",
        css,
    )


def _should_rewrite_js(prefix: str, upstream_path: str) -> bool:
    clean = upstream_path.lstrip("/")
    if prefix == "/novel" and clean.startswith("assets/index-") and clean.endswith(".js"):
        return True
    if prefix == "/tavern" and clean == "scripts/login.js":
        return True
    return False


def _rewrite_js(js: str, prefix: str, upstream_path: str) -> str:
    clean = upstream_path.lstrip("/")
    if prefix == "/novel" and clean.startswith("assets/index-") and clean.endswith(".js"):
        if "basename:" not in js and "future:{v7_startTransition:" in js:
            js = js.replace(
                "future:{v7_startTransition:",
                f'basename:"{prefix}",future:{{v7_startTransition:',
                1,
            )
        js = js.replace('window.location.href="/login"', f'window.location.href="{prefix}/login"')
        js = js.replace("window.location.href=`/login", f"window.location.href=`{prefix}/login")
        js = js.replace('window.location.pathname!=="/login"', f'window.location.pathname!=="{prefix}/login"')
        js = js.replace('r==="/login"||r==="/auth/', f'r==="{prefix}/login"||r==="{prefix}/auth/')
    elif prefix == "/tavern" and clean == "scripts/login.js":
        js = js.replace("currentUrl.pathname = '/';", f"currentUrl.pathname = '{prefix}/';")
        js = js.replace('currentUrl.pathname = "/";', f'currentUrl.pathname = "{prefix}/";')
    return js


def _may_be_rewritten_request(prefix: str, upstream_path: str) -> bool:
    clean = upstream_path.lstrip("/")
    if not clean or clean.endswith("/") or clean.endswith(".html") or clean.endswith(".css"):
        return True
    if _should_rewrite_js(prefix, clean):
        return True
    # SPA routes without file extension (e.g. /login, /projects)
    last_seg = clean.rsplit("/", 1)[-1]
    return "." not in last_seg


async def _forward_stream(
    request: Request,
    base_url: str,
    transport: httpx.AsyncBaseTransport | None,
    upstream_path: str,
    extra_headers: dict[str, str] | None = None,
    error_label: str = "upstream",
    subpath_prefix: str = "",
) -> Response:
    if subpath_prefix and request.url.path == subpath_prefix and request.method in {"GET", "HEAD"}:
        target = f"{subpath_prefix}/"
        if request.url.query:
            target = f"{target}?{request.url.query}"
        return RedirectResponse(url=target, status_code=status.HTTP_302_FOUND)

    target_path = "/" + upstream_path.lstrip("/")
    query = request.url.query
    if query:
        target_path = f"{target_path}?{query}"

    strip_conditional = bool(subpath_prefix and _may_be_rewritten_request(subpath_prefix, upstream_path))
    fwd_headers = {
        k: v
        for k, v in request.headers.items()
        if k.lower() not in HOP_BY_HOP_HEADERS
        and not (strip_conditional and k.lower() in {"if-none-match", "if-modified-since"})
    }
    # Always request uncompressed upstream payloads over local/Docker transport so httpx never
    # emits undecodable Brotli/Zstd bytes when content-encoding is stripped.
    fwd_headers["Accept-Encoding"] = "identity"
    if extra_headers:
        fwd_headers.update(extra_headers)
    fwd_headers.setdefault("X-Forwarded-Proto", request.url.scheme)
    if "host" in request.headers:
        fwd_headers.setdefault("X-Forwarded-Host", request.headers["host"])

    body = await request.body()
    client = httpx.AsyncClient(base_url=base_url, transport=transport, timeout=None)
    try:
        upstream_req = client.build_request(
            method=request.method,
            url=target_path,
            headers=fwd_headers,
            content=body,
        )
        upstream_resp = await client.send(upstream_req, stream=True)
    except Exception as exc:
        await client.aclose()
        raise HTTPException(
            status_code=status.HTTP_502_BAD_GATEWAY,
            detail=f"{error_label} upstream error: {exc}",
        ) from exc

    resp_headers: dict[str, str] = {}
    for k, v in upstream_resp.headers.items():
        kl = k.lower()
        if kl in HOP_BY_HOP_HEADERS or kl in {"set-cookie", "content-encoding"}:
            continue
        if subpath_prefix and kl == "location":
            v = _rewrite_path_for_prefix(v, subpath_prefix)
        resp_headers[k] = v

    content_type = (upstream_resp.headers.get("content-type") or "").lower()
    is_html = bool(subpath_prefix and "text/html" in content_type and request.method != "HEAD")
    is_css = bool(subpath_prefix and "text/css" in content_type and request.method != "HEAD")
    is_patched_js = bool(
        subpath_prefix
        and _should_rewrite_js(subpath_prefix, upstream_path)
        and ("javascript" in content_type or "ecmascript" in content_type)
        and request.method != "HEAD"
    )

    if is_html or is_css or is_patched_js:
        try:
            raw_bytes = await upstream_resp.aread()
        finally:
            await upstream_resp.aclose()
            await client.aclose()

        text = raw_bytes.decode("utf-8", errors="replace")
        if is_html:
            text = _rewrite_html(text, subpath_prefix)
        elif is_css:
            text = _rewrite_css(text, subpath_prefix)
        elif is_patched_js:
            text = _rewrite_js(text, subpath_prefix, upstream_path)

        cleaned_headers = {
            k: v
            for k, v in resp_headers.items()
            if k.lower() not in {"etag", "last-modified", "content-type"}
        }
        if is_html:
            cleaned_headers["Cache-Control"] = "no-cache"

        response = Response(
            content=text.encode("utf-8"),
            status_code=upstream_resp.status_code,
            headers=cleaned_headers,
            media_type=upstream_resp.headers.get("content-type"),
        )
        for sc in upstream_resp.headers.get_list("set-cookie"):
            response.headers.append("set-cookie", sc)
        return response

    async def _stream():
        try:
            async for chunk in upstream_resp.aiter_bytes():
                yield chunk
        finally:
            await upstream_resp.aclose()
            await client.aclose()

    response = StreamingResponse(
        _stream(),
        status_code=upstream_resp.status_code,
        headers=resp_headers,
        media_type=upstream_resp.headers.get("content-type"),
    )
    for sc in upstream_resp.headers.get_list("set-cookie"):
        response.headers.append("set-cookie", sc)
    return response


async def _proxy_to_mumu(request: Request, upstream_path: str, services: AppServices) -> Response:
    cookie_val = request.cookies.get(services.settings.slot_cookie_name, "")
    slot_payload = services.tokens.verify_slot_cookie(cookie_val)
    if not slot_payload:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Missing, invalid, or expired novel slot cookie",
        )

    base_url = services.clients.mumu.base_url_for_slot(slot_payload.slot)
    transport = services.clients.mumu.transport_for_slot(slot_payload.slot)
    subpath_prefix = "" if services.settings.novel_public_base_url else "/novel"
    return await _forward_stream(
        request=request,
        base_url=base_url,
        transport=transport,
        upstream_path=upstream_path,
        extra_headers={
            "X-StoryBridge-Account": slot_payload.account_id,
            "X-StoryBridge-Slot": str(slot_payload.slot),
        },
        error_label=f"MuMuAINovel slot {slot_payload.slot}",
        subpath_prefix=subpath_prefix,
    )


@router.api_route(
    "/novel",
    methods=["GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "HEAD"],
)
@router.api_route(
    "/novel/{path:path}",
    methods=["GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "HEAD"],
)
async def novel_slot_proxy(
    request: Request,
    path: str = "",
    services: AppServices = Depends(get_services),
) -> Response:
    return await _proxy_to_mumu(request, path, services)


@router.api_route(
    "/tavern",
    methods=["GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "HEAD"],
)
@router.api_route(
    "/tavern/{path:path}",
    methods=["GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "HEAD"],
)
async def local_tavern_proxy(
    request: Request,
    path: str = "",
    services: AppServices = Depends(get_services),
) -> Response:
    """Transparent SillyTavern proxy preserving Cookie & CSRF headers in single-host mode."""
    subpath_prefix = "" if services.settings.tavern_public_base_url else "/tavern"
    return await _forward_stream(
        request=request,
        base_url=services.clients.sillytavern.base_url,
        transport=services.clients.sillytavern.transport,
        upstream_path=path,
        error_label="SillyTavern",
        subpath_prefix=subpath_prefix,
    )
