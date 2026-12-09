package ChefBot_Telegram.service;

import ChefBot_Telegram.dto.ExtractedVideoMediaDTO;
import ChefBot_Telegram.dto.IngredientDTO;
import ChefBot_Telegram.dto.InstructionDTO;
import ChefBot_Telegram.dto.RecipeResponseDTO;
import ChefBot_Telegram.dto.VideoMetadataDTO;
import ChefBot_Telegram.model.Ingredient;
import ChefBot_Telegram.model.Instruction;
import ChefBot_Telegram.model.Recipe;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class GeminiService {

    private static final Logger log = LoggerFactory.getLogger(GeminiService.class);

    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    @Value("${gemini.api.key}")
    private String apiKey;

    @Value("${gemini.model.primary:gemini-3.1-flash-lite}")
    private String primaryModel;

    static final int INLINE_AUDIO_MAX_BYTES = 8 * 1024 * 1024;
    static final int MAX_VIDEO_FRAMES = 6;
    private static final int MAX_OUTPUT_TOKENS = 8192;

    private int inlineAudioMaxBytes = INLINE_AUDIO_MAX_BYTES;

    // Modelos ativos suportados pela API Generative Language do Google
    private static final List<String> FALLBACK_MODELS = List.of(
        "gemini-3.1-flash-lite",
        "gemini-3.5-flash",
        "gemini-flash-lite-latest"
    );

    private static final String SYSTEM_PROMPT = """
        Você é um assistente culinário especialista em extrair e estruturar receitas a partir de textos e conversas humanas informais faladas ou digitadas em português.
        
        REQUISITOS OBRIGATÓRIOS:
        
        1. VALIDAÇÃO DE RECEITA (MUITO IMPORTANTE):
        - Avalie se o conteúdo fornecido pelo usuário REALMENTE se refere a uma receita culinária, modo de preparo de prato/bebida ou lista de ingredientes.
        - Se a mensagem for apenas conversa cotidiana, saudação (ex: "Oi", "Tudo bem?", "Boa tarde"), piada, pergunta aleatória ou texto sem contexto culinário:
          Retorne "isRecipe": false, "refusalReason": "Mensagem não contém uma receita culinária.", "title": null, "ingredients": [], "instructions": [].
        - Se contiver uma receita (mesmo curta, simples ou falada informalmente), retorne "isRecipe": true.

        2. TRANSCRIÇÃO DA FALA / TEXTO ORIGINAL ("transcription"):
        - Se for áudio curto (até ~2 minutos), registre no campo "transcription" a transcrição fiel do que o usuário disse, corrigindo apenas pontuação básica.
        - Se for áudio longo (vários minutos), registre no campo "transcription" um resumo fiel e conciso focado nas informações culinárias (ingredientes, medidas, dicas e etapas de preparo), evitando repetir pausas, hesitações ou conversas paralelas para manter a resposta objetiva e completa.
        - Se for texto, reproduza o texto original do usuário.

        3. CATEGORIZAÇÃO OFICIAL:
        - O campo "category" DEVE ser obrigatoriamente UMA destas 9 opções em minúsculo:
          - "café da manhã" (pães, ovos, panquecas, vitaminas matinais, café)
          - "almoço" (refeições principais, arroz, feijão, carnes, massas salgadas)
          - "lanche" (salgados, sanduíches, tortas salgadas, snacks)
          - "jantar" (sopas, caldos, refeições leves ou noturnas)
          - "ceia" (chás noturnos, alimentos leves antes de dormir)
          - "sobremesa" (bolos, doces, tortas doces, pudins, sobremesas geladas)
          - "bebida" (sucos, drinks, coquetéis, vitaminas, batidas, smoothies, chás, cafés gelados)
          - "petisco" (aperitivos, tira-gostos, porções de boteco, finger foods, canapés, tábuas)
          - "molho" (molhos para massas ou carnes, vinagrete, pesto, maioneses temperadas, patês, chutneys)
        - Se o usuário não explicitar, deduza com base no tipo de comida ou bebida. Nunca use categorias fora desta lista de 9 opções.

        4. PRESERVAÇÃO EXATA DO TÍTULO (CRÍTICO):
        - Se o usuário forneceu um nome ou título (ex: "Bolo de Cenoura da Mamãe", "Arroz de forno", "Miojo com requeijão"), use EXATAMENTE o nome dito pelo usuário. NÃO altere, não invente subtítulos, não "embeleze" e não troque por nomes genéricos.
        - Somente se o usuário NÃO tiver mencionado nenhum nome ou prato em nenhum momento, deduza um título simples baseado no prato principal.

        5. INGREDIENTES E QUANTIDADES INFORMALIDADE BRASILEIRA:
        - Identifique todos os ingredientes mencionados.
        - Lide com autocorreções na fala humana (ex: "coloque 2... quer dizer, 3 xícaras" -> registre quantity="3").
        - Trate medidas informais típicas brasileiras:
          - "um fio de azeite" -> quantity="1", unit="fio", name="Azeite"
          - "uma pitada de sal" -> quantity="1", unit="pitada", name="Sal"
          - "meio copo americano de leite" -> quantity="1/2", unit="copo americano", name="Leite"
          - Se não houver quantidade especificada -> quantity="a gosto" ou "1" e unit=null.
        
        6. PASSOS:
        - Divida o modo de preparo em passos claros e ordenados em "instructions" (stepNumber iniciando em 1).

        FORMATO OBRIGATÓRIO DO JSON:
        {
          "isRecipe": true,
          "refusalReason": null,
          "title": "Título Exato Informado pelo Usuário",
          "category": "café da manhã / almoço / lanche / jantar / ceia / sobremesa / bebida / petisco / molho",
          "sourceAuthor": "Quem ensinou ou null",
          "prepTimeMinutes": null,
          "portions": null,
          "transcription": "Texto ou transcrição do que foi falado",
          "ingredients": [
            {
              "name": "Nome do ingrediente",
              "quantity": "2",
              "unit": "xícaras",
              "notes": null
            }
          ],
          "instructions": [
            {
              "stepNumber": 1,
              "description": "Texto do passo"
            }
          ]
        }
        
        Responda APENAS com o objeto JSON válido, sem qualquer texto adicional antes ou depois.
        """;

    private static final String UPDATE_SYSTEM_PROMPT = """
        Você é um assistente culinário especialista em editar receitas já cadastradas.
        
        Você receberá:
        1. Os dados ATUAIS da receita em formato JSON.
        2. O PEDIDO DE ALTERAÇÃO do usuário.
        
        REGRAS INEGOCIÁVEIS:
        1. IMUTABILIDADE: Você NÃO DEVE alterar, resumir, traduzir ou reescrever NENHUM ingrediente ou instrução que o usuário não tenha pedido explicitamente para mudar.
        2. PRESERVAÇÃO DE LISTAS: Se o usuário pedir para adicionar um ingrediente, adicione-o ao final da lista de ingredientes existente, mantendo todos os anteriores intactos.
        3. SUBSTITUIÇÃO: Se o usuário pedir para trocar um ingrediente (ex: "troque açúcar por adoçante"), substitua apenas o ingrediente especificado mantendo a posição e preserve todos os outros.
        4. INTEGRIDADE DOS PASSOS: Mantenha a redação original do modo de preparo, a menos que o usuário peça uma alteração explícita nos passos.
        5. RESPOSTA: Responda APENAS com o objeto JSON final completo atualizado.
        
        FORMATO OBRIGATÓRIO DO JSON:
        {
          "isRecipe": true,
          "refusalReason": null,
          "title": "Título",
          "category": "Categoria ou null",
          "sourceAuthor": "Autor ou null",
          "prepTimeMinutes": 30,
          "portions": 4,
          "ingredients": [
            {
              "name": "Nome",
              "quantity": "2",
              "unit": "xícaras",
              "notes": null
            }
          ],
          "instructions": [
            {
              "stepNumber": 1,
              "description": "Texto do passo"
            }
          ]
        }
        """;

    public GeminiService(RestClient restClient, ObjectMapper objectMapper) {
        this.restClient = restClient;
        this.objectMapper = objectMapper;
    }

    /**
     * Limpa e normaliza o MIME type de áudio para formatos aceitos pela API do Gemini.
     */
    static String sanitizeAudioMimeType(String mimeType) {
        if (mimeType == null || mimeType.isBlank()) {
            return "audio/ogg";
        }
        String clean = mimeType.split(";")[0].trim().toLowerCase();
        return switch (clean) {
            case "audio/mp4", "audio/x-m4a", "audio/m4a", "video/mp4" -> "audio/mp4";
            case "audio/mpeg", "audio/mp3" -> "audio/mp3";
            case "audio/wav", "audio/x-wav", "audio/wave" -> "audio/wav";
            case "audio/aac" -> "audio/aac";
            case "audio/webm", "video/webm" -> "audio/webm";
            case "audio/ogg", "application/ogg", "audio/opus" -> "audio/ogg";
            default -> clean.startsWith("audio/") ? clean : "audio/webm";
        };
    }

    Map<String, Object> buildTextPayload(String userText) {
        return Map.of(
            "system_instruction", Map.of(
                "parts", List.of(Map.of("text", SYSTEM_PROMPT))
            ),
            "contents", List.of(
                Map.of("parts", List.of(
                    Map.of("text", "Entrada do usuário:\n\"" + userText + "\"")
                ))
            ),
            "generationConfig", Map.of(
                "responseMimeType", "application/json",
                "temperature", 0.1,
                "maxOutputTokens", MAX_OUTPUT_TOKENS
            )
        );
    }

    Map<String, Object> buildAudioPayload(byte[] audioBytes, String mimeType) {
        String base64Audio = Base64.getEncoder().encodeToString(audioBytes);
        String cleanMime = sanitizeAudioMimeType(mimeType);

        return Map.of(
            "system_instruction", Map.of(
                "parts", List.of(Map.of("text", SYSTEM_PROMPT))
            ),
            "contents", List.of(
                Map.of("parts", List.of(
                    Map.of("inlineData", Map.of(
                        "mimeType", cleanMime,
                        "data", base64Audio
                    )),
                    Map.of("text", "Ouça o áudio com atenção, preencha o campo 'transcription' conforme as regras e extraia a receita estruturada no formato JSON especificado.")
                ))
            ),
            "generationConfig", Map.of(
                "responseMimeType", "application/json",
                "temperature", 0.1,
                "maxOutputTokens", MAX_OUTPUT_TOKENS
            )
        );
    }

    Map<String, Object> buildAudioFilePayload(String fileUri, String mimeType) {
        String cleanMime = sanitizeAudioMimeType(mimeType);

        return Map.of(
            "system_instruction", Map.of(
                "parts", List.of(Map.of("text", SYSTEM_PROMPT))
            ),
            "contents", List.of(
                Map.of("parts", List.of(
                    Map.of("fileData", Map.of(
                        "mimeType", cleanMime,
                        "fileUri", fileUri
                    )),
                    Map.of("text", "Ouça o áudio completo com atenção, preencha o campo 'transcription' conforme as regras e extraia a receita estruturada no formato JSON especificado.")
                ))
            ),
            "generationConfig", Map.of(
                "responseMimeType", "application/json",
                "temperature", 0.1,
                "maxOutputTokens", MAX_OUTPUT_TOKENS
            )
        );
    }

    void setInlineAudioMaxBytes(int inlineAudioMaxBytes) {
        this.inlineAudioMaxBytes = inlineAudioMaxBytes;
    }

    record UploadedGeminiFile(String name, String uri, String state) {}

    /**
     * Extrai os dados da receita a partir de um texto digitado no Telegram.
     */
    public RecipeResponseDTO extractRecipeFromText(String userText) {
        log.info("Processando texto recebido: {}", userText);
        return callGeminiWithFallback(buildTextPayload(userText));
    }

    /**
     * Extrai os dados da receita a partir de um arquivo de áudio recebido pela Web ou Telegram.
     * Áudios menores que o limiar configurado usam inlineData (1 requisição);
     * áudios maiores usam automaticamente a Gemini Files API com limpeza ao final.
     */
    public RecipeResponseDTO extractRecipeFromAudio(byte[] audioBytes, String mimeType) {
        String cleanMime = sanitizeAudioMimeType(mimeType);
        log.info("Processando áudio recebido ({} bytes, MIME original: {}, sanitizado: {})",
            audioBytes != null ? audioBytes.length : 0, mimeType, cleanMime);

        if (audioBytes == null || audioBytes.length <= inlineAudioMaxBytes) {
            return callGeminiWithFallback(buildAudioPayload(audioBytes, cleanMime));
        }

        UploadedGeminiFile uploaded = uploadAudioToFilesApi(audioBytes, cleanMime);
        try {
            waitUntilGeminiFileActive(uploaded);
            return callGeminiWithFallback(buildAudioFilePayload(uploaded.uri(), cleanMime));
        } finally {
            deleteGeminiFileQuietly(uploaded.name());
        }
    }

    /**
     * Extrai receita cruzando contexto textual do vídeo (título, legenda, legendas automáticas),
     * faixa de áudio comprimida e keyframes visuais (textos exibidos na tela).
     */
    public RecipeResponseDTO extractRecipeFromVideoContext(ExtractedVideoMediaDTO media) {
        if (media == null || media.metadata() == null) {
            throw new IllegalArgumentException("Contexto do vídeo ausente para processamento.");
        }

        byte[] audioBytes = media.audioBytes();
        String cleanAudioMime = (audioBytes != null && audioBytes.length > 0)
            ? sanitizeAudioMimeType(media.audioMimeType())
            : null;

        if (audioBytes != null && audioBytes.length > inlineAudioMaxBytes) {
            UploadedGeminiFile uploaded = uploadAudioToFilesApi(audioBytes, cleanAudioMime);
            try {
                waitUntilGeminiFileActive(uploaded);
                return callGeminiWithFallback(buildVideoContextPayload(media, uploaded.uri(), cleanAudioMime));
            } finally {
                deleteGeminiFileQuietly(uploaded.name());
            }
        }

        return callGeminiWithFallback(buildVideoContextPayload(media, null, cleanAudioMime));
    }

    Map<String, Object> buildVideoContextPayload(
            ExtractedVideoMediaDTO media,
            String uploadedAudioFileUri,
            String cleanAudioMime) {
        VideoMetadataDTO meta = media.metadata();
        List<Map<String, Object>> parts = new ArrayList<>();

        StringBuilder ctx = new StringBuilder();
        ctx.append("Contexto extraído de vídeo curto de receita:\n");
        if (meta.platform() != null && !meta.platform().isBlank()) {
            ctx.append("- Plataforma: ").append(meta.platform()).append("\n");
        }
        if (meta.uploader() != null && !meta.uploader().isBlank()) {
            ctx.append("- Autor do vídeo: ").append(meta.uploader()).append("\n");
        }
        if (meta.title() != null && !meta.title().isBlank()) {
            ctx.append("- Título do vídeo: ").append(meta.title()).append("\n");
        }
        if (meta.caption() != null && !meta.caption().isBlank()) {
            ctx.append("- Legenda/Descrição (ignore hashtags promocionais e links):\n").append(meta.caption()).append("\n");
        }
        if (meta.subtitlesText() != null && !meta.subtitlesText().isBlank()) {
            ctx.append("- Legendas/Fala transcrita:\n").append(meta.subtitlesText()).append("\n");
        }
        parts.add(Map.of("text", ctx.toString()));

        if (uploadedAudioFileUri != null && !uploadedAudioFileUri.isBlank() && cleanAudioMime != null) {
            parts.add(Map.of("fileData", Map.of(
                "mimeType", cleanAudioMime,
                "fileUri", uploadedAudioFileUri
            )));
        } else if (media.audioBytes() != null && media.audioBytes().length > 0 && cleanAudioMime != null) {
            parts.add(Map.of("inlineData", Map.of(
                "mimeType", cleanAudioMime,
                "data", Base64.getEncoder().encodeToString(media.audioBytes())
            )));
        }

        if (media.frames() != null) {
            int limit = Math.min(media.frames().size(), MAX_VIDEO_FRAMES);
            for (int i = 0; i < limit; i++) {
                byte[] frameBytes = media.frames().get(i);
                if (frameBytes != null && frameBytes.length > 0) {
                    parts.add(Map.of("inlineData", Map.of(
                        "mimeType", "image/jpeg",
                        "data", Base64.getEncoder().encodeToString(frameBytes)
                    )));
                }
            }
        }

        parts.add(Map.of(
            "text",
            "Cruze todas as fontes acima (áudio falado, texto visível nas imagens do vídeo, legendas e descrição do post). " +
            "Preencha 'sourceAuthor' com o autor do vídeo se nenhum outro autor for citado na receita. " +
            "Preencha 'transcription' com um resumo fiel dos passos/ingredientes citados ou exibidos. " +
            "Se o conteúdo não for uma receita culinária, retorne isRecipe=false."
        ));

        return Map.of(
            "system_instruction", Map.of(
                "parts", List.of(Map.of("text", SYSTEM_PROMPT))
            ),
            "contents", List.of(
                Map.of("parts", parts)
            ),
            "generationConfig", Map.of(
                "responseMimeType", "application/json",
                "temperature", 0.1,
                "maxOutputTokens", MAX_OUTPUT_TOKENS
            )
        );
    }

    UploadedGeminiFile uploadAudioToFilesApi(byte[] audioBytes, String cleanMime) {
        String uploadUrl = "https://generativelanguage.googleapis.com/upload/v1beta/files?uploadType=media&key=" + apiKey;
        try {
            log.info("Enviando áudio grande ({} bytes) via Gemini Files API...", audioBytes.length);
            String responseBody = restClient.post()
                .uri(uploadUrl)
                .contentType(MediaType.parseMediaType(cleanMime))
                .body(audioBytes)
                .retrieve()
                .body(String.class);

            JsonNode root = objectMapper.readTree(responseBody);
            JsonNode fileNode = root.has("file") ? root.path("file") : root;
            String name = fileNode.path("name").asText(null);
            String uri = fileNode.path("uri").asText(null);
            String state = fileNode.path("state").asText("ACTIVE");

            if (uri == null || uri.isBlank()) {
                throw new RuntimeException("A Gemini Files API não retornou file.uri válido.");
            }
            log.info("Áudio enviado com sucesso à Gemini Files API (name={}, state={})", name, state);
            return new UploadedGeminiFile(name, uri, state);
        } catch (Exception e) {
            log.error("Falha ao enviar áudio para a Gemini Files API: {}", e.getMessage(), e);
            throw new RuntimeException("Não foi possível enviar o áudio grande para processamento na IA.", e);
        }
    }

    private void waitUntilGeminiFileActive(UploadedGeminiFile uploaded) {
        if (uploaded == null || uploaded.name() == null || uploaded.name().isBlank()) {
            return;
        }
        String currentState = uploaded.state();
        int maxAttempts = 15;
        int attempt = 0;

        while ("PROCESSING".equalsIgnoreCase(currentState) && attempt < maxAttempts) {
            attempt++;
            try {
                Thread.sleep(2000);
                String statusUrl = "https://generativelanguage.googleapis.com/v1beta/" + uploaded.name() + "?key=" + apiKey;
                String statusBody = restClient.get()
                    .uri(statusUrl)
                    .retrieve()
                    .body(String.class);
                JsonNode root = objectMapper.readTree(statusBody);
                JsonNode fileNode = root.has("file") ? root.path("file") : root;
                currentState = fileNode.path("state").asText("ACTIVE");
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception e) {
                log.warn("Erro ao consultar estado do arquivo na Gemini Files API: {}", e.getMessage());
                return;
            }
        }

        if ("FAILED".equalsIgnoreCase(currentState)) {
            throw new RuntimeException("O processamento do áudio falhou na Gemini Files API.");
        }
    }

    void deleteGeminiFileQuietly(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            return;
        }
        try {
            String deleteUrl = "https://generativelanguage.googleapis.com/v1beta/" + fileName + "?key=" + apiKey;
            restClient.delete()
                .uri(deleteUrl)
                .retrieve()
                .toBodilessEntity();
            log.info("Arquivo temporário removido da Gemini Files API: {}", fileName);
        } catch (Exception e) {
            log.warn("Não foi possível remover arquivo temporário {} da Gemini Files API: {}", fileName, e.getMessage());
        }
    }

    /**
     * Tenta aplicar alterações simples e determinísticas de campos sem precisar chamar a API do Gemini.
     */
    Optional<RecipeResponseDTO> tryDirectFieldEdit(Recipe existingRecipe, String updateInstructions) {
        if (updateInstructions == null || updateInstructions.isBlank()) {
            return Optional.empty();
        }

        String trimmed = updateInstructions.trim();
        List<IngredientDTO> ingredientsDTO = existingRecipe.getIngredients().stream()
            .map(i -> new IngredientDTO(i.getName(), i.getQuantity(), i.getUnit(), i.getNotes()))
            .toList();

        List<InstructionDTO> instructionsDTO = existingRecipe.getInstructions().stream()
            .map(inst -> new InstructionDTO(inst.getStepNumber(), inst.getInstructionText()))
            .toList();

        // 1. Alterar Autor
        java.util.regex.Matcher authorMatcher = java.util.regex.Pattern
            .compile("(?i)^(?:mudar?\\s+(?:o\\s+)?)?autor\\s*(?:para|pra|=|:|[eé])\\s*(.+)$")
            .matcher(trimmed);
        if (authorMatcher.matches()) {
            String newAuthor = authorMatcher.group(1).trim();
            return Optional.of(new RecipeResponseDTO(
                true, null, existingRecipe.getTitle(), existingRecipe.getCategory(),
                newAuthor, existingRecipe.getPrepTimeMinutes(), existingRecipe.getPortions(),
                ingredientsDTO, instructionsDTO
            ));
        }

        // 2. Alterar Título
        java.util.regex.Matcher titleMatcher = java.util.regex.Pattern
            .compile("(?i)^(?:mudar?\\s+(?:o\\s+)?)?t[íi]tulo\\s*(?:para|pra|=|:|[eé])\\s*(.+)$")
            .matcher(trimmed);
        if (titleMatcher.matches()) {
            String newTitle = titleMatcher.group(1).trim();
            return Optional.of(new RecipeResponseDTO(
                true, null, newTitle, existingRecipe.getCategory(),
                existingRecipe.getSourceAuthor(), existingRecipe.getPrepTimeMinutes(), existingRecipe.getPortions(),
                ingredientsDTO, instructionsDTO
            ));
        }

        // 3. Alterar Tempo de Preparo
        java.util.regex.Matcher timeMatcher = java.util.regex.Pattern
            .compile("(?i)^(?:mudar?\\s+(?:o\\s+)?)?tempo(?:\\s+de\\s+preparo)?\\s*(?:para|pra|=|:|[eé]|de)?\\s*(\\d+)(?:\\s*(?:min|minutos))?$")
            .matcher(trimmed);
        if (timeMatcher.matches()) {
            int newTime = Integer.parseInt(timeMatcher.group(1));
            return Optional.of(new RecipeResponseDTO(
                true, null, existingRecipe.getTitle(), existingRecipe.getCategory(),
                existingRecipe.getSourceAuthor(), newTime, existingRecipe.getPortions(),
                ingredientsDTO, instructionsDTO
            ));
        }

        // 4. Alterar Rendimento / Porções
        java.util.regex.Matcher portionsMatcher = java.util.regex.Pattern
            .compile("(?i)^(?:mudar?\\s+(?:o\\s+)?)?(?:rendimento|por[çc][õo]es)\\s*(?:para|pra|=|:|[eé]|de)?\\s*(\\d+)(?:\\s*por[çc][õo]es)?$")
            .matcher(trimmed);
        if (portionsMatcher.matches()) {
            int newPortions = Integer.parseInt(portionsMatcher.group(1));
            return Optional.of(new RecipeResponseDTO(
                true, null, existingRecipe.getTitle(), existingRecipe.getCategory(),
                existingRecipe.getSourceAuthor(), existingRecipe.getPrepTimeMinutes(), newPortions,
                ingredientsDTO, instructionsDTO
            ));
        }

        // 5. Alterar Categoria
        java.util.regex.Matcher categoryMatcher = java.util.regex.Pattern
            .compile("(?i)^(?:mudar?\\s+(?:a\\s+)?)?categoria\\s*(?:para|pra|=|:|[eé])\\s*(.+)$")
            .matcher(trimmed);
        if (categoryMatcher.matches()) {
            String newCategory = categoryMatcher.group(1).trim().toLowerCase();
            return Optional.of(new RecipeResponseDTO(
                true, null, existingRecipe.getTitle(), newCategory,
                existingRecipe.getSourceAuthor(), existingRecipe.getPrepTimeMinutes(), existingRecipe.getPortions(),
                ingredientsDTO, instructionsDTO
            ));
        }

        return Optional.empty();
    }

    /**
     * Atualiza uma receita existente com base nas instruções fornecidas pelo usuário.
     */
    public RecipeResponseDTO updateRecipe(Recipe existingRecipe, String updateInstructions) {
        // Tentar Fast-Path para edições pontuais simples sem gastar IA
        Optional<RecipeResponseDTO> directEdit = tryDirectFieldEdit(existingRecipe, updateInstructions);
        if (directEdit.isPresent()) {
            log.info("Edição pontual da receita aplicada diretamente (Fast-Path sem chamada externa de IA).");
            return directEdit.get();
        }

        try {
            List<IngredientDTO> ingredientsDTO = existingRecipe.getIngredients().stream()
                .map(i -> new IngredientDTO(i.getName(), i.getQuantity(), i.getUnit(), i.getNotes()))
                .toList();

            List<InstructionDTO> instructionsDTO = existingRecipe.getInstructions().stream()
                .map(inst -> new InstructionDTO(inst.getStepNumber(), inst.getInstructionText()))
                .toList();

            RecipeResponseDTO currentDto = new RecipeResponseDTO(
                true,
                null,
                existingRecipe.getTitle(),
                existingRecipe.getCategory(),
                existingRecipe.getSourceAuthor(),
                existingRecipe.getPrepTimeMinutes(),
                existingRecipe.getPortions(),
                ingredientsDTO,
                instructionsDTO
            );

            String currentJson = objectMapper.writeValueAsString(currentDto);

            Map<String, Object> payload = Map.of(
                "system_instruction", Map.of(
                    "parts", List.of(Map.of("text", UPDATE_SYSTEM_PROMPT))
                ),
                "contents", List.of(
                    Map.of("parts", List.of(
                        Map.of("text", "RECEITA ATUAL (JSON):\n" + currentJson + 
                                       "\n\nPEDIDO DE ALTERAÇÃO DO USUÁRIO:\n\"" + updateInstructions + "\"")
                    ))
                ),
                "generationConfig", Map.of(
                    "responseMimeType", "application/json",
                    "temperature", 0.1
                )
            );

            return callGeminiWithFallback(payload);
        } catch (Exception e) {
            log.error("Erro ao preparar atualização da receita no Gemini: {}", e.getMessage(), e);
            throw new RuntimeException("Não foi possível atualizar a receita.", e);
        }
    }

    private RecipeResponseDTO callGeminiWithFallback(Map<String, Object> payload) {
        Exception lastException = null;

        List<String> modelsToTry = new java.util.ArrayList<>();
        if (primaryModel != null && !primaryModel.isBlank()) {
            modelsToTry.add(primaryModel.trim());
        }
        for (String m : FALLBACK_MODELS) {
            if (!modelsToTry.contains(m)) {
                modelsToTry.add(m);
            }
        }

        for (String model : modelsToTry) {
            String url = "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent?key=" + apiKey;
            try {
                log.info("Tentando chamar modelo Gemini: {}", model);
                return executeApiCall(url, payload);
            } catch (Exception e) {
                log.warn("Modelo {} falhou ({}). Tentando próximo modelo...", model, e.getMessage());
                lastException = e;
                try {
                    Thread.sleep(500);
                } catch (InterruptedException ignored) {}
            }
        }

        log.error("Todos os modelos Gemini falharam.", lastException);
        throw new RuntimeException("Não foi possível processar com a IA no momento. Tente novamente.", lastException);
    }

    RecipeResponseDTO parseGeminiResponse(String responseBody) throws Exception {
        JsonNode root = objectMapper.readTree(responseBody);
        JsonNode candidates = root.path("candidates");
        if (candidates.isEmpty()) {
            throw new RuntimeException("O Gemini não retornou nenhuma resposta válida.");
        }

        JsonNode parts = candidates.get(0).path("content").path("parts");
        String jsonContent = null;
        for (JsonNode part : parts) {
            if (part.has("text") && !part.path("text").asText().isBlank()) {
                jsonContent = part.path("text").asText().trim();
                break;
            }
        }

        if (jsonContent == null) {
            throw new RuntimeException("Nenhum texto JSON foi encontrado na resposta do Gemini.");
        }

        String cleanedJson = cleanJsonContent(jsonContent);
        log.info("JSON estruturado pela IA com sucesso: {}", cleanedJson);

        return objectMapper.readValue(cleanedJson, RecipeResponseDTO.class);
    }

    static String cleanJsonContent(String jsonContent) {
        if (jsonContent == null) return "";
        String cleaned = jsonContent.trim();
        // Limpeza de possíveis marcadores markdown ```json ... ```
        if (cleaned.startsWith("```json")) {
            cleaned = cleaned.substring(7);
        } else if (cleaned.startsWith("```")) {
            cleaned = cleaned.substring(3);
        }
        if (cleaned.endsWith("```")) {
            cleaned = cleaned.substring(0, cleaned.length() - 3);
        }
        return cleaned.trim();
    }

    private RecipeResponseDTO executeApiCall(String url, Map<String, Object> payload) throws Exception {
        String responseBody = restClient.post()
            .uri(url)
            .contentType(MediaType.APPLICATION_JSON)
            .body(payload)
            .retrieve()
            .body(String.class);

        return parseGeminiResponse(responseBody);
    }
}

