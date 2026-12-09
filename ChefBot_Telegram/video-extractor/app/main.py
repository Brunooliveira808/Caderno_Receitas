from __future__ import annotations

from contextlib import asynccontextmanager
import shutil
import uuid

from fastapi import Depends, FastAPI, Header, Response
from fastapi.responses import JSONResponse
import yt_dlp

from app.config import Settings, load_settings
from app.extractor import ExtractedBundle, VideoExtractionFailure, VideoExtractorService
from app.schemas import ErrorResponse, ExtractRequest
from app.security import UnsafeVideoUrlError, make_internal_token_dependency

_settings: Settings | None = None
_extractor_service: VideoExtractorService | None = None


def get_settings() -> Settings:
    global _settings
    if _settings is None:
        _settings = load_settings()
    return _settings


def get_extractor_service() -> VideoExtractorService:
    global _extractor_service
    if _extractor_service is None:
        _extractor_service = VideoExtractorService(get_settings())
    return _extractor_service


@asynccontextmanager
async def lifespan(_app: FastAPI):
    settings = load_settings()
    global _settings, _extractor_service
    _settings = settings
    _extractor_service = VideoExtractorService(settings)
    yield


def _build_multipart_payload(bundle: ExtractedBundle) -> tuple[bytes, str]:
    boundary = f"----ChefCatBoundary{uuid.uuid4().hex}"
    crlf = b"\r\n"
    chunks: list[bytes] = []

    def add_part(name: str, content_type: str, data: bytes, filename: str | None = None) -> None:
        disposition = f'Content-Disposition: form-data; name="{name}"'
        if filename:
            disposition += f'; filename="{filename}"'
        chunks.append(f"--{boundary}".encode("ascii") + crlf)
        chunks.append(disposition.encode("ascii") + crlf)
        chunks.append(f"Content-Type: {content_type}".encode("ascii") + crlf)
        chunks.append(crlf)
        chunks.append(data)
        chunks.append(crlf)

    meta_bytes = bundle.metadata.model_dump_json().encode("utf-8")
    add_part("metadata", "application/json; charset=utf-8", meta_bytes)

    if bundle.audio_bytes and bundle.metadata.audio_mime_type:
        add_part(
            "audio",
            bundle.metadata.audio_mime_type,
            bundle.audio_bytes,
            filename=bundle.audio_filename or "audio.ogg",
        )

    for idx, (fname, fbytes) in enumerate(bundle.frames, start=1):
        add_part("frames", "image/jpeg", fbytes, filename=fname or f"frame_{idx:02d}.jpg")

    chunks.append(f"--{boundary}--".encode("ascii") + crlf)
    return b"".join(chunks), boundary


_verify_internal_token = make_internal_token_dependency(get_settings)


def create_app() -> FastAPI:
    env_is_prod = get_settings().env == "prod"
    app = FastAPI(
        title="ChefCat Video Extractor",
        lifespan=lifespan,
        docs_url=None if env_is_prod else "/docs",
        redoc_url=None if env_is_prod else "/redoc",
        openapi_url=None if env_is_prod else "/openapi.json",
    )

    @app.get("/health")
    async def health():
        svc = get_extractor_service()
        settings = get_settings()
        active = settings.max_concurrent_jobs - svc.semaphore._value  # noqa: SLF001
        return {
            "status": "ok",
            "yt_dlp_version": yt_dlp.version.__version__,
            "node_available": shutil.which("node") is not None,
            "ffmpeg_available": shutil.which("ffmpeg") is not None,
            "active_jobs": max(0, active),
            "max_concurrent_jobs": settings.max_concurrent_jobs,
        }

    @app.post("/v1/extract", dependencies=[Depends(_verify_internal_token)])
    async def extract_video(
        req: ExtractRequest,
        x_request_id: str | None = Header(default=None, alias="X-Request-Id"),
    ):
        svc = get_extractor_service()
        try:
            bundle = await svc.extract(req, request_id=x_request_id)
        except UnsafeVideoUrlError as exc:
            err = ErrorResponse(
                error_code=exc.code,
                message=exc.message,
                retryable=False,
            )
            return JSONResponse(status_code=exc.status_code, content=err.model_dump())
        except VideoExtractionFailure as exc:
            err = ErrorResponse(
                error_code=exc.error_code,
                platform=exc.platform,
                message=exc.message,
                detail=exc.detail,
                retryable=exc.retryable,
                suggested_fallback=exc.suggested_fallback,
                metadata=exc.metadata,
            )
            headers = {"Retry-After": "10"} if exc.error_code == "SERVICE_BUSY" else None
            return JSONResponse(status_code=exc.status_code, content=err.model_dump(), headers=headers)

        body, boundary = _build_multipart_payload(bundle)
        return Response(
            content=body,
            status_code=200,
            media_type=f"multipart/form-data; boundary={boundary}",
        )

    return app


app = create_app()
