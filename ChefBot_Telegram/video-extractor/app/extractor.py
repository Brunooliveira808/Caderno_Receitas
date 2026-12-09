from __future__ import annotations

import asyncio
from dataclasses import dataclass
import json
import logging
from pathlib import Path
import re
import shutil
import tempfile
from typing import Any
import uuid

import yt_dlp

from app.config import Settings
from app.schemas import ExtractMetadata, ExtractRequest
from app.security import UnsafeVideoUrlError, resolve_safe_redirects, ssrf_dns_guard, validate_video_url

logger = logging.getLogger("video-extractor")

ALLOWED_YTDLP_EXTRACTORS = [
    "^youtube$",
    "^YoutubeYtBe$",
    "^Instagram$",
    "^InstagramIOS$",
    "^TikTok$",
    "^vm\\.tiktok$",
    "-generic",
]

VTT_TIMESTAMP_RE = re.compile(r"^\d{2}:\d{2}(?::\d{2})?[.,]\d{3}\s*-->\s*.*$")
HTML_OR_VTT_TAG_RE = re.compile(r"<[^>]+>")


@dataclass
class ExtractedBundle:
    metadata: ExtractMetadata
    audio_bytes: bytes | None
    audio_filename: str | None
    frames: list[tuple[str, bytes]]


class VideoExtractionFailure(Exception):
    def __init__(
        self,
        *,
        status_code: int,
        error_code: str,
        platform: str | None,
        message: str,
        detail: str | None = None,
        retryable: bool = False,
        suggested_fallback: str | None = None,
        metadata: dict | None = None,
    ) -> None:
        super().__init__(message)
        self.status_code = status_code
        self.error_code = error_code
        self.platform = platform
        self.message = message
        self.detail = detail
        self.retryable = retryable
        self.suggested_fallback = suggested_fallback
        self.metadata = metadata


def clean_subtitle_content(raw_text: str, max_chars: int = 4000) -> str:
    if not raw_text:
        return ""

    cleaned_lines: list[str] = []
    prev_line: str | None = None

    for line in raw_text.splitlines():
        stripped = line.strip()
        if not stripped:
            continue
        if stripped.upper().startswith(("WEBVTT", "KIND:", "LANGUAGE:", "NOTE")):
            continue
        if stripped.isdigit() or VTT_TIMESTAMP_RE.match(stripped):
            continue
        text = HTML_OR_VTT_TAG_RE.sub("", stripped).strip()
        if not text or text == prev_line:
            continue
        cleaned_lines.append(text)
        prev_line = text

    joined = " ".join(cleaned_lines)
    if len(joined) > max_chars:
        return joined[:max_chars].rstrip() + "..."
    return joined


def classify_yt_dlp_error(exc: Exception, platform: str) -> VideoExtractionFailure:
    msg = str(exc) or exc.__class__.__name__
    low = msg.lower()

    if isinstance(exc, UnsafeVideoUrlError):
        return VideoExtractionFailure(
            status_code=exc.status_code,
            error_code=exc.code,
            platform=platform,
            message=exc.message,
        )

    if any(tok in low for tok in ("sign in to confirm you're not a bot", "login required", "checkpoint_required", "captcha", "verify", "requested content is not available", "cookies")):
        return VideoExtractionFailure(
            status_code=503,
            error_code="ANTI_BOT_BLOCKED",
            platform=platform,
            message="A plataforma bloqueou a extração automática (anti-bot/login). Copie a legenda do vídeo ou grave um áudio com a receita!",
            detail="Platform extractor blocked request",
            retryable=False,
            suggested_fallback="COPY_CAPTION",
        )

    if any(tok in low for tok in ("429", "too many requests", "rate limit", "please wait a few minutes")):
        return VideoExtractionFailure(
            status_code=429,
            error_code="UPSTREAM_RATE_LIMITED",
            platform=platform,
            message="Limite temporário da plataforma atingido. Tente novamente em instantes ou cole a legenda.",
            detail="Upstream rate limit",
            retryable=True,
            suggested_fallback="COPY_CAPTION",
        )

    if any(tok in low for tok in ("private video", "video unavailable", "this video has been removed", "not available in your country", "confirm your age", "18+")):
        return VideoExtractionFailure(
            status_code=422,
            error_code="PRIVATE_OR_UNAVAILABLE",
            platform=platform,
            message="Vídeo privado, removido ou indisponível para extração.",
            detail="Media unavailable",
            retryable=False,
            suggested_fallback="COPY_CAPTION",
        )

    return VideoExtractionFailure(
        status_code=502,
        error_code="UPSTREAM_EXTRACTION_FAILED",
        platform=platform,
        message="Não foi possível baixar o vídeo agora. Tente novamente ou cole a legenda da receita.",
        detail=exc.__class__.__name__,
        retryable=True,
        suggested_fallback="COPY_CAPTION",
    )


