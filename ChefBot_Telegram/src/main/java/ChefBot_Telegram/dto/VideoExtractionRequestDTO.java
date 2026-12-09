package ChefBot_Telegram.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record VideoExtractionRequestDTO(
    String url,
    @JsonProperty("max_duration_seconds") int maxDurationSeconds,
    @JsonProperty("max_frames") int maxFrames,
    @JsonProperty("audio_format") String audioFormat,
    @JsonProperty("include_subtitles") boolean includeSubtitles
) {}
