package ChefBot_Telegram.exception;

import org.springframework.http.HttpStatus;

public class InvalidVideoUrlException extends RuntimeException {

    private final String code;
    private final HttpStatus status;

    public InvalidVideoUrlException(String code, String message, HttpStatus status) {
        super(message);
        this.code = code;
        this.status = status != null ? status : HttpStatus.BAD_REQUEST;
    }

    public InvalidVideoUrlException(String message) {
        this("VIDEO_URL_INVALID_SYNTAX", message, HttpStatus.BAD_REQUEST);
    }

    public String getCode() {
        return code;
    }

    public HttpStatus getStatus() {
        return status;
    }
}
