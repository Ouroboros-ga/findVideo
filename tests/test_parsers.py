"""Comprehensive mocked tests for all 5 platform parsers."""

from __future__ import annotations

import json

import httpx
import pytest
import respx

from app.parsers import x_parser, youtube_parser, bilibili_parser


@respx.mock
def test_parse_x_multi_photo_and_video_via_tco(auth_client):
    respx.get("https://t.co/abc123").mock(
        return_value=httpx.Response(
            302,
            headers={"Location": "https://x.com/alice/status/189999999999"},
        )
    )
    respx.get("https://x.com/alice/status/189999999999").mock(
        return_value=httpx.Response(200, text="ok")
    )
    respx.get("https://api.fxtwitter.com/alice/status/189999999999").mock(
        return_value=httpx.Response(
            200,
            json={
                "code": 200,
                "tweet": {
                    "text": "测试多图与视频混发 https://t.co/abc123",
                    "author": {"name": "Alice", "screen_name": "alice"},
                    "media": {
                        "photos": [
                            {"url": "https://pbs.twimg.com/media/IMG1?format=jpg&name=small", "width": 1000, "height": 1000},
                            {"url": "https://pbs.twimg.com/media/IMG2.png", "width": 1200, "height": 900},
                        ],
                        "videos": [
                            {
                                "type": "video",
                                "thumbnail_url": "https://pbs.twimg.com/ext_tw_video_thumb/1/img/thumb.jpg",
                                "duration": 27.5,
                                "width": 1280,
                                "height": 720,
                                "variants": [
                                    {"url": "https://video.twimg.com/ext_tw_video/1/pu/vid/avc1/640x360/a.mp4", "bitrate": 832000, "content_type": "video/mp4"},
                                    {"url": "https://video.twimg.com/ext_tw_video/1/pu/vid/avc1/1280x720/b.mp4", "bitrate": 2176000, "content_type": "video/mp4"},
                                ],
                            }
                        ],
                    },
                },
            },
        )
    )

    resp = auth_client.post("/api/parse", json={"text": "看看这个 https://t.co/abc123"})
    assert resp.status_code == 200
    data = resp.json()
    assert data["platform"] == "x"
    assert data["content_kind"] == "mixed"
    assert data["title"] == "测试多图与视频混发"
    assert len(data["images"]) == 2
    assert len(data["videos"]) == 2
    assert "720P" in data["videos"][0]["label"]

    store = auth_client.app.state.token_store
    img1_res = store.get(data["images"][0]["token"])
    assert img1_res is not None
    assert "name=orig" in img1_res.url


@respx.mock
def test_parse_x_quote_tweet_fallback(auth_client):
    respx.get("https://api.fxtwitter.com/bob/status/2001").mock(
        return_value=httpx.Response(
            200,
            json={
                "code": 200,
                "tweet": {
                    "text": "转发这条推文",
                    "author": {"name": "Bob", "screen_name": "bob"},
                    "media": {},
                    "quote": {
                        "text": "被引用原图",
                        "author": {"name": "Carol", "screen_name": "carol"},
                        "media": {
                            "photos": [{"url": "https://pbs.twimg.com/media/Q1.jpg"}]
                        },
                    },
                },
            },
        )
    )

    resp = auth_client.post("/api/parse", json={"text": "https://x.com/bob/status/2001"})
    assert resp.status_code == 200
    data = resp.json()
    assert len(data["images"]) == 1
    assert "引用推文" in (data["notice"] or "")


def test_parse_youtube_and_shorts(auth_client, monkeypatch: pytest.MonkeyPatch):
    def fake_extract(url, settings):
        return {
            "webpage_url": url,
            "title": "Demo 4K Video",
            "uploader": "CreatorChannel",
            "duration": 125,
            "thumbnails": [
                {"url": "https://i.ytimg.com/vi/abc/hqdefault.jpg", "width": 480, "height": 360},
                {"url": "https://i.ytimg.com/vi/abc/maxresdefault.jpg", "width": 1280, "height": 720},
            ],
            "formats": [
                {"url": "https://rr1.googlevideo.com/720p.mp4", "ext": "mp4", "height": 720, "vcodec": "avc1", "acodec": "mp4a", "filesize": 12_000_000},
                {"url": "https://rr1.googlevideo.com/1080p.mp4", "ext": "mp4", "height": 1080, "vcodec": "avc1", "acodec": "none", "filesize": 25_000_000},
                {"url": "https://rr1.googlevideo.com/audio.m4a", "ext": "m4a", "vcodec": "none", "acodec": "mp4a", "abr": 128, "filesize": 2_000_000},
            ],
        }

    monkeypatch.setattr(youtube_parser, "_extract_youtube_info", fake_extract)

    resp = auth_client.post("/api/parse", json={"text": "https://www.youtube.com/shorts/xyz123"})
    assert resp.status_code == 200
    data = resp.json()
    assert data["platform"] == "youtube"
    assert data["content_kind_label"] == "YouTube Shorts"
    assert len(data["images"]) == 1
    assert len(data["videos"]) >= 2
    assert len(data["audios"]) == 1
    assert data["audios"][0]["ext"] == "m4a"


