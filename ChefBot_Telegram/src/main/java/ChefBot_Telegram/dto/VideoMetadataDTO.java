package ChefBot_Telegram.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

public record VideoMetadataDTO(
    @JsonProperty("request_id") String requestId,
    @JsonProperty("source_url") String sourceUrl,
    @JsonProperty("canonical_url") String canonicalUrl,
    String platform,
    String title,
    String uploader,
    String caption,
    @JsonProperty("subtitles_text") String subtitlesText,
    @JsonProperty("subtitles_language") String subtitlesLanguage,
    @JsonProperty("duration_seconds") Double durationSeconds,
    @JsonProperty("has_audio") boolean hasAudio,
    @JsonProperty("audio_mime_type") String audioMimeType,
    @JsonProperty("audio_bytes") int audioBytes,
    @JsonProperty("frame_count") int frameCount,
    @JsonProperty("frames_total_bytes") int framesTotalBytes,
    @JsonProperty("frame_timestamps_sec") List<Double> frameTimestampsSec,
    List<String> warnings
) {}
