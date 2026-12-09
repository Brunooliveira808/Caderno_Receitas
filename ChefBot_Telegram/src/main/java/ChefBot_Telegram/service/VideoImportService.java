package ChefBot_Telegram.service;

import ChefBot_Telegram.client.VideoExtractorClient;
import ChefBot_Telegram.dto.ExtractedVideoMediaDTO;
import ChefBot_Telegram.dto.RecipeResponseDTO;
import ChefBot_Telegram.exception.VideoExtractionException;
import ChefBot_Telegram.model.AppUser;
import ChefBot_Telegram.model.Recipe;
import ChefBot_Telegram.model.User;
import ChefBot_Telegram.security.VideoUrlValidator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

@Service
public class VideoImportService {

    private static final Logger log = LoggerFactory.getLogger(VideoImportService.class);

    static final int DEFAULT_MAX_REQUESTS_PER_15_MIN = 10;
    static final int DEFAULT_MAX_REQUESTS_PER_24_HOURS = 30;
    static final Duration IDEMPOTENCY_TTL = Duration.ofSeconds(120);
    static final Duration IN_FLIGHT_TTL = Duration.ofSeconds(100);
    static final int MAX_JVM_CONCURRENT_EXTRACTIONS = 2;

    public record ImportResult(Recipe recipe, boolean replayed) {}

    private record CachedRecipeEntry(Long recipeId, Instant expiresAt) {}

    private final VideoUrlValidator videoUrlValidator;
    private final VideoExtractorClient videoExtractorClient;
    private final GeminiService geminiService;
    private final RecipeService recipeService;
    private final UserService userService;
    private final int maxRequestsPer15Min;
    private final int maxRequestsPer24Hours;
    private final boolean rateLimitEnabled;
    private final Clock clock;

    private final Semaphore globalJvmSemaphore = new Semaphore(MAX_JVM_CONCURRENT_EXTRACTIONS);
    private final Set<Long> activeUsers = ConcurrentHashMap.newKeySet();
    private final Map<Long, Deque<Instant>> userWindowTimestamps = new ConcurrentHashMap<>();
    private final Map<String, Instant> inFlightKeys = new ConcurrentHashMap<>();
    private final Map<String, CachedRecipeEntry> completedCache = new ConcurrentHashMap<>();

    @Autowired
    public VideoImportService(
            VideoUrlValidator videoUrlValidator,
            VideoExtractorClient videoExtractorClient,
            GeminiService geminiService,
            RecipeService recipeService,
            UserService userService,
            @Value("${video.import.rate-limit.enabled:true}") boolean rateLimitEnabled,
            @Value("${video.import.rate-limit.per-15-min:" + DEFAULT_MAX_REQUESTS_PER_15_MIN + "}") int maxRequestsPer15Min,
            @Value("${video.import.rate-limit.per-24-hours:" + DEFAULT_MAX_REQUESTS_PER_24_HOURS + "}") int maxRequestsPer24Hours) {
        this(
            videoUrlValidator,
            videoExtractorClient,
            geminiService,
            recipeService,
            userService,
            rateLimitEnabled,
            maxRequestsPer15Min,
            maxRequestsPer24Hours,
            Clock.systemUTC()
        );
    }

    VideoImportService(
            VideoUrlValidator videoUrlValidator,
            VideoExtractorClient videoExtractorClient,
            GeminiService geminiService,
            RecipeService recipeService,
            UserService userService,
            int maxRequestsPer15Min,
            int maxRequestsPer24Hours,
            Clock clock) {
        this(
            videoUrlValidator,
            videoExtractorClient,
            geminiService,
            recipeService,
            userService,
            true,
            maxRequestsPer15Min,
            maxRequestsPer24Hours,
            clock
        );
    }

    VideoImportService(
            VideoUrlValidator videoUrlValidator,
            VideoExtractorClient videoExtractorClient,
            GeminiService geminiService,
            RecipeService recipeService,
            UserService userService,
            boolean rateLimitEnabled,
            int maxRequestsPer15Min,
            int maxRequestsPer24Hours,
            Clock clock) {
        this.videoUrlValidator = videoUrlValidator;
        this.videoExtractorClient = videoExtractorClient;
        this.geminiService = geminiService;
        this.recipeService = recipeService;
        this.userService = userService;
        this.rateLimitEnabled = rateLimitEnabled;
        this.maxRequestsPer15Min = Math.max(1, maxRequestsPer15Min);
        this.maxRequestsPer24Hours = Math.max(this.maxRequestsPer15Min, maxRequestsPer24Hours);
        this.clock = clock;
    }

