from __future__ import annotations

from contextlib import contextmanager
import hmac
import ipaddress
import re
import socket
from typing import Callable
from urllib.parse import parse_qs, unquote, urlparse

from fastapi import Header, HTTPException
import httpx

from app.config import Settings

MAX_URL_LENGTH = 2048

YOUTUBE_HOSTS = frozenset({
    "youtube.com",
    "www.youtube.com",
    "m.youtube.com",
    "music.youtube.com",
    "youtu.be",
})
INSTAGRAM_HOSTS = frozenset({
    "instagram.com",
    "www.instagram.com",
})
TIKTOK_HOSTS = frozenset({
    "tiktok.com",
    "www.tiktok.com",
    "m.tiktok.com",
    "vm.tiktok.com",
    "vt.tiktok.com",
})

SHORT_LINK_HOSTS = frozenset({"youtu.be", "vm.tiktok.com", "vt.tiktok.com"})

YOUTUBE_ID_RE = re.compile(r"^[A-Za-z0-9_-]{11}$")
YOUTUBE_SHORTS_PATH_RE = re.compile(r"^/shorts/[A-Za-z0-9_-]{11}/?$")
YOUTUBE_SHORTLINK_PATH_RE = re.compile(r"^/[A-Za-z0-9_-]{11}/?$")
INSTAGRAM_VIDEO_PATH_RE = re.compile(r"^/(?:reel|reels|p|share/reel|share/p)/[A-Za-z0-9_-]+/?$")
TIKTOK_LONG_PATH_RE = re.compile(r"^/@[A-Za-z0-9_.]+/video/\d+/?$")
TIKTOK_SHORT_PATH_RE = re.compile(r"^/t/[A-Za-z0-9]+/?$")
TIKTOK_SUB_SHORT_PATH_RE = re.compile(r"^/[A-Za-z0-9]+/?$")

IPV4_LITERAL_RE = re.compile(r"^\d{1,3}(?:\.\d{1,3}){3}$")
NUMERIC_OR_HEX_IP_RE = re.compile(r"^(?:\d+|0x[0-9a-fA-F]+|0[0-7]+(?:\.0?[0-7]+){0,3})$")

RESERVED_V4_NETS = (
    ipaddress.ip_network("0.0.0.0/8"),
    ipaddress.ip_network("10.0.0.0/8"),
    ipaddress.ip_network("100.64.0.0/10"),
    ipaddress.ip_network("127.0.0.0/8"),
    ipaddress.ip_network("169.254.0.0/16"),
    ipaddress.ip_network("172.16.0.0/12"),
    ipaddress.ip_network("192.0.0.0/24"),
    ipaddress.ip_network("192.0.2.0/24"),
    ipaddress.ip_network("192.168.0.0/16"),
    ipaddress.ip_network("198.18.0.0/15"),
    ipaddress.ip_network("198.51.100.0/24"),
    ipaddress.ip_network("203.0.113.0/24"),
    ipaddress.ip_network("224.0.0.0/4"),
    ipaddress.ip_network("240.0.0.0/4"),
)

RESERVED_V6_NETS = (
    ipaddress.ip_network("::/128"),
    ipaddress.ip_network("::1/128"),
    ipaddress.ip_network("64:ff9b::/96"),
    ipaddress.ip_network("64:ff9b:1::/48"),
    ipaddress.ip_network("100::/64"),
    ipaddress.ip_network("2001::/32"),
    ipaddress.ip_network("2001:2::/48"),
    ipaddress.ip_network("2001:db8::/32"),
    ipaddress.ip_network("fc00::/7"),
    ipaddress.ip_network("fe80::/10"),
    ipaddress.ip_network("ff00::/8"),
)


class UnsafeVideoUrlError(Exception):
    def __init__(self, code: str, message: str, status_code: int = 422) -> None:
        super().__init__(message)
        self.code = code
        self.message = message
        self.status_code = status_code


