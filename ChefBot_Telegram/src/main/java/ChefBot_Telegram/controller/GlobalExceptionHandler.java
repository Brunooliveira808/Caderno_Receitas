package ChefBot_Telegram.controller;

import ChefBot_Telegram.exception.InvalidVideoUrlException;
import ChefBot_Telegram.exception.VideoExtractionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, String>> handleMaxUploadSizeExceeded(MaxUploadSizeExceededException ex) {
        log.warn("Upload rejeitado por exceder o limite máximo configurado: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE)
            .body(Map.of(
                "error",
                "O arquivo de áudio excede o limite máximo permitido (50 MB). Tente gravar um áudio mais curto."
            ));
    }

    @ExceptionHandler(InvalidVideoUrlException.class)
    public ResponseEntity<Map<String, String>> handleInvalidVideoUrl(InvalidVideoUrlException ex) {
        Map<String, String> body = new LinkedHashMap<>();
        body.put("error", ex.getMessage());
        body.put("code", ex.getCode());
        return ResponseEntity.status(ex.getStatus()).body(body);
    }

    @ExceptionHandler(VideoExtractionException.class)
    public ResponseEntity<Map<String, String>> handleVideoExtraction(VideoExtractionException ex) {
        Map<String, String> body = new LinkedHashMap<>();
        body.put("error", ex.getMessage());
        body.put("code", ex.getErrorCode());
        if (ex.getSuggestedFallback() != null && !ex.getSuggestedFallback().isBlank()) {
            body.put("suggestedFallback", ex.getSuggestedFallback());
        }

        ResponseEntity.BodyBuilder builder = ResponseEntity.status(ex.getStatus());
        if (ex.getRetryAfterSeconds() != null && ex.getRetryAfterSeconds() > 0) {
            builder.header(HttpHeaders.RETRY_AFTER, String.valueOf(ex.getRetryAfterSeconds()));
        }
        return builder.body(body);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, String>> handleMalformedJson(HttpMessageNotReadableException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
            .body(Map.of(
                "error", "Corpo da requisição JSON inválido ou malformado.",
                "code", "MALFORMED_JSON"
            ));
    }
}
