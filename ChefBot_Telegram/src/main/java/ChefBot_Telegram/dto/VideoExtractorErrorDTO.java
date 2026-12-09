package ChefBot_Telegram.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record VideoExtractorErrorDTO(
    @JsonProperty("error_code") String errorCode,
    String platform,
    String message,
    String detail,
    boolean retryable,
    @JsonProperty("suggested_fallback") String suggestedFallback
) {}
