from dataclasses import dataclass
import os


DEV_DEFAULT_INTERNAL_SECRET = "dev-local-video-extractor-secret-min-32b"
MIN_INTERNAL_SECRET_BYTES = 32


@dataclass(frozen=True)
class Settings:
    env: str
    internal_token: str
    max_video_duration_seconds: int
    max_video_frames: int
    max_concurrent_jobs: int
    max_download_bytes: int
    max_response_bytes: int
    cookies_file: str | None


def load_settings() -> Settings:
    env = os.getenv("CHEFCAT_ENV", "dev").strip().lower()
    raw_token = os.getenv("INTERNAL_SERVICE_SECRET", "").strip()

    if env == "prod":
        if not raw_token or len(raw_token.encode("utf-8")) < MIN_INTERNAL_SECRET_BYTES:
            raise RuntimeError(
                "INTERNAL_SERVICE_SECRET must be configured (>= 32 UTF-8 bytes) when CHEFCAT_ENV=prod."
            )
        token = raw_token
    else:
        token = raw_token or DEV_DEFAULT_INTERNAL_SECRET

    return Settings(
        env=env,
        internal_token=token,
        max_video_duration_seconds=max(1, min(90, int(os.getenv("MAX_VIDEO_DURATION_SECONDS", "90")))),
        max_video_frames=max(0, min(6, int(os.getenv("MAX_VIDEO_FRAMES", "6")))),
        max_concurrent_jobs=max(1, min(4, int(os.getenv("MAX_CONCURRENT_JOBS", "2")))),
        max_download_bytes=25 * 1024 * 1024,
        max_response_bytes=4 * 1024 * 1024,
        cookies_file=os.getenv("YTDLP_COOKIES_FILE") or None,
    )
