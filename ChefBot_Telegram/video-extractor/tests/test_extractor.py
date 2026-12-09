from email.parser import BytesParser
from email.policy import default
import json
from pathlib import Path
import sys

from fastapi.testclient import TestClient
import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from app import main as app_main
from app.config import DEV_DEFAULT_INTERNAL_SECRET
from app.extractor import clean_subtitle_content


@pytest.fixture
def client():
    app = app_main.create_app()
    with TestClient(app) as tc:
        yield tc


def test_health_endpoint(client):
    resp = client.get("/health")
    assert resp.status_code == 200
    body = resp.json()
    assert body["status"] == "ok"
    assert body["max_concurrent_jobs"] == 2
    assert "yt_dlp_version" in body


def test_extract_requires_internal_token(client):
    resp = client.post("/v1/extract", json={"url": "https://www.youtube.com/shorts/dQw4w9WgXcQ"})
    assert resp.status_code == 401

    resp_wrong = client.post(
        "/v1/extract",
        headers={"X-Internal-Token": "wrong-token"},
        json={"url": "https://www.youtube.com/shorts/dQw4w9WgXcQ"},
    )
    assert resp_wrong.status_code == 401


def test_clean_subtitle_content_deduplicates_vtt():
    vtt = """WEBVTT
Kind: captions
Language: pt

00:00:00.000 --> 00:00:02.000
<c>Misture</c> 3 ovos

00:00:02.000 --> 00:00:04.000
Misture 3 ovos
e 2 xícaras de farinha
"""
    assert clean_subtitle_content(vtt) == "Misture 3 ovos e 2 xícaras de farinha"


def test_probe_rejects_live_and_videos_over_90s(client, monkeypatch):
    monkeypatch.setattr("app.extractor.validate_video_url", lambda u: (u, "www.youtube.com", "youtube"))
    monkeypatch.setattr("app.extractor.resolve_safe_redirects", lambda c, h, p: (c, h, p))

    # 1. Live stream
    monkeypatch.setattr("app.extractor._probe_sync", lambda url, s: {"is_live": True, "duration": 60})
    resp_live = client.post(
        "/v1/extract",
        headers={"X-Internal-Token": DEV_DEFAULT_INTERNAL_SECRET},
        json={"url": "https://www.youtube.com/shorts/dQw4w9WgXcQ"},
    )
    assert resp_live.status_code == 422
    assert resp_live.json()["error_code"] == "LIVE_STREAM_NOT_SUPPORTED"

    # 2. > 90 seconds without rich caption -> rejected
    monkeypatch.setattr("app.extractor._probe_sync", lambda url, s: {"is_live": False, "duration": 95, "description": "#fyp #receita"})
    resp_long = client.post(
        "/v1/extract",
        headers={"X-Internal-Token": DEV_DEFAULT_INTERNAL_SECRET},
        json={"url": "https://www.youtube.com/shorts/dQw4w9WgXcQ"},
    )
    assert resp_long.status_code == 422
    assert resp_long.json()["error_code"] == "VIDEO_TOO_LONG"

    # 3. > 90 seconds WITH rich recipe caption -> succeeds via metadata-only without media download
    rich_caption = "Ingredientes: 3 cenouras, 3 ovos, 1 xícara de óleo, 2 xícaras de açúcar e 2 xícaras de farinha de trigo. Bata tudo no liquidificador!"
    monkeypatch.setattr(
        "app.extractor._probe_sync",
        lambda url, s: {"is_live": False, "duration": 140, "title": "Bolo", "uploader": "@chef", "description": rich_caption},
    )
    resp_caption_only = client.post(
        "/v1/extract",
        headers={"X-Internal-Token": DEV_DEFAULT_INTERNAL_SECRET},
        json={"url": "https://www.youtube.com/shorts/dQw4w9WgXcQ"},
    )
    assert resp_caption_only.status_code == 200
    raw_msg = b"Content-Type: " + resp_caption_only.headers["content-type"].encode("ascii") + b"\r\nMIME-Version: 1.0\r\n\r\n" + resp_caption_only.content
    parsed = BytesParser(policy=default).parsebytes(raw_msg)
    meta = json.loads(parsed.get_payload()[0].get_payload(decode=True).decode("utf-8"))
    assert meta["warnings"] == ["DURATION_EXCEEDED_CAPTION_ONLY"]
    assert meta["caption"] == rich_caption
    assert meta["frame_count"] == 0