def _is_forbidden_ip(ip_obj: ipaddress.IPv4Address | ipaddress.IPv6Address) -> bool:
    if ip_obj.is_private or ip_obj.is_loopback or ip_obj.is_link_local or ip_obj.is_multicast or ip_obj.is_reserved or ip_obj.is_unspecified:
        return True

    if isinstance(ip_obj, ipaddress.IPv4Address):
        return any(ip_obj in net for net in RESERVED_V4_NETS)

    if ip_obj.ipv4_mapped is not None:
        return _is_forbidden_ip(ip_obj.ipv4_mapped)
    if ip_obj.sixtofour is not None and _is_forbidden_ip(ip_obj.sixtofour):
        return True
    return any(ip_obj in net for net in RESERVED_V6_NETS)


def assert_public_ip(ip_str: str) -> None:
    try:
        clean = ip_str.split("%", 1)[0]
        ip_obj = ipaddress.ip_address(clean)
    except ValueError as exc:
        raise UnsafeVideoUrlError(
            "VIDEO_URL_FORBIDDEN_IP",
            "Não foi possível validar o endereço do vídeo informado.",
            status_code=422,
        ) from exc

    if _is_forbidden_ip(ip_obj):
        raise UnsafeVideoUrlError(
            "VIDEO_URL_FORBIDDEN_IP",
            "Não foi possível validar o endereço do vídeo informado.",
            status_code=422,
        )


def _contains_unsafe_chars(raw_url: str) -> bool:
    for ch in raw_url:
        if ord(ch) <= 0x20 or ord(ch) == 0x7F or ch == "\\" or ch.isspace():
            return True
    return False


def _extract_raw_authority(after_scheme: str) -> str:
    for idx, ch in enumerate(after_scheme):
        if ch in "/?#":
            return after_scheme[:idx]
    return after_scheme


def _has_forbidden_port_in_authority(raw_authority: str) -> bool:
    if raw_authority.startswith("["):
        close_idx = raw_authority.find("]")
        if close_idx < 0:
            return True
        after_bracket = raw_authority[close_idx + 1:]
        return bool(after_bracket) and after_bracket != ":443"
    if ":" not in raw_authority:
        return False
    _, port_part = raw_authority.split(":", 1)
    return port_part != "443"


def _looks_like_ip_literal(host: str) -> bool:
    clean = host[1:-1] if (host.startswith("[") and host.endswith("]")) else host
    return ":" in clean or bool(IPV4_LITERAL_RE.match(clean)) or bool(NUMERIC_OR_HEX_IP_RE.match(clean))


def _resolve_platform(host: str) -> str | None:
    if host in YOUTUBE_HOSTS:
        return "youtube"
    if host in INSTAGRAM_HOSTS:
        return "instagram"
    if host in TIKTOK_HOSTS:
        return "tiktok"
    return None


