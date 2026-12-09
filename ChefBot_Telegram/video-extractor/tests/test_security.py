import socket
import sys
from pathlib import Path

import httpx
import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from app.config import load_settings
from app.security import (
    UnsafeVideoUrlError,
    assert_public_ip,
    resolve_safe_redirects,
    ssrf_dns_guard,
    validate_video_url,
    validate_video_url_syntax,
)


def _public_resolver(host, port, family=0, type=0, proto=0, flags=0):
    return [(socket.AF_INET, socket.SOCK_STREAM, 6, "", ("142.250.79.46", 443))]


@pytest.mark.parametrize(
    "url,expected_canonical,expected_platform",
    [
        ("https://www.youtube.com/shorts/dQw4w9WgXcQ?si=abc#x", "https://www.youtube.com/shorts/dQw4w9WgXcQ", "youtube"),
        ("https://youtu.be/dQw4w9WgXcQ?t=5", "https://youtu.be/dQw4w9WgXcQ", "youtube"),
        ("https://www.instagram.com/reel/C8abc_123/?igsh=xyz", "https://www.instagram.com/reel/C8abc_123/", "instagram"),
        ("https://vm.tiktok.com/ZM6abc123/", "https://vm.tiktok.com/ZM6abc123", "tiktok"),
    ],
)
def test_accepts_valid_urls(url, expected_canonical, expected_platform):
    canonical, _, platform = validate_video_url(url, resolver=_public_resolver)
    assert canonical == expected_canonical
    assert platform == expected_platform


@pytest.mark.parametrize(
    "bad_url",
    [
        "http://www.youtube.com/shorts/dQw4w9WgXcQ",
        "file:///etc/passwd",
        "https://www.youtube.com@169.254.169.254/latest/meta-data/",
        "https://www.youtube.com%40127.0.0.1/watch?v=dQw4w9WgXcQ",
        "https://evil.com\\@www.youtube.com/watch?v=dQw4w9WgXcQ",
        "https://www.youtube.com:8080/watch?v=dQw4w9WgXcQ",
        "https://notyoutube.com/watch?v=dQw4w9WgXcQ",
        "https://127.0.0.1/watch?v=dQw4w9WgXcQ",
        "https://www.youtube.com/playlist?list=PL123",
        "https://www.youtube.com/watch?v=abc;rm+-rf+/",
    ],
)
def test_rejects_malicious_urls(bad_url):
    with pytest.raises(UnsafeVideoUrlError):
        validate_video_url_syntax(bad_url)


@pytest.mark.parametrize(
    "private_ip",
    ["127.0.0.1", "10.0.0.1", "172.17.0.2", "192.168.1.1", "169.254.169.254", "::1", "fc00::1", "::ffff:127.0.0.1", "64:ff9b::10.0.0.1"],
)
def test_assert_public_ip_blocks_internal_ranges(private_ip):
    with pytest.raises(UnsafeVideoUrlError) as exc:
        assert_public_ip(private_ip)
    assert exc.value.code == "VIDEO_URL_FORBIDDEN_IP"


def test_resolve_safe_redirects_blocks_ssrf_and_too_many_hops():
    def redirect_to_imds():
        handler = lambda req: httpx.Response(302, headers={"Location": "http://169.254.169.254/latest/meta-data/"})
        return httpx.Client(transport=httpx.MockTransport(handler), follow_redirects=False)

    with pytest.raises(UnsafeVideoUrlError):
        resolve_safe_redirects(
            "https://vm.tiktok.com/ZM6abc123",
            "vm.tiktok.com",
            "tiktok",
            client_factory=redirect_to_imds,
            resolver=_public_resolver,
        )

    def four_hop_loop():
        handler = lambda req: httpx.Response(302, headers={"Location": "https://vm.tiktok.com/ZM6abc124"})
        return httpx.Client(transport=httpx.MockTransport(handler), follow_redirects=False)

    with pytest.raises(UnsafeVideoUrlError) as exc:
        resolve_safe_redirects(
            "https://vm.tiktok.com/ZM6abc123",
            "vm.tiktok.com",
            "tiktok",
            max_hops=3,
            client_factory=four_hop_loop,
            resolver=_public_resolver,
        )
    assert exc.value.code == "VIDEO_TOO_MANY_REDIRECTS"


def test_ssrf_dns_guard_blocks_rebinding(monkeypatch):
    def poisoned_getaddrinfo(host, port, family=0, type=0, proto=0, flags=0):
        return [(socket.AF_INET, socket.SOCK_STREAM, 6, "", ("127.0.0.1", 443))]

    monkeypatch.setattr(socket, "getaddrinfo", poisoned_getaddrinfo)
    with ssrf_dns_guard():
        with pytest.raises(UnsafeVideoUrlError) as exc:
            socket.getaddrinfo("cdn.example.com", 443)
        assert exc.value.code == "VIDEO_URL_FORBIDDEN_IP"


def test_prod_requires_strong_internal_secret(monkeypatch):
    monkeypatch.setenv("CHEFCAT_ENV", "prod")
    monkeypatch.setenv("INTERNAL_SERVICE_SECRET", "short-secret")
    with pytest.raises(RuntimeError):
        load_settings()

    monkeypatch.setenv("INTERNAL_SERVICE_SECRET", "a" * 32)
    settings = load_settings()
    assert len(settings.internal_token) == 32