def test_antibot_error_mapped_cleanly(client, monkeypatch):
    monkeypatch.setattr("app.extractor.validate_video_url", lambda u: (u, "www.instagram.com", "instagram"))
    monkeypatch.setattr("app.extractor.resolve_safe_redirects", lambda c, h, p: (c, h, p))

    def fake_probe(url, s):
        raise RuntimeError("ERROR: [Instagram] login required to view this reel")

    monkeypatch.setattr("app.extractor._probe_sync", fake_probe)
    resp = client.post(
        "/v1/extract",
        headers={"X-Internal-Token": DEV_DEFAULT_INTERNAL_SECRET},
        json={"url": "https://www.instagram.com/reel/C8abc123/"},
    )
    assert resp.status_code == 503
    body = resp.json()
    assert body["error_code"] == "ANTI_BOT_BLOCKED"
    assert body["suggested_fallback"] == "COPY_CAPTION"


def test_successful_multipart_extraction(client, monkeypatch):
    monkeypatch.setattr("app.extractor.validate_video_url", lambda u: (u, "www.tiktok.com", "tiktok"))
    monkeypatch.setattr("app.extractor.resolve_safe_redirects", lambda c, h, p: (c, h, p))
    monkeypatch.setattr(
        "app.extractor._probe_sync",
        lambda url, s: {"is_live": False, "duration": 42, "title": "Bolo Fácil", "uploader": "@chefcat"},
    )

    def fake_download(url, tmpdir, include_subs, s):
        (tmpdir / "vid.mp4").write_bytes(b"fake-video-bytes")
        (tmpdir / "vid.pt.vtt").write_text("WEBVTT\n\n00:00:00.000 --> 00:00:02.000\nBolo de cenoura", encoding="utf-8")
        return {"title": "Bolo Fácil", "uploader": "@chefcat", "description": "3 cenouras", "duration": 42}

    monkeypatch.setattr("app.extractor._download_sync", fake_download)

    async def fake_streams(path):
        return True, True, 42.0

    async def fake_audio(path, tmpdir, fmt):
        return b"OggS-fake-audio", "audio/ogg", "audio.ogg"

    async def fake_frames(path, tmpdir, dur, target):
        return [("frame_01.jpg", b"\xff\xd8\xff\xe0jpg1"), ("frame_02.jpg", b"\xff\xd8\xff\xe0jpg2")]

    monkeypatch.setattr("app.extractor._probe_media_streams", fake_streams)
    monkeypatch.setattr("app.extractor._extract_audio", fake_audio)
    monkeypatch.setattr("app.extractor._extract_keyframes", fake_frames)

    resp = client.post(
        "/v1/extract",
        headers={"X-Internal-Token": DEV_DEFAULT_INTERNAL_SECRET, "X-Request-Id": "req-123"},
        json={"url": "https://www.tiktok.com/@chefcat/video/12345"},
    )
    assert resp.status_code == 200
    assert resp.headers["content-type"].startswith("multipart/form-data; boundary=")

    raw_msg = b"Content-Type: " + resp.headers["content-type"].encode("ascii") + b"\r\nMIME-Version: 1.0\r\n\r\n" + resp.content
    parsed = BytesParser(policy=default).parsebytes(raw_msg)
    parts = parsed.get_payload()
    assert len(parts) == 4  # metadata + audio + 2 frames

    meta = json.loads(parts[0].get_payload(decode=True).decode("utf-8"))
    assert meta["request_id"] == "req-123"
    assert meta["title"] == "Bolo Fácil"
    assert meta["subtitles_text"] == "Bolo de cenoura"
    assert meta["audio_bytes"] == len(b"OggS-fake-audio")
    assert meta["frame_count"] == 2
    assert parts[1].get_payload(decode=True) == b"OggS-fake-audio"