def _compute_target_frames(duration: float | None, max_frames: int) -> int:
    if max_frames <= 0:
        return 0
    if duration is None or duration <= 15:
        return min(3, max_frames)
    if duration <= 45:
        return min(4, max_frames)
    return min(6, max_frames)


async def _run_subprocess(cmd: list[str], timeout_sec: float = 25.0) -> tuple[int, bytes, bytes]:
    proc = await asyncio.create_subprocess_exec(
        *cmd,
        stdout=asyncio.subprocess.PIPE,
        stderr=asyncio.subprocess.PIPE,
    )
    try:
        stdout, stderr = await asyncio.wait_for(proc.communicate(), timeout=timeout_sec)
        return proc.returncode or 0, stdout, stderr
    except TimeoutError as exc:
        proc.kill()
        await proc.wait()
        raise VideoExtractionFailure(
            status_code=504,
            error_code="EXTRACTOR_TIMEOUT",
            platform=None,
            message="O processamento da mídia demorou mais que o esperado.",
            retryable=True,
            suggested_fallback="COPY_CAPTION",
        ) from exc


async def _probe_media_streams(video_path: Path) -> tuple[bool, bool, float | None]:
    if not shutil.which("ffprobe"):
        return True, True, None

    code, stdout, _ = await _run_subprocess(
        [
            "ffprobe",
            "-v",
            "error",
            "-show_entries",
            "stream=codec_type",
            "-show_entries",
            "format=duration",
            "-of",
            "json",
            str(video_path),
        ],
        timeout_sec=12.0,
    )
    if code != 0:
        return True, True, None

    try:
        data = json.loads(stdout.decode("utf-8", errors="ignore"))
        streams = data.get("streams", [])
        codec_types = {s.get("codec_type") for s in streams}
        has_video = "video" in codec_types
        has_audio = "audio" in codec_types
        raw_dur = data.get("format", {}).get("duration")
        duration = float(raw_dur) if raw_dur is not None else None
        return has_video, has_audio, duration
    except (ValueError, TypeError):
        return True, True, None


async def _extract_audio(video_path: Path, tmpdir: Path, audio_format: str) -> tuple[bytes | None, str | None, str | None]:
    if not shutil.which("ffmpeg"):
        return None, None, None

    if audio_format == "mp3":
        out_path = tmpdir / "audio.mp3"
        cmd = [
            "ffmpeg", "-y", "-v", "error", "-i", str(video_path),
            "-vn", "-ac", "1", "-ar", "16000", "-c:a", "libmp3lame", "-b:a", "32k",
            "-threads", "2", str(out_path),
        ]
        code, _, _ = await _run_subprocess(cmd, timeout_sec=25.0)
        if code == 0 and out_path.exists() and out_path.stat().st_size > 0:
            return out_path.read_bytes(), "audio/mpeg", "audio.mp3"
        return None, None, None

    ogg_path = tmpdir / "audio.ogg"
    ogg_cmd = [
        "ffmpeg", "-y", "-v", "error", "-i", str(video_path),
        "-vn", "-ac", "1", "-ar", "16000", "-c:a", "libopus", "-b:a", "24k",
        "-vbr", "on", "-application", "voip", "-threads", "2", str(ogg_path),
    ]
    code, _, _ = await _run_subprocess(ogg_cmd, timeout_sec=25.0)
    if code == 0 and ogg_path.exists() and ogg_path.stat().st_size > 0:
        return ogg_path.read_bytes(), "audio/ogg", "audio.ogg"

    # Fallback para MP3 caso libopus não esteja compilada no host
    return await _extract_audio(video_path, tmpdir, "mp3")


