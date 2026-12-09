package ChefBot_Telegram.service;

import ChefBot_Telegram.config.RestClientConfig;
import ChefBot_Telegram.dto.ExtractedVideoMediaDTO;
import ChefBot_Telegram.dto.RecipeResponseDTO;
import ChefBot_Telegram.dto.VideoMetadataDTO;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class GeminiServiceVideoTest {

    private GeminiService geminiService;
    private MockRestServiceServer mockServer;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new RestClientConfig().objectMapper();
        RestClient.Builder builder = RestClient.builder();
        mockServer = MockRestServiceServer.bindTo(builder).build();
        geminiService = new GeminiService(builder.build(), objectMapper);
        ReflectionTestUtils.setField(geminiService, "apiKey", "test-key");
        ReflectionTestUtils.setField(geminiService, "primaryModel", "gemini-3.1-flash-lite");
    }

    @Test
    void buildVideoContextPayloadCombinesTextAudioAndUpTo6Frames() {
        VideoMetadataDTO meta = new VideoMetadataDTO(
            "req-1", "https://www.instagram.com/reel/abc/", "https://www.instagram.com/reel/abc/",
            "instagram", "Pudim Rápido", "@chefcat", "1 lata de leite condensado", "Misture tudo",
            "pt", 40.0, true, "audio/ogg", 4, 8, 8, List.of(), List.of()
        );
        List<byte[]> eightFrames = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            eightFrames.add(new byte[]{(byte) 0xFF, (byte) 0xD8});
        }

        ExtractedVideoMediaDTO media = new ExtractedVideoMediaDTO(meta, new byte[]{1, 2, 3, 4}, "audio/ogg", eightFrames);
        Map<String, Object> payload = geminiService.buildVideoContextPayload(media, null, "audio/ogg");

        List<?> contents = (List<?>) payload.get("contents");
        Map<?, ?> firstContent = (Map<?, ?>) contents.get(0);
        List<?> parts = (List<?>) firstContent.get("parts");

        // 1 text context + 1 audio inlineData + 6 capped JPEG frames + 1 final instruction = 9 parts
        assertEquals(9, parts.size());
        Map<?, ?> contextPart = (Map<?, ?>) parts.get(0);
        assertTrue(contextPart.get("text").toString().contains("Pudim Rápido"));
        assertTrue(contextPart.get("text").toString().contains("1 lata de leite condensado"));
    }

    @Test
    void extractRecipeFromVideoContextCallsGeminiAndParsesResponse() {
        VideoMetadataDTO meta = new VideoMetadataDTO(
            "req-2", "https://youtu.be/dQw4w9WgXcQ", "https://youtu.be/dQw4w9WgXcQ",
            "youtube", "Suco Verde", "@nutrichef", "Couve e limão", null,
            null, 25.0, true, "audio/ogg", 3, 1, 2, List.of(10.0), List.of()
        );
        ExtractedVideoMediaDTO media = new ExtractedVideoMediaDTO(
            meta, new byte[]{1, 2, 3}, "audio/ogg", List.of(new byte[]{4, 5})
        );

        String geminiJson = """
            {
              "candidates": [{
                "content": {
                  "parts": [{
                    "text": "{\\"isRecipe\\": true, \\"refusalReason\\": null, \\"title\\": \\"Suco Verde\\", \\"category\\": \\"bebida\\", \\"sourceAuthor\\": \\"@nutrichef\\", \\"prepTimeMinutes\\": 5, \\"portions\\": 1, \\"transcription\\": \\"Bata couve com limão\\", \\"ingredients\\": [{\\"name\\": \\"Couve\\", \\"quantity\\": \\"2\\", \\"unit\\": \\"folhas\\", \\"notes\\": null}], \\"instructions\\": [{\\"stepNumber\\": 1, \\"description\\": \\"Bata tudo no liquidificador\\"}]}"
                  }]
                }
              }]
            }
            """;

        mockServer.expect(requestTo("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.1-flash-lite:generateContent?key=test-key"))
            .andExpect(method(HttpMethod.POST))
            .andRespond(withSuccess(geminiJson, MediaType.APPLICATION_JSON));

        RecipeResponseDTO result = geminiService.extractRecipeFromVideoContext(media);
        assertTrue(result.isRecipe());
        assertEquals("Suco Verde", result.title());
        assertEquals("bebida", result.category());
        assertEquals("@nutrichef", result.sourceAuthor());
        mockServer.verify();
    }
}
