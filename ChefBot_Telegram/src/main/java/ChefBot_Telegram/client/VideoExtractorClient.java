package ChefBot_Telegram.client;

import ChefBot_Telegram.dto.ExtractedVideoMediaDTO;
import ChefBot_Telegram.dto.VideoExtractionRequestDTO;
import ChefBot_Telegram.dto.VideoExtractorErrorDTO;
import ChefBot_Telegram.exception.VideoExtractionException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

@Component
public class VideoExtractorClient {

    private static final Logger log = LoggerFactory.getLogger(VideoExtractorClient.class);
    private static final int MIN_SECRET_BYTES = 32;
    private static final int DEFAULT_MAX_DURATION_SECONDS = 90;
    private static final int DEFAULT_MAX_FRAMES = 6;

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String baseUrl;
    private final String internalToken;
    private final boolean configured;

    @Autowired
    public VideoExtractorClient(
            @Qualifier("videoExtractorRestClient") RestClient restClient,
            ObjectMapper objectMapper,
            @Value("${video.extractor.base-url:http://127.0.0.1:8001}") String baseUrl,
            @Value("${video.extractor.internal-token:}") String internalToken,
            Environment environment) {
        this.restClient = restClient;
        this.objectMapper = objectMapper;
        this.baseUrl = normalizeBaseUrl(baseUrl);

        boolean isProd = environment != null && environment.acceptsProfiles(Profiles.of("prod"));
        boolean hasStrongToken = internalToken != null && internalToken.getBytes(StandardCharsets.UTF_8).length >= MIN_SECRET_BYTES;
        boolean hasValidUrl = this.baseUrl != null && !this.baseUrl.isBlank();

        if (isProd) {
            if (!hasStrongToken || !hasValidUrl) {
                log.warn("Extração de vídeo em produção está DESATIVADA (configure INTERNAL_SERVICE_SECRET >= 32 bytes e VIDEO_EXTRACTOR_URL para habilitar). O app seguirá funcionando normalmente para áudio, texto e caderno.");
                this.configured = false;
                this.internalToken = "";
            } else {
                this.configured = true;
                this.internalToken = internalToken;
            }
        } else {
            this.configured = hasValidUrl;
            this.internalToken = (internalToken == null || internalToken.isBlank())
                ? "dev-local-video-extractor-secret-min-32b"
                : internalToken;
        }
    }

    VideoExtractorClient(RestClient restClient, ObjectMapper objectMapper, String baseUrl, String internalToken) {
        this(restClient, objectMapper, baseUrl, internalToken, null);
    }

    public boolean isConfigured() {
        return configured;
    }

    public ExtractedVideoMediaDTO extractVideoContext(String canonicalUrl) {
        if (!configured) {
            throw new VideoExtractionException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "VIDEO_IMPORT_NOT_CONFIGURED",
                "A importação por link de vídeo não está habilitada neste servidor no momento.",
                "COPY_CAPTION",
                null,
                null
            );
        }
        String endpoint = baseUrl + "/v1/extract";
        String requestId = UUID.randomUUID().toString();
        VideoExtractionRequestDTO body = new VideoExtractionRequestDTO(
            canonicalUrl,
            DEFAULT_MAX_DURATION_SECONDS,
            DEFAULT_MAX_FRAMES,
            "ogg",
            true
        );