async def _extract_keyframes(video_path: Path, tmpdir: Path, duration: float | None, target_frames: int) -> list[tuple[str, bytes]]:
    if target_frames <= 0 or not shutil.which("ffmpeg"):
        return []

    pattern = str(tmpdir / "frame_%02d.jpg")
    scene_cmd = [
        "ffmpeg", "-y", "-v", "error", "-i", str(video_path),
        "-vf", "select='gt(scene,0.30)',scale='min(768,iw)':'min(768,ih)':force_original_aspect_ratio=decrease",
        "-vsync", "vfr", "-frames:v", str(target_frames), "-q:v", "6", "-threads", "2",
        pattern,
    ]
    await _run_subprocess(scene_cmd, timeout_sec=25.0)
    frames = sorted(tmpdir.glob("frame_*.jpg"))

    if len(frames) < min(2, target_frames):
        for old in frames:
            old.unlink(missing_ok=True)
        safe_dur = max(duration or 10.0, 1.0)
        fps_expr = f"{target_frames}/{safe_dur:.2f}"
        uniform_cmd = [
            "ffmpeg", "-y", "-v", "error", "-i", str(video_path),
            "-vf", f"fps={fps_expr},scale='min(768,iw)':'min(768,ih)':force_original_aspect_ratio=decrease",
            "-frames:v", str(target_frames), "-q:v", "6", "-threads", "2",
            pattern,
        ]
        await _run_subprocess(uniform_cmd, timeout_sec=25.0)
        frames = sorted(tmpdir.glob("frame_*.jpg"))

    return [(p.name, p.read_bytes()) for p in frames[:target_frames] if p.stat().st_size > 0]


def _read_downloaded_subtitles(tmpdir: Path) -> tuple[str | None, str | None]:
    for pattern in ("*.pt.vtt", "*.pt-BR.vtt", "*.pt.srt", "*.vtt", "*.srt"):
        matches = sorted(tmpdir.glob(pattern))
        if matches:
            sub_file = matches[0]
            raw = sub_file.read_text(encoding="utf-8", errors="ignore")
            cleaned = clean_subtitle_content(raw)
            if cleaned:
                parts = sub_file.name.split(".")
                lang = parts[-2] if len(parts) >= 3 else None
                return cleaned, lang
    return None, None


def _pick_downloaded_media_file(tmpdir: Path) -> Path | None:
    candidates = [
        p for p in sorted(tmpdir.iterdir())
        if p.is_file() and not p.name.endswith((".vtt", ".srt", ".part", ".ytdl"))
    ]
    if not candidates:
        return None
    return max(candidates, key=lambda p: p.stat().st_size)


def _probe_sync(url: str, settings: Settings) -> dict[str, Any]:
    node_path = shutil.which("node")
    js_runtimes = {"node": {"path": node_path}} if node_path else {}
    opts: dict[str, Any] = {
        "allowed_extractors": ALLOWED_YTDLP_EXTRACTORS,
        "noplaylist": True,
        "playlist_items": "1",
        "ignoreconfig": True,
        "socket_timeout": 10,
        "retries": 1,
        "quiet": True,
        "no_warnings": True,
        "no_color": True,
        "js_runtimes": js_runtimes,
    }
    if settings.cookies_file:
        opts["cookiefile"] = settings.cookies_file

    with ssrf_dns_guard():
        with yt_dlp.YoutubeDL(opts) as ydl:
            info = ydl.extract_info(url, download=False)
            return dict(info) if info else {}