    public ImportResult importRecipeFromVideoUrl(AppUser appUser, String rawUrl) {
        if (appUser == null || appUser.getId() == null) {
            throw new VideoExtractionException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Usuário não autenticado.");
        }

        // 1. Validação sintática e allowlist O(1) antes de qualquer lock ou DNS
        VideoUrlValidator.ValidatedVideoUrl validated = videoUrlValidator.validateSyntaxAndCanonicalize(rawUrl);
        User recipeUser = userService.getOrCreateRecipeUser(appUser);

        String key = idempotencyKey(appUser.getId(), validated.canonicalUrl());
        Instant now = clock.instant();

        // 2. Idempotência recente (120s) e bloqueio de clique duplo na mesma URL
        CachedRecipeEntry cached = completedCache.get(key);
        if (cached != null) {
            if (cached.expiresAt().isAfter(now)) {
                var existing = recipeService.findRecipeByUserAndId(recipeUser.getTelegramChatId(), cached.recipeId());
                if (existing.isPresent()) {
                    return new ImportResult(existing.get(), true);
                }
            }
            completedCache.remove(key, cached);
        }

        Instant existingInFlight = inFlightKeys.putIfAbsent(key, now.plus(IN_FLIGHT_TTL));
        if (existingInFlight != null) {
            if (existingInFlight.isAfter(now)) {
                throw new VideoExtractionException(
                    HttpStatus.CONFLICT,
                    "EXTRACTION_IN_PROGRESS",
                    "Este vídeo já está sendo processado. Aguarde alguns segundos.",
                    null,
                    10L,
                    null
                );
            }
            inFlightKeys.put(key, now.plus(IN_FLIGHT_TTL));
        }

        boolean acquiredUserSlot = false;
        boolean acquiredJvmPermit = false;
        boolean rateLimitCharged = false;
        boolean succeeded = false;
        try {
            // 3. Concorrência máxima por usuário (1 por vez) + cota deslizante (apenas quando habilitado)
            if (rateLimitEnabled) {
                if (!activeUsers.add(appUser.getId())) {
                    throw new VideoExtractionException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "CONCURRENT_EXTRACTION_LIMIT",
                        "Você já possui uma extração de vídeo em andamento. Aguarde finalizar.",
                        null,
                        15L,
                        null
                    );
                }
                acquiredUserSlot = true;

                enforceRateLimit(appUser.getId(), now);
                rateLimitCharged = true;
            }

            if (!globalJvmSemaphore.tryAcquire()) {
                throw new VideoExtractionException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "SERVICE_BUSY",
                    "Muitas extrações de vídeo simultâneas no servidor. Tente novamente em instantes.",
                    null,
                    10L,
                    null
                );
            }
            acquiredJvmPermit = true;

            // 4. DNS Check (Fail-Closed SSRF) após passar rate limit
            videoUrlValidator.verifyPublicDns(validated);

            // 5. Extração via microsserviço + Gemini multimodal
            ExtractedVideoMediaDTO extracted = videoExtractorClient.extractVideoContext(validated.canonicalUrl());
            RecipeResponseDTO aiDto;
            try {
                aiDto = geminiService.extractRecipeFromVideoContext(extracted);
            } catch (Exception e) {
                log.warn("Falha no processamento Gemini para vídeo (userId={}): {}", appUser.getId(), e.getClass().getSimpleName());
                throw new VideoExtractionException(
                    HttpStatus.BAD_GATEWAY,
                    "AI_PROCESSING_FAILED",
                    "Não foi possível estruturar a receita deste vídeo com a IA no momento.",
                    "COPY_CAPTION",
                    null,
                    e
                );
            }