@respx.mock
def test_parse_bilibili_dynamic_gallery_strips_resize_suffix(auth_client):
    respx.get("https://api.bilibili.com/x/polymer/web-dynamic/v1/detail?id=99887766").mock(
        return_value=httpx.Response(
            200,
            json={
                "code": 0,
                "data": {
                    "item": {
                        "modules": {
                            "module_author": {"name": "B站画师", "face": "https://i0.hdslb.com/face.jpg"},
                            "module_dynamic": {
                                "desc": {"text": "今日份插画合集"},
                                "major": {
                                    "type": "MAJOR_TYPE_OPUS",
                                    "opus": {
                                        "title": "插画原图集",
                                        "pics": [
                                            {"url": "http://i0.hdslb.com/bfs/new_dyn/pic1.jpg@1080w_1080h.webp"},
                                            {"url": "//i0.hdslb.com/bfs/new_dyn/pic2.png@600w.avif"},
                                        ],
                                    },
                                },
                            },
                        }
                    }
                },
            },
        )
    )

    resp = auth_client.post("/api/parse", json={"text": "https://www.bilibili.com/opus/99887766"})
    assert resp.status_code == 200
    data = resp.json()
    assert data["platform"] == "bilibili"
    assert data["content_kind"] == "gallery"
    assert len(data["images"]) == 2

    store = auth_client.app.state.token_store
    res1 = store.get(data["images"][0]["token"])
    assert res1 is not None
    assert res1.url == "https://i0.hdslb.com/bfs/new_dyn/pic1.jpg"
    assert res1.headers.get("Referer") == "https://www.bilibili.com/"


@respx.mock
def test_parse_bilibili_b23_video(auth_client, monkeypatch: pytest.MonkeyPatch):
    respx.get("https://b23.tv/short1").mock(
        return_value=httpx.Response(302, headers={"Location": "https://www.bilibili.com/video/BV1Test12345"})
    )
    respx.get("https://www.bilibili.com/video/BV1Test12345").mock(
        return_value=httpx.Response(200, text="ok")
    )

    monkeypatch.setattr(
        bilibili_parser,
        "_extract_ytdlp_bili",
        lambda url, settings: {
            "webpage_url": url,
            "title": "B站测试视频",
            "uploader": "UP主",
            "duration": 60,
            "thumbnail": "http://i0.hdslb.com/cover.jpg@480w.jpg",
            "formats": [
                {"url": "https://upos.bilivideo.com/720.mp4", "height": 720, "vcodec": "avc1", "acodec": "mp4a"},
                {"url": "https://upos.bilivideo.com/1080.m4s", "height": 1080, "vcodec": "avc1", "acodec": "none"},
                {"url": "https://upos.bilivideo.com/audio.m4s", "vcodec": "none", "acodec": "mp4a", "abr": 192},
            ],
        },
    )

    resp = auth_client.post("/api/parse", json={"text": "https://b23.tv/short1"})
    assert resp.status_code == 200
    data = resp.json()
    assert data["platform"] == "bilibili"
    assert data["content_kind"] == "video"
    assert len(data["videos"]) == 3
    assert "1080P" in data["videos"][0]["label"]
    assert len(data["audios"]) == 1


