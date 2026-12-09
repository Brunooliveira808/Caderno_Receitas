package ChefBot_Telegram.controller;

import ChefBot_Telegram.exception.InvalidVideoUrlException;
import ChefBot_Telegram.exception.VideoExtractionException;
import ChefBot_Telegram.model.AppUser;
import ChefBot_Telegram.model.Recipe;
import ChefBot_Telegram.model.User;
import ChefBot_Telegram.service.GeminiService;
import ChefBot_Telegram.service.RecipeService;
import ChefBot_Telegram.service.UserService;
import ChefBot_Telegram.service.VideoImportService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class RecipeControllerVideoTest {

    private MockMvc mockMvc;
    private VideoImportService videoImportService;
    private RecipeService recipeService;
    private AppUser appUser;

    @BeforeEach
    void setUp() {
        recipeService = Mockito.mock(RecipeService.class);
        GeminiService geminiService = Mockito.mock(GeminiService.class);
        UserService userService = Mockito.mock(UserService.class);
        videoImportService = Mockito.mock(VideoImportService.class);

        RecipeController controller = new RecipeController(recipeService, geminiService, userService, videoImportService);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new GlobalExceptionHandler())
            .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
            .build();

        appUser = new AppUser("chef@test.com", "hash", "Chef Cat");
        appUser.setId(10L);
        appUser.setTelegramChatId(100010L);
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(appUser, null));
    }

    @Test
    void returns401WhenUnauthenticated() throws Exception {
        SecurityContextHolder.clearContext();
        mockMvc.perform(post("/api/recipes/from-video")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"https://www.youtube.com/shorts/dQw4w9WgXcQ\"}"))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void returns201CreatedWhenVideoImported() throws Exception {
        User u = new User();
        u.setName("Chef Cat");
        Recipe recipe = new Recipe();
        recipe.setId(55L);
        recipe.setTitle("Panqueca Fit");
        recipe.setCategory("café da manhã");
        recipe.setSourceVideoUrl("https://www.youtube.com/shorts/dQw4w9WgXcQ");
        recipe.setUser(u);

        when(recipeService.resolveAuthorUsername(recipe)).thenReturn("chefcat");
        when(videoImportService.importRecipeFromVideoUrl(any(), eq("https://www.youtube.com/shorts/dQw4w9WgXcQ")))
            .thenReturn(new VideoImportService.ImportResult(recipe, false));

        mockMvc.perform(post("/api/recipes/from-video")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"https://www.youtube.com/shorts/dQw4w9WgXcQ\"}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.id").value(55))
            .andExpect(jsonPath("$.title").value("Panqueca Fit"))
            .andExpect(jsonPath("$.category").value("café da manhã"))
            .andExpect(jsonPath("$.sourceVideoUrl").value("https://www.youtube.com/shorts/dQw4w9WgXcQ"));
    }

    @Test
    void mapsInvalidUrlAndRateLimitAndGatewayErrorsSanitized() throws Exception {
        when(videoImportService.importRecipeFromVideoUrl(any(), eq("bad")))
            .thenThrow(new InvalidVideoUrlException("VIDEO_URL_INVALID_SYNTAX", "URL inválida.", HttpStatus.BAD_REQUEST));

        mockMvc.perform(post("/api/recipes/from-video")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"bad\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error").value("URL inválida."))
            .andExpect(jsonPath("$.code").value("VIDEO_URL_INVALID_SYNTAX"));

        when(videoImportService.importRecipeFromVideoUrl(any(), eq("https://www.instagram.com/reel/blocked/")))
            .thenThrow(new VideoExtractionException(
                HttpStatus.SERVICE_UNAVAILABLE, "ANTI_BOT_BLOCKED", "Instagram bloqueou.", "COPY_CAPTION", 10L, null
            ));

        mockMvc.perform(post("/api/recipes/from-video")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"https://www.instagram.com/reel/blocked/\"}"))
            .andExpect(status().isServiceUnavailable())
            .andExpect(header().string("Retry-After", "10"))
            .andExpect(jsonPath("$.code").value("ANTI_BOT_BLOCKED"))
            .andExpect(jsonPath("$.suggestedFallback").value("COPY_CAPTION"));
    }
}
