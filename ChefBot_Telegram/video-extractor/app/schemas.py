from __future__ import annotations

from typing import Literal
from pydantic import BaseModel, Field


class ExtractRequest(BaseModel):
    url: str = Field(..., min_length=1, max_length=2048)
    max_duration_seconds: int = Field(default=90, ge=1, le=90)
    max_frames: int = Field(default=6, ge=0, le=6)
    audio_format: Literal["ogg", "mp3"] = "ogg"
    include_subtitles: bool = True


class ExtractMetadata(BaseModel):
    request_id: str
    source_url: str
    canonical_url: str
    platform: str
    title: str | None = None
    uploader: str | None = None
    caption: str | None = None
    subtitles_text: str | None = None
    subtitles_language: str | None = None
    duration_seconds: float | None = None
    has_audio: bool = False
    audio_mime_type: str | None = None
    audio_bytes: int = 0
    frame_count: int = 0
    frames_total_bytes: int = 0
    frame_timestamps_sec: list[float] = Field(default_factory=list)
    warnings: list[str] = Field(default_factory=list)


class ErrorResponse(BaseModel):
    error_code: str
    platform: str | None = None
    message: str
    detail: str | None = None
    retryable: bool = False
    suggested_fallback: str | None = None
    metadata: dict | None = None