@respx.mock
def test_parse_douyin_slideshow_decomposes_images_and_bgm(auth_client):
    respx.get("https://v.douyin.com/dySlide/").mock(
        return_value=httpx.Response(302, headers={"Location": "https://www.douyin.com/note/7345678901234567890"})
    )
    respx.get("https://www.douyin.com/note/7345678901234567890").mock(
        return_value=httpx.Response(200, text="ok")
    )

    router_data = {
        "loaderData": {
            "video_(id)/page": {
                "videoInfoRes": {
                    "item_list": [
                        {
                            "desc": "春日摄影图文分享",
                            "author": {"nickname": "摄影君"},
                            "images": [
                                {"url_list": ["https://p3.douyinpic.com/img1.webp", "https://p3.douyinpic.com/img1.jpeg"], "width": 1080, "height": 1440},
                                {
                                    "url_list": ["https://p3.douyinpic.com/img2.jpeg"],
                                    "video": {"play_addr": {"url_list": ["https://v26.douyinvod.com/live2.mp4"]}},
                                },
                            ],
                            "music": {
                                "title": "City Pop BGM",
                                "play_url": {"url_list": ["https://sf3.douyinstatic.com/bgm.mp3"]},
                            },
                        }
                    ]
                }
            }
        }
    }
    html = f"<html><script>window._ROUTER_DATA = {json.dumps(router_data)}</script></html>"
    respx.get("https://www.iesdouyin.com/share/video/7345678901234567890/").mock(
        return_value=httpx.Response(200, text=html)
    )

    resp = auth_client.post("/api/parse", json={"text": "8.9 复制打开抖音 https://v.douyin.com/dySlide/ "})
    assert resp.status_code == 200
    data = resp.json()
    assert data["platform"] == "douyin"
    assert data["content_kind"] == "slideshow"
    assert "图文 + BGM" in data["content_kind_label"]
    assert len(data["images"]) == 2
    assert data["images"][1]["type"] == "live_photo"
    assert data["images"][1]["live_video_download_url"] is not None


@respx.mock
def test_parse_xiaohongshu_xhslink_cn_mobile_notedata_preserves_encoded_token(auth_client):
    encoded_target = (
        "https://www.xiaohongshu.com/discovery/item/674051740000000007027a15"
        "?xsec_token=CBgeL8Dxd1ZWBhwq%3D%3D&xsec_source=app_share"
    )
    respx.get("http://xhslink.cn/o/testShort").mock(
        return_value=httpx.Response(302, headers={"Location": encoded_target})
    )

    mobile_state = json.dumps(
        {
            "noteData": {
                "data": {
                    "noteData": {
                        "noteId": "674051740000000007027a15",
                        "type": "normal",
                        "title": "移动端 H5 图文笔记",
                        "user": {"nickName": "手机端作者"},
                        "imageList": [
                            {"traceId": "1040g008312abc", "width": 1080, "height": 1440},
                        ],
                    }
                }
            }
        }
    )
    respx.get(encoded_target).mock(
        return_value=httpx.Response(200, text=f"<script>window.__INITIAL_STATE__={mobile_state};</script>")
    )

    resp = auth_client.post("/api/parse", json={"text": "分享小红书 http://xhslink.cn/o/testShort 给你看"})
    assert resp.status_code == 200
    data = resp.json()
    assert data["platform"] == "xiaohongshu"
    assert data["author"] == "手机端作者"
    assert "%3D%3D" in data["source_url"]
    assert len(data["images"]) == 1


@respx.mock
def test_parse_xiaohongshu_risk_block_returns_actionable_error(auth_client):
    note_url = "https://www.xiaohongshu.com/explore/65f01234567890abcdef1234"
    sec_url = "https://www.xiaohongshu.com/404/sec_abc123?source=xhs_sec_server&error_code=300031"
    respx.get(note_url).mock(return_value=httpx.Response(302, headers={"Location": sec_url}))
    respx.get(sec_url).mock(return_value=httpx.Response(200, text="<html>xhs_sec_server</html>"))
    respx.get("https://www.xiaohongshu.com/discovery/item/65f01234567890abcdef1234").mock(
        return_value=httpx.Response(302, headers={"Location": sec_url})
    )

    resp = auth_client.post("/api/parse", json={"text": note_url})
    assert resp.status_code == 422
    assert "风控" in resp.json()["detail"] or "xsec_token" in resp.json()["detail"]


def test_inject_cookie_header_sets_ytdlp_bilibili_logged_in():
    import yt_dlp
    import yt_dlp.extractor.bilibili as bili_ext
    from app.parsers.base import inject_cookie_header

    with yt_dlp.YoutubeDL({"quiet": True}) as ydl:
        ie = bili_ext.BiliBiliIE(ydl)
        assert ie.is_logged_in is False
        inject_cookie_header(ydl, "SESSDATA=demo_sess_123; bili_jct=abc; DedeUserID=42", ".bilibili.com")
        assert ie.is_logged_in is True


