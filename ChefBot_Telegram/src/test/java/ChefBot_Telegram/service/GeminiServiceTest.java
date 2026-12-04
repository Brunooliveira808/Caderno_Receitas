package ChefBot_Telegram.service;

import ChefBot_Telegram.config.RestClientConfig;
import ChefBot_Telegram.dto.RecipeResponseDTO;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class GeminiServiceTest {

    private GeminiService geminiService;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new RestClientConfig().objectMapper();
        RestClient restClient = RestClient.builder().build();
        geminiService = new GeminiService(restClient, objectMapper);
    }

    @Test
    @DisplayName("Deve limpar marcadores de markdown do JSON de forma segura")
    void shouldCleanMarkdownFences() {
        String markdownJson = "```json\n{\"title\": \"Bolo de Milho\"}\n```";
        String cleaned = GeminiService.cleanJsonContent(markdownJson);
        assertEquals("{\"title\": \"Bolo de Milho\"}", cleaned);

        String rawJson = "{\"title\": \"Pudim\"}";
        assertEquals(rawJson, GeminiService.cleanJsonContent(rawJson));
    }

    @Test
    @DisplayName("Deve fazer o parse de resposta da Gemini API com candidatos válidos")
    void shouldParseGeminiResponseSuccessfully() throws Exception {
        String geminiApiResponseBody = """
            {
              "candidates": [
                {
                  "content": {
                    "parts": [
                      {
                        "text": "```json\\n{\\n  \\"isRecipe\\": true,\\n  \\"refusalReason\\": null,\\n  \\"title\\": \\"Bolo de Cenoura da Vovó\\",\\n  \\"category\\": \\"Sobremesa\\",\\n  \\"sourceAuthor\\": \\"Vovó Ana\\",\\n  \\"prepTimeMinutes\\": 45,\\n  \\"portions\\": 8,\\n  \\"ingredients\\": [\\n    {\\n      \\"name\\": \\"Cenoura\\",\\n      \\"quantity\\": \\"3\\",\\n      \\"unit\\": \\"unidades\\",\\n      \\"notes\\": \\"raladas\\"\\n    }\\n  ],\\n  \\"instructions\\": [\\n    {\\n      \\"stepNumber\\": 1,\\n      \\"description\\": \\"Bata as cenouras no liquidificador\\"\\n    }\\n  ]\\n}\\n```"
                      }
                    ]
                  }
                }
              ]
            }
            """;

        RecipeResponseDTO dto = geminiService.parseGeminiResponse(geminiApiResponseBody);

        assertNotNull(dto);
        assertTrue(dto.isRecipe());
        assertEquals("Bolo de Cenoura da Vovó", dto.title());
        assertEquals("Sobremesa", dto.category());
        assertEquals("Vovó Ana", dto.sourceAuthor());
        assertEquals(45, dto.prepTimeMinutes());
        assertEquals(8, dto.portions());
        assertEquals(1, dto.ingredients().size());
        assertEquals("Cenoura", dto.ingredients().get(0).name());
        assertEquals("3", dto.ingredients().get(0).quantity());
        assertEquals(1, dto.instructions().size());
        assertEquals(1, dto.instructions().get(0).stepNumber());
        assertEquals("Bata as cenouras no liquidificador", dto.instructions().get(0).description());
    }

    @Test
    @DisplayName("Deve interpretar recusa quando o texto não for receita culinária")
    void shouldHandleNonRecipeResponse() throws Exception {
        String geminiApiResponseBody = """
            {
              "candidates": [
                {
                  "content": {
                    "parts": [
                      {
                        "text": "{\\"isRecipe\\": false, \\"refusalReason\\": \\"Mensagem não contém uma receita culinária.\\", \\"title\\": null, \\"ingredients\\": [], \\"instructions\\": []}"
                      }
                    ]
                  }
                }
              ]
            }
            """;

        RecipeResponseDTO dto = geminiService.parseGeminiResponse(geminiApiResponseBody);

        assertNotNull(dto);
        assertFalse(dto.isRecipe());
        assertEquals("Mensagem não contém uma receita culinária.", dto.refusalReason());
        assertNull(dto.title());
    }

    @Test
    @DisplayName("Deve sanitizar formatos de áudio removendo parâmetros de codec e aceitando formatos comuns")
    void shouldSanitizeAudioMimeTypesCorrectly() {
        assertEquals("audio/webm", GeminiService.sanitizeAudioMimeType("audio/webm;codecs=opus"));
        assertEquals("audio/mp4", GeminiService.sanitizeAudioMimeType("audio/mp4; codecs=mp4a.40.2"));
        assertEquals("audio/mp4", GeminiService.sanitizeAudioMimeType("audio/x-m4a"));
        assertEquals("audio/mp3", GeminiService.sanitizeAudioMimeType("audio/mpeg"));
        assertEquals("audio/ogg", GeminiService.sanitizeAudioMimeType("audio/ogg;codecs=opus"));
        assertEquals("audio/ogg", GeminiService.sanitizeAudioMimeType(null));
        assertEquals("audio/ogg", GeminiService.sanitizeAudioMimeType(""));
    }

    @Test
    @DisplayName("Deve fazer o parse da resposta contendo transcrição de áudio e categoria oficial")
    void shouldParseTranscriptionAndCategory() throws Exception {
        String responseWithTranscript = """
            {
              "candidates": [
                {
                  "content": {
                    "parts": [
                      {
                        "text": "{\\"isRecipe\\": true, \\"title\\": \\"Café com Pão de Queijo\\", \\"category\\": \\"café da manhã\\", \\"transcription\\": \\"Bata os ovos com o queijo e asse por 20 minutos\\", \\"ingredients\\":[], \\"instructions\\":[]}"
                      }
                    ]
                  }
                }
              ]
            }
            """;

        RecipeResponseDTO dto = geminiService.parseGeminiResponse(responseWithTranscript);

        assertNotNull(dto);
        assertTrue(dto.isRecipe());
        assertEquals("Café com Pão de Queijo", dto.title());
        assertEquals("café da manhã", dto.category());
        assertEquals("Bata os ovos com o queijo e asse por 20 minutos", dto.transcription());
    }

    @Test
    @DisplayName("Deve montar payloads com system_instruction nativo e temperature 0.1")
    void shouldBuildPayloadsWithSystemInstructionAndLowTemperature() {
        var textPayload = geminiService.buildTextPayload("Receita de tapioca");
        assertNotNull(textPayload.get("system_instruction"));
        var genConfig = (java.util.Map<?, ?>) textPayload.get("generationConfig");
        assertEquals("application/json", genConfig.get("responseMimeType"));
        assertEquals(0.1, genConfig.get("temperature"));

        var audioPayload = geminiService.buildAudioPayload(new byte[]{1, 2, 3}, "audio/webm;codecs=opus");
        assertNotNull(audioPayload.get("system_instruction"));
    }

    @Test
    @DisplayName("Deve lançar exceção se candidates vier vazio da Gemini API")
    void shouldThrowExceptionWhenCandidatesEmpty() {
        String emptyResponse = "{\"candidates\": []}";

        Exception exception = assertThrows(RuntimeException.class, () -> {
            geminiService.parseGeminiResponse(emptyResponse);
        });

        assertTrue(exception.getMessage().contains("não retornou nenhuma resposta válida"));
    }

    @Test
    @DisplayName("Deve incluir maxOutputTokens e fileData ao montar payload para Gemini Files API")
    void shouldBuildAudioFilePayloadWithMaxOutputTokens() {
        var payload = geminiService.buildAudioFilePayload(
            "https://generativelanguage.googleapis.com/v1beta/files/audio123",
            "audio/mp4; codecs=mp4a.40.2"
        );

        assertNotNull(payload.get("system_instruction"));
        var genConfig = (java.util.Map<?, ?>) payload.get("generationConfig");
        assertEquals("application/json", genConfig.get("responseMimeType"));
        assertEquals(0.1, genConfig.get("temperature"));
        assertEquals(8192, genConfig.get("maxOutputTokens"));

        var contents = (java.util.List<?>) payload.get("contents");
        var firstContent = (java.util.Map<?, ?>) contents.get(0);
        var parts = (java.util.List<?>) firstContent.get("parts");
        var filePart = (java.util.Map<?, ?>) parts.get(0);
        var fileData = (java.util.Map<?, ?>) filePart.get("fileData");
        assertEquals("audio/mp4", fileData.get("mimeType"));
        assertEquals("https://generativelanguage.googleapis.com/v1beta/files/audio123", fileData.get("fileUri"));
    }

    @Test
    @DisplayName("Deve usar inlineData para áudio pequeno sem acionar Files API")
    void shouldUseInlineDataForSmallAudio() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        GeminiService service = new GeminiService(builder.build(), objectMapper);
        ReflectionTestUtils.setField(service, "apiKey", "test-key");
        ReflectionTestUtils.setField(service, "primaryModel", "gemini-3.1-flash-lite");
        service.setInlineAudioMaxBytes(1024);

        String geminiJson = """
            {
              "candidates": [{
                "content": {
                  "parts": [{
                    "text": "{\\"isRecipe\\": true, \\"title\\": \\"Omelete Rápido\\", \\"category\\": \\"café da manhã\\", \\"transcription\\": \\"2 ovos e sal\\", \\"ingredients\\": [], \\"instructions\\": []}"
                  }]
                }
              }]
            }
            """;

        server.expect(requestTo("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.1-flash-lite:generateContent?key=test-key"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(content().string(containsString("\"inlineData\"")))
            .andRespond(withSuccess(geminiJson, MediaType.APPLICATION_JSON));

        RecipeResponseDTO result = service.extractRecipeFromAudio(new byte[100], "audio/webm;codecs=opus");

        server.verify();
        assertTrue(result.isRecipe());
        assertEquals("Omelete Rápido", result.title());
    }

    @Test
    @DisplayName("Deve usar Gemini Files API com upload e cleanup DELETE para áudios maiores que o limiar")
    void shouldUseGeminiFilesApiAndCleanupForLargeAudio() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        GeminiService service = new GeminiService(builder.build(), objectMapper);
        ReflectionTestUtils.setField(service, "apiKey", "test-key");
        ReflectionTestUtils.setField(service, "primaryModel", "gemini-3.1-flash-lite");
        service.setInlineAudioMaxBytes(64);

        String uploadResponse = """
            {
              "file": {
                "name": "files/long-audio-123",
                "uri": "https://generativelanguage.googleapis.com/v1beta/files/long-audio-123",
                "state": "ACTIVE"
              }
            }
            """;

        String geminiJson = """
            {
              "candidates": [{
                "content": {
                  "parts": [{
                    "text": "{\\"isRecipe\\": true, \\"title\\": \\"Feijoada Completa\\", \\"category\\": \\"almoço\\", \\"transcription\\": \\"Resumo da feijoada\\", \\"ingredients\\": [], \\"instructions\\": []}"
                  }]
                }
              }]
            }
            """;

        server.expect(requestTo("https://generativelanguage.googleapis.com/upload/v1beta/files?uploadType=media&key=test-key"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(header("Content-Type", "audio/mp4"))
            .andRespond(withSuccess(uploadResponse, MediaType.APPLICATION_JSON));

        server.expect(requestTo("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.1-flash-lite:generateContent?key=test-key"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(content().string(containsString("\"fileData\"")))
            .andExpect(content().string(containsString("https://generativelanguage.googleapis.com/v1beta/files/long-audio-123")))
            .andRespond(withSuccess(geminiJson, MediaType.APPLICATION_JSON));

        server.expect(requestTo("https://generativelanguage.googleapis.com/v1beta/files/long-audio-123?key=test-key"))
            .andExpect(method(HttpMethod.DELETE))
            .andRespond(withSuccess());

        RecipeResponseDTO result = service.extractRecipeFromAudio(new byte[256], "audio/mp4");

        server.verify();
        assertTrue(result.isRecipe());
        assertEquals("Feijoada Completa", result.title());
    }

    @Test
    @DisplayName("Deve resolver gemini.api.key via propriedade/variável de ambiente e enviar na chamada à API")
    void shouldBindGeminiApiKeyFromEnvironmentAndUseInRequest() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        GeminiService service = new GeminiService(builder.build(), objectMapper);
        ReflectionTestUtils.setField(service, "apiKey", "env-gemini-key-123");
        ReflectionTestUtils.setField(service, "primaryModel", "gemini-3.1-flash-lite");

        String geminiJson = """
            {
              "candidates": [{
                "content": {
                  "parts": [{
                    "text": "{\\"isRecipe\\": true, \\"title\\": \\"Café Coado\\", \\"category\\": \\"bebida\\", \\"transcription\\": \\"Café coado\\", \\"ingredients\\": [], \\"instructions\\": []}"
                  }]
                }
              }]
            }
            """;

        server.expect(requestTo("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.1-flash-lite:generateContent?key=env-gemini-key-123"))
            .andExpect(method(HttpMethod.POST))
            .andRespond(withSuccess(geminiJson, MediaType.APPLICATION_JSON));

        RecipeResponseDTO result = service.extractRecipeFromText("Café coado com 2 colheres de pó");

        server.verify();
        assertTrue(result.isRecipe());
        assertEquals("Café Coado", result.title());
    }
}
