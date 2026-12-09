package ChefBot_Telegram.service;

import ChefBot_Telegram.client.VideoExtractorClient;
import ChefBot_Telegram.dto.ExtractedVideoMediaDTO;
import ChefBot_Telegram.dto.IngredientDTO;
import ChefBot_Telegram.dto.InstructionDTO;
import ChefBot_Telegram.dto.RecipeResponseDTO;
import ChefBot_Telegram.dto.VideoMetadataDTO;
import ChefBot_Telegram.exception.VideoExtractionException;
import ChefBot_Telegram.model.AppUser;
import ChefBot_Telegram.model.Recipe;
import ChefBot_Telegram.model.User;
import ChefBot_Telegram.security.VideoUrlValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.HttpStatus;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class VideoImportServiceTest {

    private VideoUrlValidator urlValidator;
    private VideoExtractorClient extractorClient;
    private GeminiService geminiService;
    private RecipeService recipeService;
    private UserService userService;
    private VideoImportService service;
    private AppUser appUser;

    @BeforeEach
    void setUp() {
        urlValidator = Mockito.mock(VideoUrlValidator.class);
        extractorClient = Mockito.mock(VideoExtractorClient.class);
        geminiService = Mockito.mock(GeminiService.class);
        recipeService = Mockito.mock(RecipeService.class);
        userService = Mockito.mock(UserService.class);

        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-09T12:00:00Z"), ZoneOffset.UTC);
        service = new VideoImportService(urlValidator, extractorClient, geminiService, recipeService, userService, 3, 10, fixedClock);

        appUser = new AppUser("chef@test.com", "hash", "Chef Cat");
        appUser.setId(42L);
        appUser.setTelegramChatId(100042L);

        User recipeUser = new User();
        recipeUser.setTelegramChatId(100042L);
        when(userService.getOrCreateRecipeUser(appUser)).thenReturn(recipeUser);
    }

    @Test
    void enrichesAuthorAndUsesIdempotencyCacheOnReplay() {
        String url = "https://www.youtube.com/shorts/dQw4w9WgXcQ";
        when(urlValidator.validateSyntaxAndCanonicalize(url))
            .thenReturn(new VideoUrlValidator.ValidatedVideoUrl(url, "www.youtube.com", "youtube"));

        VideoMetadataDTO meta = new VideoMetadataDTO(
            "r1", url, url, "youtube", "Bolo", "@cheffulano", "Legenda do bolo", null, null,
            30.0, true, "audio/ogg", 3, 1, 2, List.of(5.0), List.of()
        );
        ExtractedVideoMediaDTO extracted = new ExtractedVideoMediaDTO(meta, new byte[]{1, 2, 3}, "audio/ogg", List.of());
        when(extractorClient.extractVideoContext(url)).thenReturn(extracted);

        RecipeResponseDTO aiDto = new RecipeResponseDTO(
            true, null, "Bolo", "sobremesa", null, 30, 6, null,
            List.of(new IngredientDTO("Ovo", "3", "un", null)),
            List.of(new InstructionDTO(1, "Bata"))
        );
        when(geminiService.extractRecipeFromVideoContext(extracted)).thenReturn(aiDto);

        Recipe saved = new Recipe();
        saved.setId(77L);
        saved.setTitle("Bolo");
        when(recipeService.saveRecipeFromDTO(any(), anyString(), any(), eq("Legenda do bolo"), eq(url))).thenReturn(saved);
        when(recipeService.findRecipeByUserAndId(100042L, 77L)).thenReturn(Optional.of(saved));

        var first = service.importRecipeFromVideoUrl(appUser, url);
        assertFalse(first.replayed());
        assertEquals(77L, first.recipe().getId());

        // Segunda chamada dentro do TTL de 120s devolve replay sem chamar Python nem Gemini de novo
        var second = service.importRecipeFromVideoUrl(appUser, url);
        assertTrue(second.replayed());
        verify(extractorClient, times(1)).extractVideoContext(url);
        verify(geminiService, times(1)).extractRecipeFromVideoContext(any());
    }

    @Test
    void enforcesPerUserRateLimitOf3RequestsPer15Min() {
        for (int i = 1; i <= 3; i++) {
            String url = "https://www.youtube.com/shorts/video00000" + i;
            when(urlValidator.validateSyntaxAndCanonicalize(url))
                .thenReturn(new VideoUrlValidator.ValidatedVideoUrl(url, "www.youtube.com", "youtube"));
            VideoMetadataDTO meta = new VideoMetadataDTO(
                "r" + i, url, url, "youtube", "Prato " + i, "@chef", "Texto", null, null,
                20.0, false, null, 0, 0, 0, List.of(), List.of()
            );
            when(extractorClient.extractVideoContext(url))
                .thenReturn(new ExtractedVideoMediaDTO(meta, null, null, List.of()));
            when(geminiService.extractRecipeFromVideoContext(any()))
                .thenReturn(new RecipeResponseDTO(true, null, "Prato " + i, "lanche", "@chef", 10, 1, "Texto", List.of(), List.of()));
            Recipe r = new Recipe();
            r.setId((long) i);
            when(recipeService.saveRecipeFromDTO(any(), anyString(), any(), anyString(), eq(url))).thenReturn(r);

            service.importRecipeFromVideoUrl(appUser, url);
        }

        String fourthUrl = "https://www.youtube.com/shorts/video000004";
        when(urlValidator.validateSyntaxAndCanonicalize(fourthUrl))
            .thenReturn(new VideoUrlValidator.ValidatedVideoUrl(fourthUrl, "www.youtube.com", "youtube"));

        VideoExtractionException ex = assertThrows(
            VideoExtractionException.class,
            () -> service.importRecipeFromVideoUrl(appUser, fourthUrl)
        );
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, ex.getStatus());
        assertEquals("RATE_LIMIT_EXCEEDED", ex.getErrorCode());
    }

    @Test
    void rollsBackRateLimitSlotWhenUpstreamExtractionFails() {
        String failingUrl = "https://www.youtube.com/shorts/fail0000001";
        when(urlValidator.validateSyntaxAndCanonicalize(failingUrl))
            .thenReturn(new VideoUrlValidator.ValidatedVideoUrl(failingUrl, "www.youtube.com", "youtube"));
        when(extractorClient.extractVideoContext(failingUrl))
            .thenThrow(new VideoExtractionException(HttpStatus.BAD_GATEWAY, "UPSTREAM_EXTRACTION_FAILED", "Falha temporária."));

        for (int i = 0; i < 4; i++) {
            VideoExtractionException ex = assertThrows(
                VideoExtractionException.class,
                () -> service.importRecipeFromVideoUrl(appUser, failingUrl)
            );
            assertEquals("UPSTREAM_EXTRACTION_FAILED", ex.getErrorCode());
        }
    }

    @Test
    void bypassesRateLimitWhenDisabledForDevOrQaTesting() {
        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-09T12:00:00Z"), ZoneOffset.UTC);
        VideoImportService unlimitedService = new VideoImportService(
            urlValidator, extractorClient, geminiService, recipeService, userService, false, 1, 1, fixedClock
        );

        for (int i = 1; i <= 3; i++) {
            String url = "https://www.youtube.com/shorts/devtest000" + i;
            when(urlValidator.validateSyntaxAndCanonicalize(url))
                .thenReturn(new VideoUrlValidator.ValidatedVideoUrl(url, "www.youtube.com", "youtube"));
            VideoMetadataDTO meta = new VideoMetadataDTO(
                "d" + i, url, url, "youtube", "Prato " + i, "@chef", "Texto", null, null,
                20.0, false, null, 0, 0, 0, List.of(), List.of()
            );
            when(extractorClient.extractVideoContext(url))
                .thenReturn(new ExtractedVideoMediaDTO(meta, null, null, List.of()));
            when(geminiService.extractRecipeFromVideoContext(any()))
                .thenReturn(new RecipeResponseDTO(true, null, "Prato " + i, "lanche", "@chef", 10, 1, "Texto", List.of(), List.of()));
            Recipe r = new Recipe();
            r.setId(200L + i);
            when(recipeService.saveRecipeFromDTO(any(), anyString(), any(), anyString(), eq(url))).thenReturn(r);

            var res = unlimitedService.importRecipeFromVideoUrl(appUser, url);
            assertFalse(res.replayed());
        }
    }

    @Test
    void throws422WhenGeminiRejectsNonRecipeVideo() {
        String url = "https://www.instagram.com/reel/C8abc_1/";
        when(urlValidator.validateSyntaxAndCanonicalize(url))
            .thenReturn(new VideoUrlValidator.ValidatedVideoUrl(url, "www.instagram.com", "instagram"));

        VideoMetadataDTO meta = new VideoMetadataDTO(
            "r1", url, url, "instagram", "Gatinho dormindo", "@cat", "Fofura", null, null,
            15.0, false, null, 0, 1, 2, List.of(2.0), List.of()
        );
        when(extractorClient.extractVideoContext(url))
            .thenReturn(new ExtractedVideoMediaDTO(meta, null, null, List.of(new byte[]{1, 2})));
        when(geminiService.extractRecipeFromVideoContext(any()))
            .thenReturn(new RecipeResponseDTO(false, "Vídeo não contém receita.", null, null, null, null, null, null, List.of(), List.of()));

        VideoExtractionException ex = assertThrows(
            VideoExtractionException.class,
            () -> service.importRecipeFromVideoUrl(appUser, url)
        );
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, ex.getStatus());
        assertEquals("VIDEO_NOT_RECIPE", ex.getErrorCode());
    }
}
