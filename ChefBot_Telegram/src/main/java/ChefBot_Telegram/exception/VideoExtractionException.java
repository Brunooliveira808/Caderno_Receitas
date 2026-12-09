package ChefBot_Telegram.exception;

import org.springframework.http.HttpStatus;

public class VideoExtractionException extends RuntimeException {

    private final HttpStatus status;
    private final String errorCode;
    private final String suggestedFallback;
    private final Long retryAfterSeconds;

    public VideoExtractionException(
            HttpStatus status,
            String errorCode,
            String message,
            String suggestedFallback,
            Long retryAfterSeconds,
            Throwable cause) {
        super(message, cause);
        this.status = status != null ? status : HttpStatus.BAD_GATEWAY;
        this.errorCode = errorCode != null ? errorCode : "VIDEO_EXTRACTION_ERROR";
        this.suggestedFallback = suggestedFallback;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public VideoExtractionException(HttpStatus status, String errorCode, String message) {
        this(status, errorCode, message, null, null, null);
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public String getSuggestedFallback() {
        return suggestedFallback;
    }

    public Long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