def validate_video_url_syntax(raw_url: str) -> tuple[str, str, str]:
    if not raw_url or not raw_url.strip() or len(raw_url) > MAX_URL_LENGTH:
        raise UnsafeVideoUrlError(
            "VIDEO_URL_INVALID_SYNTAX",
            "URL inválida. Informe um link HTTPS válido do YouTube, Instagram ou TikTok.",
            status_code=400,
        )

    if _contains_unsafe_chars(raw_url):
        raise UnsafeVideoUrlError(
            "VIDEO_URL_INVALID_SYNTAX",
            "URL contém caracteres ou espaços inválidos.",
            status_code=400,
        )

    if not raw_url[:8].lower() == "https://":
        raise UnsafeVideoUrlError(
            "VIDEO_URL_INVALID_SYNTAX",
            "Apenas links HTTPS são permitidos.",
            status_code=400,
        )

    after_scheme = raw_url[8:]
    if after_scheme.startswith("/") or "://" in after_scheme:
        raise UnsafeVideoUrlError("VIDEO_URL_INVALID_SYNTAX", "Formato de URL inválido.", status_code=400)

    raw_authority = _extract_raw_authority(after_scheme)
    if not raw_authority or "@" in raw_authority or "%40" in raw_authority.lower():
        raise UnsafeVideoUrlError("VIDEO_URL_INVALID_SYNTAX", "Credenciais na URL não são permitidas.", status_code=400)
    if _has_forbidden_port_in_authority(raw_authority):
        raise UnsafeVideoUrlError("VIDEO_URL_INVALID_SYNTAX", "Porta explícita não permitida na URL.", status_code=400)

    parsed = urlparse(raw_url)
    if parsed.scheme != "https" or parsed.username is not None or parsed.password is not None:
        raise UnsafeVideoUrlError("VIDEO_URL_INVALID_SYNTAX", "URL inválida.", status_code=400)

    try:
        port = parsed.port
    except ValueError as exc:
        raise UnsafeVideoUrlError("VIDEO_URL_INVALID_SYNTAX", "Porta inválida na URL.", status_code=400) from exc
    if port is not None and port != 443:
        raise UnsafeVideoUrlError("VIDEO_URL_INVALID_SYNTAX", "Porta explícita não permitida na URL.", status_code=400)

    raw_host = parsed.hostname or ""
    if not raw_host or raw_host.startswith(".") or raw_host.endswith(".") or "%" in raw_host:
        raise UnsafeVideoUrlError("VIDEO_URL_DOMAIN_NOT_ALLOWED", "Domínio inválido.", status_code=422)

    if _looks_like_ip_literal(raw_host):
        raise UnsafeVideoUrlError("VIDEO_URL_DOMAIN_NOT_ALLOWED", "Endereços IP diretos não são permitidos.", status_code=422)

    try:
        ascii_host = raw_host.encode("idna").decode("ascii").lower()
    except UnicodeError as exc:
        raise UnsafeVideoUrlError("VIDEO_URL_DOMAIN_NOT_ALLOWED", "Domínio inválido.", status_code=422) from exc

    platform = _resolve_platform(ascii_host)
    if platform is None:
        raise UnsafeVideoUrlError(
            "VIDEO_URL_DOMAIN_NOT_ALLOWED",
            "Plataforma não suportada. Use links do YouTube Shorts, Instagram Reels ou TikTok.",
            status_code=422,
        )

    path = parsed.path or ""
    if platform == "youtube":
        if ascii_host == "youtu.be":
            if not YOUTUBE_SHORTLINK_PATH_RE.match(path):
                raise UnsafeVideoUrlError("VIDEO_URL_DOMAIN_NOT_ALLOWED", "Link curto do YouTube inválido.", status_code=422)
            canonical = f"https://youtu.be{path.rstrip('/')}"
        elif path == "/watch":
            v_vals = parse_qs(parsed.query).get("v", [])
            video_id = unquote(v_vals[0]) if v_vals else ""
            if not YOUTUBE_ID_RE.match(video_id):
                raise UnsafeVideoUrlError("VIDEO_URL_DOMAIN_NOT_ALLOWED", "Link do YouTube inválido.", status_code=422)
            canonical = f"https://{ascii_host}/watch?v={video_id}"
        elif YOUTUBE_SHORTS_PATH_RE.match(path):
            canonical = f"https://{ascii_host}{path.rstrip('/')}"
        else:
            raise UnsafeVideoUrlError(
                "VIDEO_URL_DOMAIN_NOT_ALLOWED",
                "Envie um vídeo ou Shorts individual do YouTube.",
                status_code=422,
            )
    elif platform == "instagram":
        if not INSTAGRAM_VIDEO_PATH_RE.match(path):
            raise UnsafeVideoUrlError(
                "VIDEO_URL_DOMAIN_NOT_ALLOWED",
                "Envie o link direto de um Reel ou post de vídeo do Instagram.",
                status_code=422,
            )
        canonical = f"https://{ascii_host}{path.rstrip('/')}/"
    else:  # tiktok
        is_valid = (
            bool(TIKTOK_SUB_SHORT_PATH_RE.match(path))
            if ascii_host in {"vm.tiktok.com", "vt.tiktok.com"}
            else bool(TIKTOK_LONG_PATH_RE.match(path) or TIKTOK_SHORT_PATH_RE.match(path))
        )
        if not is_valid:
            raise UnsafeVideoUrlError(
                "VIDEO_URL_DOMAIN_NOT_ALLOWED",
                "Envie o link direto de um vídeo do TikTok.",
                status_code=422,
            )
        canonical = f"https://{ascii_host}{path.rstrip('/')}"

    return canonical, ascii_host, platform