def test_parse_bilibili_4k_tier(auth_client, monkeypatch: pytest.MonkeyPatch):
    monkeypatch.setattr(
        bilibili_parser,
        "_extract_ytdlp_bili",
        lambda url, settings: {
            "webpage_url": url,
            "title": "B站4K会员测试",
            "uploader": "4KUP",
            "duration": 90,
            "formats": [
                {"url": "https://upos.bilivideo.com/4k.m4s", "height": 2160, "vcodec": "hev1", "acodec": "none"},
                {"url": "https://upos.bilivideo.com/1080.m4s", "height": 1080, "vcodec": "avc1", "acodec": "none"},
                {"url": "https://upos.bilivideo.com/720.mp4", "height": 720, "vcodec": "avc1", "acodec": "mp4a"},
                {"url": "https://upos.bilivideo.com/audio.m4s", "vcodec": "none", "acodec": "mp4a", "abr": 192},
            ],
        },
    )

    resp = auth_client.post("/api/parse", json={"text": "https://www.bilibili.com/video/BV14KTest999"})
    assert resp.status_code == 200
    data = resp.json()
    assert len(data["videos"]) == 3
    assert "4K" in data["videos"][0]["label"]

    assert len(data["audios"]) == 1
    assert data["audios"][0]["filename"].endswith("_BGM.mp3")


@respx.mock
def test_parse_douyin_video_removes_watermark(auth_client):
    router_data = {
        "loaderData": {
            "video_(id)/page": {
                "videoInfoRes": {
                    "item_list": [
                        {
                            "desc": "无水印测试视频",
                            "author": {"nickname": "视频号"},
                            "video": {
                                "width": 1080,
                                "height": 1920,
                                "duration": 15000,
                                "origin_cover": {"url_list": ["https://p3.douyinpic.com/cover.jpg"]},
                                "play_addr": {"url_list": ["https://aweme.snssdk.com/aweme/v1/playwm/?video_id=123"]},
                            },
                        }
                    ]
                }
            }
        }
    }
    html = f"<html><script>window._ROUTER_DATA = {json.dumps(router_data)}</script></html>"
    respx.get("https://www.iesdouyin.com/share/video/73999999999/").mock(
        return_value=httpx.Response(200, text=html)
    )

    resp = auth_client.post("/api/parse", json={"text": "https://www.douyin.com/video/73999999999"})
    assert resp.status_code == 200
    data = resp.json()
    assert data["content_kind"] == "video"
    store = auth_client.app.state.token_store
    vid_res = store.get(data["videos"][0]["token"])
    assert vid_res is not None
    assert "/play/" in vid_res.url
    assert "/playwm/" not in vid_res.url


@respx.mock
def test_parse_xiaohongshu_preserves_xsec_token_and_livephoto(auth_client):
    target = "https://www.xiaohongshu.com/explore/65f01234567890abcdef1234?xsec_token=SECRET_TK&xsec_source=pc_feed"
    respx.get("https://xhslink.com/a/shortXhs").mock(
        return_value=httpx.Response(302, headers={"Location": target})
    )

    state_str = """
    {
      "note": {
        "noteDetailMap": {
          "65f01234567890abcdef1234": {
            "note": {
              "noteId": "65f01234567890abcdef1234",
              "type": "normal",
              "title": "小红书实况图笔记",
              "user": {"nickname": "小红薯"},
              "extra": undefined,
              "imageList": [
                {"urlDefault": "http://sns-img-bd.xhscdn.com/pic1.jpg", "width": 1080, "height": 1440},
                {
                  "urlDefault": "https://sns-img-bd.xhscdn.com/live2.jpg",
                  "livePhoto": true,
                  "stream": {"h264": [{"masterUrl": "http://sns-video-bd.xhscdn.com/live2.mp4"}]}
                }
              ]
            }
          }
        }
      }
    }
    """
    respx.get(target).mock(
        return_value=httpx.Response(200, text=f"<script>window.__INITIAL_STATE__={state_str}</script>")
    )

    resp = auth_client.post("/api/parse", json={"text": "快看小红书 https://xhslink.com/a/shortXhs"})
    assert resp.status_code == 200
    data = resp.json()
    assert data["platform"] == "xiaohongshu"
    assert data["source_url"] == target
    assert data["content_kind"] == "mixed"
    assert len(data["images"]) == 2
    assert data["images"][1]["type"] == "live_photo"
    assert data["images"][1]["live_video_download_url"] is not None