            if (aiDto == null || Boolean.FALSE.equals(aiDto.isRecipe())) {
                String refusal = (aiDto != null && aiDto.refusalReason() != null && !aiDto.refusalReason().isBlank())
                    ? aiDto.refusalReason()
                    : "Não foi identificada uma receita culinária neste vídeo.";
                throw new VideoExtractionException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "VIDEO_NOT_RECIPE",
                    refusal,
                    null,
                    null,
                    null
                );
            }

            RecipeResponseDTO enriched = enrichAuthorIfMissing(aiDto, extracted.metadata().uploader());
            String fallbackTranscript = resolveFallbackTranscript(extracted, validated.canonicalUrl());

            Recipe saved = recipeService.saveRecipeFromDTO(
                recipeUser.getTelegramChatId(),
                appUser.getName(),
                enriched,
                fallbackTranscript,
                validated.canonicalUrl()
            );

            completedCache.put(key, new CachedRecipeEntry(saved.getId(), clock.instant().plus(IDEMPOTENCY_TTL)));
            succeeded = true;
            return new ImportResult(saved, false);
        } finally {
            if (!succeeded && rateLimitCharged) {
                rollbackRateLimitToken(appUser.getId(), now);
            }
            inFlightKeys.remove(key);
            if (acquiredUserSlot) {
                activeUsers.remove(appUser.getId());
            }
            if (acquiredJvmPermit) {
                globalJvmSemaphore.release();
            }
        }
    }

    private void rollbackRateLimitToken(Long userId, Instant token) {
        Deque<Instant> timestamps = userWindowTimestamps.get(userId);
        if (timestamps == null) return;
        synchronized (timestamps) {
            timestamps.removeLastOccurrence(token);
        }
    }

    private void enforceRateLimit(Long userId, Instant now) {
        Deque<Instant> timestamps = userWindowTimestamps.computeIfAbsent(userId, id -> new ArrayDeque<>());
        synchronized (timestamps) {
            Instant cutoff24h = now.minus(Duration.ofHours(24));
            while (!timestamps.isEmpty() && timestamps.peekFirst().isBefore(cutoff24h)) {
                timestamps.removeFirst();
            }
            if (timestamps.size() >= maxRequestsPer24Hours) {
                long retryAfter = Math.max(60L, Duration.between(now, timestamps.peekFirst().plus(Duration.ofHours(24))).getSeconds());
                throw new VideoExtractionException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "RATE_LIMIT_EXCEEDED",
                    "Você atingiu o limite diário de extrações por vídeo. Tente novamente mais tarde.",
                    "COPY_CAPTION",
                    retryAfter,
                    null
                );
            }

            Instant cutoff15m = now.minus(Duration.ofMinutes(15));
            long recentCount = 0;
            Instant oldestRecent = null;
            for (Instant ts : timestamps) {
                if (!ts.isBefore(cutoff15m)) {
                    if (oldestRecent == null) oldestRecent = ts;
                    recentCount++;
                }
            }
            if (recentCount >= maxRequestsPer15Min && oldestRecent != null) {
                long retryAfter = Math.max(15L, Duration.between(now, oldestRecent.plus(Duration.ofMinutes(15))).getSeconds());
                throw new VideoExtractionException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "RATE_LIMIT_EXCEEDED",
                    "Muitas importações de vídeo em sequência. Aguarde alguns minutos e tente novamente.",
                    "COPY_CAPTION",
                    retryAfter,
                    null
                );
            }

            timestamps.addLast(now);
        }
    }

    private static RecipeResponseDTO enrichAuthorIfMissing(RecipeResponseDTO dto, String uploader) {
        if ((dto.sourceAuthor() != null && !dto.sourceAuthor().isBlank()) || uploader == null || uploader.isBlank()) {
            return dto;
        }
        return new RecipeResponseDTO(
            dto.isRecipe(),
            dto.refusalReason(),
            dto.title(),
            dto.category(),
            uploader.trim(),
            dto.prepTimeMinutes(),
            dto.portions(),
            dto.transcription(),
            dto.ingredients(),
            dto.instructions()
        );
    }

    private static String resolveFallbackTranscript(ExtractedVideoMediaDTO extracted, String canonicalUrl) {
        var meta = extracted.metadata();
        if (meta.subtitlesText() != null && !meta.subtitlesText().isBlank()) {
            return meta.subtitlesText();
        }
        if (meta.caption() != null && !meta.caption().isBlank()) {
            return meta.caption();
        }
        return "Importado de vídeo: " + canonicalUrl;
    }

    private static String idempotencyKey(Long userId, String canonicalUrl) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(canonicalUrl.getBytes(StandardCharsets.UTF_8));
            return userId + ":" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            return userId + ":" + canonicalUrl;
        }
    }
}
