package ChefBot_Telegram.client;

import ChefBot_Telegram.config.RestClientConfig;
import ChefBot_Telegram.dto.ExtractedVideoMediaDTO;
import ChefBot_Telegram.exception.VideoExtractionException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class VideoExtractorClientTest {

    private ObjectMapper objectMapper;
    private MockRestServiceServer mockServer;
    private VideoExtractorClient client;

    @BeforeEach
    void setUp() {
        objectMapper = new RestClientConfig().objectMapper();
        RestClient.Builder builder = RestClient.builder();
        mockServer = MockRestServiceServer.bindTo(builder).build();
        client = new VideoExtractorClient(
            builder.build(),
            objectMapper,
            "http://127.0.0.1:8001/",
            "test-internal-service-secret-32-bytes-minimum"
        );
    }

    @Test
    void parsesMultipartResponseSuccessfully() throws Exception {
        String boundary = "TestBoundary123";
        String metaJson = """
            {
              "request_id": "req-1",
              "source_url": "https://www.youtube.com/shorts/dQw4w9WgXcQ",
              "canonical_url": "https://www.youtube.com/shorts/dQw4w9WgXcQ",
              "platform": "youtube",
              "title": "Bolo de Cenoura",
              "uploader": "@chefcat",
              "caption": "3 cenouras",
              "subtitles_text": "Misture os ovos",
              "duration_seconds": 35.0,
              "has_audio": true,
              "audio_mime_type": "audio/ogg",
              "audio_bytes": 4,
              "frame_count": 2,
              "frames_total_bytes": 6,
              "frame_timestamps_sec": [5.0, 20.0],
              "warnings": []
            }
            """;
        byte[] multipart = buildMultipart(boundary, metaJson, new byte[]{1, 2, 3, 4}, new byte[][]{{5, 6, 7}, {8, 9, 10}});

        mockServer.expect(requestTo("http://127.0.0.1:8001/v1/extract"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(header("X-Internal-Token", "test-internal-service-secret-32-bytes-minimum"))
            .andRespond(withSuccess(multipart, MediaType.parseMediaType("multipart/form-data; boundary=" + boundary)));

        ExtractedVideoMediaDTO dto = client.extractVideoContext("https://www.youtube.com/shorts/dQw4w9WgXcQ");

        assertNotNull(dto.metadata());
        assertEquals("Bolo de Cenoura", dto.metadata().title());
        assertArrayEquals(new byte[]{1, 2, 3, 4}, dto.audioBytes());
        assertEquals("audio/ogg", dto.audioMimeType());
        assertEquals(2, dto.frames().size());
        mockServer.verify();
    }

    @Test
    void mapsUpstreamErrorPayloadToDomainException() {
        String errorJson = """
            {
              "error_code": "ANTI_BOT_BLOCKED",
              "platform": "instagram",
              "message": "Instagram bloqueou extração.",
              "retryable": false,
              "suggested_fallback": "COPY_CAPTION"
            }
            """;

        mockServer.expect(requestTo("http://127.0.0.1:8001/v1/extract"))
            .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE)
                .contentType(MediaType.APPLICATION_JSON)
                .body(errorJson));

        VideoExtractionException ex = assertThrows(
            VideoExtractionException.class,
            () -> client.extractVideoContext("https://www.instagram.com/reel/abc/")
        );
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatus());
        assertEquals("ANTI_BOT_BLOCKED", ex.getErrorCode());
        assertEquals("COPY_CAPTION", ex.getSuggestedFallback());
    }

    @Test
    void rejectsOversizedResponseStream() throws Exception {
        String boundary = "BigBoundary";
        byte[] huge = new byte[MultipartResponseParser.MAX_TOTAL_BYTES + 1024];

        mockServer.expect(requestTo("http://127.0.0.1:8001/v1/extract"))
            .andRespond(withSuccess(huge, MediaType.parseMediaType("multipart/form-data; boundary=" + boundary)));

        VideoExtractionException ex = assertThrows(
            VideoExtractionException.class,
            () -> client.extractVideoContext("https://www.youtube.com/shorts/dQw4w9WgXcQ")
        );
        assertEquals("EXTRACTOR_RESPONSE_TOO_LARGE", ex.getErrorCode());
    }

    @Test
    void prodDisablesVideoImportGracefullyWhenInternalSecretMissingOrWeak() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");
        RestClient rc = RestClient.builder().build();

        VideoExtractorClient disabledClient = new VideoExtractorClient(rc, objectMapper, "http://video-extractor:8001", "short", env);
        assertFalse(disabledClient.isConfigured());

        VideoExtractionException ex = assertThrows(
            VideoExtractionException.class,
            () -> disabledClient.extractVideoContext("https://www.youtube.com/shorts/dQw4w9WgXcQ")
        );
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatus());
        assertEquals("VIDEO_IMPORT_NOT_CONFIGURED", ex.getErrorCode());
    }

    private static byte[] buildMultipart(String boundary, String metaJson, byte[] audio, byte[][] frames) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] crlf = "\r\n".getBytes(StandardCharsets.US_ASCII);

        out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.US_ASCII));
        out.write("Content-Disposition: form-data; name=\"metadata\"\r\nContent-Type: application/json\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
        out.write(metaJson.getBytes(StandardCharsets.UTF_8));
        out.write(crlf);

        if (audio != null) {
            out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.US_ASCII));
            out.write("Content-Disposition: form-data; name=\"audio\"; filename=\"audio.ogg\"\r\nContent-Type: audio/ogg\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            out.write(audio);
            out.write(crlf);
        }

        if (frames != null) {
            for (int i = 0; i < frames.length; i++) {
                out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.US_ASCII));
                out.write(("Content-Disposition: form-data; name=\"frames\"; filename=\"frame_" + i + ".jpg\"\r\nContent-Type: image/jpeg\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                out.write(frames[i]);
                out.write(crlf);
            }
        }
        out.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII));
        return out.toByteArray();
    }
}