        try {
            return restClient.post()
                .uri(endpoint)
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-Internal-Token", internalToken)
                .header("X-Request-Id", requestId)
                .body(body)
                .exchange((request, response) -> {
                    int statusCode = response.getStatusCode().value();
                    if (statusCode >= 400) {
                        throw mapErrorResponse(statusCode, response.getBody().readAllBytes());
                    }
                    MediaType contentType = response.getHeaders().getContentType();
                    String boundary = contentType != null ? contentType.getParameter("boundary") : null;
                    ExtractedVideoMediaDTO parsed = MultipartResponseParser.parse(
                        response.getBody(),
                        boundary,
                        objectMapper
                    );
                    if (isContextEmpty(parsed)) {
                        throw new VideoExtractionException(
                            HttpStatus.UNPROCESSABLE_ENTITY,
                            "NO_EXTRACTABLE_MEDIA",
                            "Não foi possível extrair áudio, frames ou legenda deste vídeo.",
                            "COPY_CAPTION",
                            null,
                            null
                        );
                    }
                    return parsed;
                });
        } catch (VideoExtractionException ex) {
            throw ex;
        } catch (ResourceAccessException ex) {
            Throwable root = rootCause(ex);
            if (root instanceof SocketTimeoutException || root instanceof HttpTimeoutException) {
                throw new VideoExtractionException(
                    HttpStatus.GATEWAY_TIMEOUT,
                    "VIDEO_EXTRACTOR_TIMEOUT",
                    "Tempo limite excedido ao processar o vídeo. Tente um vídeo mais curto.",
                    "COPY_CAPTION",
                    null,
                    ex
                );
            }
            log.warn("Falha de conectividade ao chamar video-extractor (requestId={}): {}", requestId, ex.getClass().getSimpleName());
            throw new VideoExtractionException(
                HttpStatus.BAD_GATEWAY,
                "VIDEO_EXTRACTOR_UNAVAILABLE",
                "Serviço de extração de vídeo indisponível no momento.",
                "COPY_CAPTION",
                null,
                ex
            );
        } catch (Exception ex) {
            log.warn("Erro inesperado na comunicação com video-extractor (requestId={}): {}", requestId, ex.getClass().getSimpleName());
            throw new VideoExtractionException(
                HttpStatus.BAD_GATEWAY,
                "VIDEO_EXTRACTOR_UNAVAILABLE",
                "Não foi possível processar o vídeo no momento. Tente colar a legenda da receita.",
                "COPY_CAPTION",
                null,
                ex
            );
        }
    }

    private VideoExtractionException mapErrorResponse(int rawStatus, byte[] rawBody) {
        VideoExtractorErrorDTO err = null;
        if (rawBody != null && rawBody.length > 0) {
            try {
                err = objectMapper.readValue(rawBody, VideoExtractorErrorDTO.class);
            } catch (IOException ignored) {
                // ignora corpo não-JSON mantendo mensagem sanitizada
            }
        }

        HttpStatus mappedStatus = switch (rawStatus) {
            case 400 -> HttpStatus.BAD_REQUEST;
            case 413 -> HttpStatus.CONTENT_TOO_LARGE;
            case 422 -> HttpStatus.UNPROCESSABLE_ENTITY;
            case 429 -> HttpStatus.TOO_MANY_REQUESTS;
            case 503 -> HttpStatus.SERVICE_UNAVAILABLE;
            case 504 -> HttpStatus.GATEWAY_TIMEOUT;
            default -> HttpStatus.BAD_GATEWAY;
        };

        String code = (err != null && err.errorCode() != null) ? err.errorCode() : "VIDEO_EXTRACTOR_UNAVAILABLE";
        String msg = (err != null && err.message() != null && !err.message().isBlank())
            ? err.message()
            : "Não foi possível extrair os dados deste vídeo no momento.";
        String fallback = err != null ? err.suggestedFallback() : "COPY_CAPTION";
        Long retryAfter = ("SERVICE_BUSY".equals(code) || rawStatus == 429) ? 10L : null;

        return new VideoExtractionException(mappedStatus, code, msg, fallback, retryAfter, null);
    }

    private static boolean isContextEmpty(ExtractedVideoMediaDTO dto) {
        if (dto == null || dto.metadata() == null) return true;
        var m = dto.metadata();
        boolean hasText = (m.title() != null && !m.title().isBlank())
            || (m.caption() != null && !m.caption().isBlank())
            || (m.subtitlesText() != null && !m.subtitlesText().isBlank());
        boolean hasAudio = dto.audioBytes() != null && dto.audioBytes().length > 0;
        boolean hasFrames = dto.frames() != null && !dto.frames().isEmpty();
        return !hasText && !hasAudio && !hasFrames;
    }

    private static String normalizeBaseUrl(String raw) {
        if (raw == null || raw.isBlank()) {
            return "http://127.0.0.1:8001";
        }
        String trimmed = raw.trim();
        return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }

    private static Throwable rootCause(Throwable t) {
        Throwable cur = t;
        while (cur.getCause() != null && cur.getCause() != cur) {
            cur = cur.getCause();
        }
        return cur;
    }
}