def _download_sync(url: str, tmpdir: Path, include_subtitles: bool, settings: Settings) -> dict[str, Any]:
    node_path = shutil.which("node")
    js_runtimes = {"node": {"path": node_path}} if node_path else {}
    opts: dict[str, Any] = {
        "allowed_extractors": ALLOWED_YTDLP_EXTRACTORS,
        "noplaylist": True,
        "playlist_items": "1",
        "ignoreconfig": True,
        "format": (
            "b[height>=360][height<=540][filesize<15M]/"
            "bv*[height>=360][height<=540][filesize<15M]+ba/"
            "b[height<=540][filesize<15M]/"
            "bv*[height<=720][filesize<100M]+ba[filesize<50M]/"
            "b[height<=720]/b"
        ),
        "format_sort": ["+size", "+tbr"],
        "paths": {"home": str(tmpdir), "temp": str(tmpdir)},
        "outtmpl": "%(id)s.%(ext)s",
        "restrictfilenames": True,
        "max_filesize": settings.max_download_bytes,
        "socket_timeout": 15,
        "retries": 2,
        "fragment_retries": 2,
        "concurrent_fragment_downloads": 2,
        # Desativa auto-subtitles no download principal para evitar HTTP 429 do YouTube timedtext;
        # áudio comprimido + keyframes + caption já entregam contexto completo ao Gemini.
        "writesubtitles": False,
        "writeautomaticsub": False,
        "js_runtimes": js_runtimes,
        "quiet": True,
        "no_warnings": True,
        "no_color": True,
        "nopart": True,
    }
    if settings.cookies_file:
        opts["cookiefile"] = settings.cookies_file

    with ssrf_dns_guard():
        with yt_dlp.YoutubeDL(opts) as ydl:
            info = ydl.extract_info(url, download=True)
            return dict(info) if info else {}


def _has_meaningful_caption(caption: str | None) -> bool:
    if not caption:
        return False
    without_hashtags = re.sub(r"#\S+", " ", caption)
    clean = re.sub(r"\s+", " ", without_hashtags).strip()
    return len(clean) >= 80


