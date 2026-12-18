"""Tests for streaming media proxy, Range 206, Chinese filenames, and zipstream-ng batch ZIP."""

from __future__ import annotations

import io
import zipfile

import httpx
import respx

from app.token_store import MediaResource


@respx.mock
def test_media_preview_range_and_download_chinese_filename(auth_client):
    store = auth_client.app.state.token_store
    token = store.register(
        MediaResource(
            url="https://cdn.example.com/assets/video.mp4",
            filename="中文标题_测试.mp4",
            ext="mp4",
            media_type="video",
            headers={"Referer": "https://www.bilibili.com/"},
        )
    )

    route = respx.get("https://cdn.example.com/assets/video.mp4").mock(
        return_value=httpx.Response(
            206,
            content=b"0123456789",
            headers={
                "Content-Type": "video/mp4",
                "Content-Range": "bytes 0-9/100",
                "Accept-Ranges": "bytes",
            },
        )
    )

    preview = auth_client.get(f"/api/media/{token}", headers={"Range": "bytes=0-9"})
    assert preview.status_code == 206
    assert preview.content == b"0123456789"
    assert preview.headers["content-range"] == "bytes 0-9/100"
    assert route.calls.last.request.headers["referer"] == "https://www.bilibili.com/"

    dl = auth_client.get(f"/api/download/{token}")
    assert dl.status_code == 206
    disp = dl.headers["content-disposition"]
    assert disp.startswith("attachment;")
    assert "UTF-8''" in disp


@respx.mock
def test_batch_zip_streaming_with_duplicate_names(auth_client):
    store = auth_client.app.state.token_store
    t1 = store.register(
        MediaResource(
            url="https://cdn.example.com/1.jpg",
            filename="图集.jpg",
            ext="jpg",
            media_type="image",
        )
    )
    t2 = store.register(
        MediaResource(
            url="https://cdn.example.com/2.jpg",
            filename="图集.jpg",
            ext="jpg",
            media_type="image",
        )
    )
    t3 = store.register(
        MediaResource(
            url="https://cdn.example.com/bgm.mp3",
            filename="图集_BGM.mp3",
            ext="mp3",
            media_type="audio",
        )
    )

    respx.get("https://cdn.example.com/1.jpg").mock(return_value=httpx.Response(200, content=b"IMG_ONE"))
    respx.get("https://cdn.example.com/2.jpg").mock(return_value=httpx.Response(200, content=b"IMG_TWO"))
    respx.get("https://cdn.example.com/bgm.mp3").mock(return_value=httpx.Response(200, content=b"BGM_DATA"))

    resp = auth_client.post(
        "/api/download/batch",
        json={"tokens": [t1, t2, t3], "archive_name": "拾光测试包"},
    )
    assert resp.status_code == 200
    assert resp.headers["content-type"] == "application/zip"

    zf = zipfile.ZipFile(io.BytesIO(resp.content))
    names = sorted(zf.namelist())
    assert names == ["图集 (2).jpg", "图集.jpg", "图集_BGM.mp3"]
    assert zf.read("图集.jpg") == b"IMG_ONE"
    assert zf.read("图集 (2).jpg") == b"IMG_TWO"
    assert zf.read("图集_BGM.mp3") == b"BGM_DATA"
