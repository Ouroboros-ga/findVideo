"""Platform detection and unified media parse entrypoint."""

from __future__ import annotations

from urllib.parse import urlparse

from app.config import Settings
from app.models import ParseResult, Platform
from app.parsers.base import ParseError
from app.parsers.bilibili_parser import parse_bilibili
from app.parsers.douyin_parser import parse_douyin
from app.parsers.x_parser import parse_x
from app.parsers.xiaohongshu_parser import parse_xiaohongshu
from app.parsers.youtube_parser import parse_youtube
from app.token_store import TokenStore
from app.utils import extract_url


def detect_platform(url: str) -> Platform | None:
    """Detect one of the 5 supported platforms from a URL host."""
    host = urlparse(url).netloc.lower().split(":", 1)[0]
    if host.startswith("www."):
        host = host[4:]

    if host in {"x.com", "twitter.com", "mobile.x.com", "mobile.twitter.com", "fxtwitter.com", "vxtwitter.com", "t.co"}:
        return "x"
    if host in {"youtube.com", "m.youtube.com", "music.youtube.com", "youtu.be"}:
        return "youtube"
    if host in {"bilibili.com", "m.bilibili.com", "t.bilibili.com", "b23.tv", "bili2233.cn"}:
        return "bilibili"
    if host in {"douyin.com", "v.douyin.com", "iesdouyin.com", "v.iesdouyin.com"} or host.endswith(".douyin.com"):
        return "douyin"
    if host in {"xiaohongshu.com", "xhslink.com", "xhslink.cn"} or host.endswith(".xiaohongshu.com"):
        return "xiaohongshu"
    return None


async def parse_media(raw_text: str, settings: Settings, token_store: TokenStore) -> ParseResult:
    """Extract URL from share text, detect platform, and dispatch to the corresponding parser."""
    url = extract_url(raw_text)
    platform = detect_platform(url)
    if platform is None:
        raise ParseError(
            "暂不支持该链接平台。目前支持：X (Twitter)、YouTube、哔哩哔哩、抖音、小红书。",
            status_code=400,
        )

    if platform == "x":
        return await parse_x(url, settings, token_store)
    if platform == "youtube":
        return await parse_youtube(url, settings, token_store)
    if platform == "bilibili":
        return await parse_bilibili(url, settings, token_store)
    if platform == "douyin":
        return await parse_douyin(url, settings, token_store)
    return await parse_xiaohongshu(url, settings, token_store)