class VideoExtractorService:
    def __init__(self, settings: Settings) -> None:
        self.settings = settings
        self.semaphore = asyncio.Semaphore(settings.max_concurrent_jobs)

    async def extract(self, req: ExtractRequest, request_id: str | None = None) -> ExtractedBundle:
        req_id = request_id or str(uuid.uuid4())
        canonical, host, platform = validate_video_url(req.url)
        canonical, host, platform = await asyncio.to_thread(resolve_safe_redirects, canonical, host, platform)

        try:
            await asyncio.wait_for(self.semaphore.acquire(), timeout=10.0)
        except TimeoutError as exc:
            raise VideoExtractionFailure(
                status_code=503,
                error_code="SERVICE_BUSY",
                platform=platform,
                message="Muitas extrações simultâneas no momento. Tente novamente em alguns segundos.",
                retryable=True,
            ) from exc

        try:
            return await self._extract_inside_semaphore(req, req_id, canonical, platform)
        finally:
            self.semaphore.release()

    async def _extract_inside_semaphore(
        self,
        req: ExtractRequest,
        request_id: str,
        canonical: str,
        platform: str,
    ) -> ExtractedBundle:
        # Stage 1: Probe sem download
        try:
            probe_info = await asyncio.wait_for(
                asyncio.to_thread(_probe_sync, canonical, self.settings),
                timeout=20.0,
            )
        except TimeoutError as exc:
            raise VideoExtractionFailure(
                status_code=504,
                error_code="EXTRACTOR_TIMEOUT",
                platform=platform,
                message="A plataforma demorou para responder na verificação do vídeo.",
                retryable=True,
                suggested_fallback="COPY_CAPTION",
            ) from exc
        except Exception as exc:
            raise classify_yt_dlp_error(exc, platform) from exc

        if probe_info.get("is_live") or probe_info.get("live_status") in {"is_live", "is_upcoming", "post_live"}:
            raise VideoExtractionFailure(
                status_code=422,
                error_code="LIVE_STREAM_NOT_SUPPORTED",
                platform=platform,
                message="Transmissões ao vivo não são suportadas.",
                retryable=False,
            )

        if probe_info.get("_type") == "playlist" and len(probe_info.get("entries") or []) > 1:
            raise VideoExtractionFailure(
                status_code=422,
                error_code="PLAYLIST_NOT_SUPPORTED",
                platform=platform,
                message="Envie o link de um vídeo individual, não de uma playlist ou perfil.",
                retryable=False,
            )

        max_dur = min(req.max_duration_seconds, self.settings.max_video_duration_seconds)
        probe_duration = probe_info.get("duration")
        probe_caption = (probe_info.get("description") or "").strip() or None
        if probe_caption and len(probe_caption) > 4000:
            probe_caption = probe_caption[:4000].rstrip() + "..."
        probe_uploader = probe_info.get("uploader") or probe_info.get("channel")
        if isinstance(probe_uploader, str) and probe_uploader:
            probe_uploader = probe_uploader.strip()

        if probe_duration is not None and float(probe_duration) > float(max_dur):
            if _has_meaningful_caption(probe_caption):
                # Vídeo > 90s mas legenda/descrição tem texto rico: extrai sem baixar mídia
                meta = ExtractMetadata(
                    request_id=request_id,
                    source_url=req.url,
                    canonical_url=canonical,
                    platform=platform,
                    title=probe_info.get("title") or None,
                    uploader=probe_uploader,
                    caption=probe_caption,
                    subtitles_text=None,
                    subtitles_language=None,
                    duration_seconds=float(probe_duration),
                    has_audio=False,
                    audio_mime_type=None,
                    audio_bytes=0,
                    frame_count=0,
                    frames_total_bytes=0,
                    frame_timestamps_sec=[],
                    warnings=["DURATION_EXCEEDED_CAPTION_ONLY"],
                )
                return ExtractedBundle(metadata=meta, audio_bytes=None, audio_filename=None, frames=[])

            raise VideoExtractionFailure(
                status_code=422,
                error_code="VIDEO_TOO_LONG",
                platform=platform,
                message=f"O vídeo ultrapassa o limite de {max_dur} segundos e não possui receita completa na legenda. Cole a legenda ou comentário na aba Texto!",
                retryable=False,
                suggested_fallback="COPY_CAPTION",
                metadata={"duration_seconds": float(probe_duration), "max_duration_seconds": max_dur},
            )

        # Stage 2 & 3: Download e transcodificação em TemporaryDirectory isolado
        with tempfile.TemporaryDirectory(prefix="chefcat_vid_") as tmp_str:
            tmpdir = Path(tmp_str)
            try:
                dl_info = await asyncio.wait_for(
                    asyncio.to_thread(_download_sync, canonical, tmpdir, req.include_subtitles, self.settings),
                    timeout=65.0,
                )
            except TimeoutError as exc:
                raise VideoExtractionFailure(
                    status_code=504,
                    error_code="EXTRACTOR_TIMEOUT",
                    platform=platform,
                    message="O download do vídeo demorou mais que o esperado.",
                    retryable=True,
                    suggested_fallback="COPY_CAPTION",
                ) from exc
            except Exception as exc:
                raise classify_yt_dlp_error(exc, platform) from exc

            subtitles_text, subtitles_lang = _read_downloaded_subtitles(tmpdir) if req.include_subtitles else (None, None)
            media_file = _pick_downloaded_media_file(tmpdir)

            warnings: list[str] = []
            audio_bytes: bytes | None = None
            audio_mime: str | None = None
            audio_name: str | None = None
            frames: list[tuple[str, bytes]] = []
            has_audio = False
            actual_duration = float(dl_info.get("duration") or probe_duration or 0.0) or None

            if media_file is not None:
                has_video, stream_has_audio, probed_dur = await _probe_media_streams(media_file)
                if probed_dur is not None:
                    actual_duration = probed_dur
                if actual_duration is not None and actual_duration > float(max_dur) + 1.0:
                    raise VideoExtractionFailure(
                        status_code=422,
                        error_code="VIDEO_TOO_LONG",
                        platform=platform,
                        message=f"O vídeo ultrapassa o limite de {max_dur} segundos.",
                        retryable=False,
                        suggested_fallback="COPY_CAPTION",
                        metadata={"duration_seconds": actual_duration, "max_duration_seconds": max_dur},
                    )

                if stream_has_audio:
                    audio_bytes, audio_mime, audio_name = await _extract_audio(media_file, tmpdir, req.audio_format)
                    has_audio = audio_bytes is not None

                if has_video:
                    target_frames = _compute_target_frames(actual_duration, min(req.max_frames, self.settings.max_video_frames))
                    frames = await _extract_keyframes(media_file, tmpdir, actual_duration, target_frames)
            else:
                warnings.append("NO_MEDIA_FILE_DOWNLOADED")

            # Garante orçamento máximo de payload (~4 MB)
            while frames and ((len(audio_bytes or b"") + sum(len(b) for _, b in frames)) > self.settings.max_response_bytes):
                if len(frames) > 1:
                    frames.pop(len(frames) // 2)
                else:
                    frames.pop()
                if "FRAMES_TRUNCATED_BY_BUDGET" not in warnings:
                    warnings.append("FRAMES_TRUNCATED_BY_BUDGET")

            if (
                not (dl_info.get("title") or probe_info.get("title"))
                and not (dl_info.get("description") or probe_info.get("description"))
                and not subtitles_text
                and audio_bytes is None
                and not frames
            ):
                raise VideoExtractionFailure(
                    status_code=422,
                    error_code="NO_EXTRACTABLE_MEDIA",
                    platform=platform,
                    message="Não foi possível extrair áudio, frames ou legenda deste link.",
                    suggested_fallback="COPY_CAPTION",
                )

            frame_timestamps: list[float] = []
            if frames and actual_duration:
                step = actual_duration / (len(frames) + 1)
                frame_timestamps = [round(step * (i + 1), 2) for i in range(len(frames))]

            uploader = dl_info.get("uploader") or dl_info.get("channel") or probe_info.get("uploader")
            if isinstance(uploader, str) and uploader and not uploader.startswith("@"):
                uploader = uploader.strip()

            caption = (dl_info.get("description") or probe_info.get("description") or "").strip() or None
            if caption and len(caption) > 4000:
                caption = caption[:4000].rstrip() + "..."

            metadata = ExtractMetadata(
                request_id=request_id,
                source_url=req.url,
                canonical_url=canonical,
                platform=platform,
                title=(dl_info.get("title") or probe_info.get("title") or None),
                uploader=uploader,
                caption=caption,
                subtitles_text=subtitles_text,
                subtitles_language=subtitles_lang,
                duration_seconds=actual_duration,
                has_audio=has_audio,
                audio_mime_type=audio_mime,
                audio_bytes=len(audio_bytes) if audio_bytes else 0,
                frame_count=len(frames),
                frames_total_bytes=sum(len(b) for _, b in frames),
                frame_timestamps_sec=frame_timestamps,
                warnings=warnings,
            )
            return ExtractedBundle(
                metadata=metadata,
                audio_bytes=audio_bytes,
                audio_filename=audio_name,
                frames=frames,
            )