def verify_public_dns(host: str, resolver: Callable[..., list] = socket.getaddrinfo) -> None:
    try:
        infos = resolver(host, 443, type=socket.SOCK_STREAM)
    except OSError as exc:
        raise UnsafeVideoUrlError(
            "VIDEO_URL_DNS_FAILED",
            "Não foi possível validar o endereço do vídeo informado.",
            status_code=422,
        ) from exc

    if not infos:
        raise UnsafeVideoUrlError(
            "VIDEO_URL_DNS_FAILED",
            "Não foi possível validar o endereço do vídeo informado.",
            status_code=422,
        )

    for info in infos:
        sockaddr = info[4]
        ip_str = sockaddr[0]
        assert_public_ip(ip_str)


def validate_video_url(raw_url: str, resolver: Callable[..., list] = socket.getaddrinfo) -> tuple[str, str, str]:
    canonical, host, platform = validate_video_url_syntax(raw_url)
    verify_public_dns(host, resolver=resolver)
    return canonical, host, platform


def resolve_safe_redirects(
    canonical_url: str,
    host: str,
    platform: str,
    *,
    max_hops: int = 3,
    client_factory: Callable[[], httpx.Client] | None = None,
    resolver: Callable[..., list] = socket.getaddrinfo,
) -> tuple[str, str, str]:
    """Resolve short-links com follow_redirects=False validando allowlist + DNS a cada salto."""
    is_short_link = host in SHORT_LINK_HOSTS or (platform == "tiktok" and "/t/" in canonical_url)
    if not is_short_link:
        return canonical_url, host, platform

    current_url, current_host, current_platform = canonical_url, host, platform
    make_client = client_factory or (lambda: httpx.Client(follow_redirects=False, timeout=5.0))

    with make_client() as client:
        for _ in range(max_hops):
            try:
                resp = client.head(current_url)
                if resp.status_code == 405:
                    resp = client.get(current_url)
            except httpx.HTTPError:
                return current_url, current_host, current_platform

            if resp.status_code in {301, 302, 303, 307, 308}:
                location = resp.headers.get("location")
                if not location:
                    break
                current_url, current_host, current_platform = validate_video_url(location, resolver=resolver)
                continue
            return current_url, current_host, current_platform

        # Verifica se ainda há um 4o redirect
        try:
            resp = client.head(current_url)
            if resp.status_code in {301, 302, 303, 307, 308}:
                raise UnsafeVideoUrlError(
                    "VIDEO_TOO_MANY_REDIRECTS",
                    "O link do vídeo redirecionou mais vezes que o permitido.",
                    status_code=422,
                )
        except httpx.HTTPError:
            pass

    return current_url, current_host, current_platform


@contextmanager
def ssrf_dns_guard():
    """Garante que qualquer resolução DNS subsequente feita pelo yt-dlp falhe fechado em IP não público."""
    original_getaddrinfo = socket.getaddrinfo

    def guarded_getaddrinfo(host, port, family=0, type=0, proto=0, flags=0):
        results = original_getaddrinfo(host, port, family, type, proto, flags)
        for item in results:
            ip_str = item[4][0]
            assert_public_ip(ip_str)
        return results

    socket.getaddrinfo = guarded_getaddrinfo
    try:
        yield
    finally:
        socket.getaddrinfo = original_getaddrinfo


def make_internal_token_dependency(settings_getter: Callable[[], Settings]):
    async def verify_internal_token(
        x_internal_token: str | None = Header(default=None, alias="X-Internal-Token"),
    ) -> None:
        expected = settings_getter().internal_token
        if not x_internal_token or not hmac.compare_digest(
            x_internal_token.encode("utf-8"),
            expected.encode("utf-8"),
        ):
            raise HTTPException(
                status_code=401,
                detail={"error_code": "INTERNAL_AUTH_FAILED", "message": "Unauthorized internal call"},
            )

    return verify_internal_token