@respx.mock
def test_parse_xiaohongshu_xhslink_cn_mobile_notedata_preserves_encoded_token(auth_client):
    encoded_target = (
        "https://www.xiaohongshu.com/discovery/item/674051740000000007027a15"
        "?xsec_token=CBgeL8Dxd1ZWBhwq%3D%3D&xsec_source=app_share"
    )
    respx.get("http://xhslink.cn/o/testShort").mock(
        return_value=httpx.Response(302, headers={"Location": encoded_target})
    )

    mobile_state = json.dumps(
        {
            "noteData": {
                "data": {
                    "noteData": {
                        "noteId": "674051740000000007027a15",
                        "type": "normal",
                        "title": "移动端 H5 图文笔记",
                        "user": {"nickName": "手机端作者"},
                        "imageList": [
                            {"traceId": "1040g008312abc", "width": 1080, "height": 1440},
                        ],
                    }
                }
            }
        }
    )
    respx.get(encoded_target).mock(
        return_value=httpx.Response(200, text=f"<script>window.__INITIAL_STATE__={mobile_state};</script>")
    )

    resp = auth_client.post("/api/parse", json={"text": "分享小红书 http://xhslink.cn/o/testShort 给你看"})
    assert resp.status_code == 200
    data = resp.json()
    assert data["platform"] == "xiaohongshu"
    assert data["author"] == "手机端作者"
    assert "%3D%3D" in data["source_url"]
    assert len(data["images"]) == 1


@respx.mock
def test_parse_xiaohongshu_risk_block_returns_actionable_error(auth_client):
    note_url = "https://www.xiaohongshu.com/explore/65f01234567890abcdef1234"
    sec_url = "https://www.xiaohongshu.com/404/sec_abc123?source=xhs_sec_server&error_code=300031"
    respx.get(note_url).mock(return_value=httpx.Response(302, headers={"Location": sec_url}))
    respx.get(sec_url).mock(return_value=httpx.Response(200, text="<html>xhs_sec_server</html>"))
    respx.get("https://www.xiaohongshu.com/discovery/item/65f01234567890abcdef1234").mock(
        return_value=httpx.Response(302, headers={"Location": sec_url})
    )

    resp = auth_client.post("/api/parse", json={"text": note_url})
    assert resp.status_code == 422
    assert "风控" in resp.json()["detail"] or "xsec_token" in resp.json()["detail"]


def test_inject_cookie_header_sets_ytdlp_bilibili_logged_in():
    import yt_dlp
    import yt_dlp.extractor.bilibili as bili_ext
    from app.parsers.base import inject_cookie_header

    with yt_dlp.YoutubeDL({"quiet": True}) as ydl:
        ie = bili_ext.BiliBiliIE(ydl)
        assert ie.is_logged_in is False
        inject_cookie_header(ydl, "SESSDATA=demo_sess_123; bili_jct=abc; DedeUserID=42", ".bilibili.com")
        assert ie.is_logged_in is True


def test_parse_bilibili_4k_tier(auth_client, monkeypatch: pytest.MonkeyPatch):
    monkeypatch.setattr(
        bilibili_parser,
        "_extract_ytdlp_bili",
        lambda url, settings: {
            "webpage_url": url,
            "title": "B站4K会员测试",
            "uploader": "4KUP",
            "duration": 90,
            "formats": [
                {"url": "https://upos.bilivideo.com/4k.m4s", "height": 2160, "vcodec": "hev1", "acodec": "none"},
                {"url": "https://upos.bilivideo.com/1080.m4s", "height": 1080, "vcodec": "avc1", "acodec": "none"},
                {"url": "https://upos.bilivideo.com/720.mp4", "height": 720, "vcodec": "avc1", "acodec": "mp4a"},
                {"url": "https://upos.bilivideo.com/audio.m4s", "vcodec": "none", "acodec": "mp4a", "abr": 192},
            ],
        },
    )

    resp = auth_client.post("/api/parse", json={"text": "https://www.bilibili.com/video/BV14KTest999"})
    assert resp.status_code == 200
    data = resp.json()
    assert len(data["videos"]) == 3
    assert "4K" in data["videos"][0]["label"]

