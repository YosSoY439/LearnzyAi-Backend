package th.ac.mju.itsci.learnzy.service;

import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.net.ssl.SSLHandshakeException;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class GeminiService {

    public static final int DEFAULT_EMBEDDING_DIM = 768;

    private static final int MAX_CONTENT_ATTEMPTS = 4;
    private static final int FALLBACK_MODEL_FIRST_ATTEMPT = 1;
    private static final double CHAT_TEMPERATURE = 0.50;
    private static final List<String> EMERGENCY_FALLBACK_URLS = List.of(
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent",
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-flash-lite-latest:generateContent"
    );
    private static final int CONTEXT_CACHE_MIN_CHARS = 3_800;
    private static final long CONTEXT_CACHE_TTL_MILLIS = 1_500_000L;
    private static final long CONTEXT_CACHE_FAILURE_COOLDOWN_MILLIS = 180_000L;

    public enum RoutingTier {
        SIMPLE, STANDARD, COMPLEX
    }

    private final RestClient restClient;
    private final RestClient contextCacheRestClient;
    private final HttpClient streamingHttpClient;
    private final ObjectMapper objectMapper;
    private final ConcurrentHashMap<String, CachedEmbedding> embeddingCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CachedContext> contextCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> contextCacheFailureUntil = new ConcurrentHashMap<>();
    private final ScheduledExecutorService streamWatchdog = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "gemini-stream-watchdog");
        t.setDaemon(true);
        return t;
    });

    @PreDestroy
    void shutdownStreamWatchdog() {
        streamWatchdog.shutdownNow();
    }

    private final AtomicLong simpleRoutedCount = new AtomicLong();
    private final AtomicLong standardRoutedCount = new AtomicLong();
    private final AtomicLong complexRoutedCount = new AtomicLong();
    private final AtomicLong contextCacheHitCount = new AtomicLong();
    private final AtomicLong contextCacheMissCount = new AtomicLong();
    private final AtomicLong faqCacheHitCount = new AtomicLong();
    private final AtomicLong totalPromptTokens = new AtomicLong();
    private final AtomicLong totalOutputTokens = new AtomicLong();
    private final AtomicLong totalCachedTokens = new AtomicLong();

    @Value("${gemini.api.key:}")
    private String apiKey;

    @Value("${gemini.api.url:https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent}")
    private String apiUrl;

    @Value("${gemini.fallback.url:https://generativelanguage.googleapis.com/v1beta/models/gemini-flash-lite-latest:generateContent}")
    private String fallbackUrl;

    @Value("${gemini.complex.url:}")
    private String complexUrl;

    @Value("${gemini.file.upload.url:https://generativelanguage.googleapis.com/upload/v1beta/files}")
    private String fileUploadUrl;

    @Value("${gemini.embedding.url:https://generativelanguage.googleapis.com/v1beta/models/gemini-embedding-001:embedContent}")
    private String embeddingUrl;

    @Value("${gemini.context.cache.url:https://generativelanguage.googleapis.com/v1beta/cachedContents}")
    private String contextCacheUrl;

    @Autowired
    public GeminiService(ObjectMapper objectMapper) {
        this(objectMapper, buildRestClient(10_000, 35_000), buildRestClient(4_000, 5_000),
                HttpClient.newBuilder()
                        .version(HttpClient.Version.HTTP_1_1)
                        .connectTimeout(Duration.ofSeconds(10))
                        .build());
    }

    GeminiService(ObjectMapper objectMapper, RestClient restClient, RestClient contextCacheRestClient,
            HttpClient streamingHttpClient) {
        this.restClient = restClient;
        this.contextCacheRestClient = contextCacheRestClient;
        this.streamingHttpClient = streamingHttpClient;
        this.objectMapper = objectMapper;
    }

    private static RestClient buildRestClient(int connectTimeoutMs, int readTimeoutMs) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(connectTimeoutMs);
        requestFactory.setReadTimeout(readTimeoutMs);
        return RestClient.builder().requestFactory(requestFactory).build();
    }

    public String uploadPdfToGemini(byte[] fileBytes, String displayName) {
        requireApiKey();
        try {
            ResponseEntity<String> initResponse = restClient.post()
                    .uri(fileUploadUrl)
                    .header("x-goog-api-key", apiKey)
                    .header("X-Goog-Upload-Protocol", "resumable")
                    .header("X-Goog-Upload-Command", "start")
                    .header("X-Goog-Upload-Header-Content-Length", String.valueOf(fileBytes.length))
                    .header("X-Goog-Upload-Header-Content-Type", "application/pdf")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("file", Map.of("display_name", displayName)))
                    .retrieve()
                    .toEntity(String.class);

            String uploadUrl = initResponse.getHeaders().getFirst("X-Goog-Upload-URL");
            if (uploadUrl == null || uploadUrl.isBlank()
                    || !uploadUrl.startsWith("https://generativelanguage.googleapis.com/")) {
                throw new RuntimeException("ไม่ได้รับ X-Goog-Upload-URL ที่ถูกต้องจาก Gemini File API");
            }

            String finalizeResponse = restClient.post()
                    .uri(URI.create(uploadUrl))
                    .header("X-Goog-Upload-Offset", "0")
                    .header("X-Goog-Upload-Command", "upload, finalize")
                    .contentType(MediaType.APPLICATION_PDF)
                    .body(fileBytes)
                    .retrieve()
                    .body(String.class);

            JsonNode root = objectMapper.readTree(finalizeResponse);
            String fileUri = root.path("file").path("uri").asText();
            if (fileUri == null || fileUri.isBlank()) {
                throw new RuntimeException("อัปโหลดไฟล์สำเร็จแต่ไม่พบ file.uri ในผลลัพธ์");
            }
            return fileUri;

        } catch (ResponseStatusException e) {
            throw e;
        } catch (RestClientResponseException e) {
            System.err.println("Gemini PDF upload returned HTTP " + e.getStatusCode().value());
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "อัปโหลดไฟล์ขึ้น Gemini ไม่สำเร็จ (HTTP " + e.getStatusCode().value() + ")",
                    e);
        } catch (Exception e) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY, "เกิดข้อผิดพลาดระหว่างอัปโหลดไฟล์ขึ้น Gemini", e);
        }
    }

    public List<Double> generateEmbedding(String text) {
        return generateEmbeddingInternal(text, null, null, 0);
    }

    public List<Double> generateDocumentEmbedding(String text, String title) {
        return generateEmbeddingInternal(text, "RETRIEVAL_DOCUMENT", title, DEFAULT_EMBEDDING_DIM);
    }

    public List<Double> generateQueryEmbedding(String text, int outputDimensionality) {
        return generateEmbeddingInternal(text, "RETRIEVAL_QUERY", null, outputDimensionality);
    }

    private List<Double> generateEmbeddingInternal(String text, String taskType, String title,
            int outputDimensionality) {
        if (!isApiKeyConfigured() || text == null || text.isBlank()) {
            return List.of();
        }
        String cleanTitle = (title != null && !title.isBlank()) ? title.trim() : null;
        if (cleanTitle != null && cleanTitle.length() > 200) {
            cleanTitle = cleanTitle.substring(0, 200);
        }
        int effectiveDim = (outputDimensionality > 0 && outputDimensionality < 3_072) ? outputDimensionality : 0;
        String cacheKey = digest((taskType == null ? "" : taskType)
                + "|" + effectiveDim
                + "|" + (cleanTitle == null ? "" : cleanTitle)
                + "|" + text);
        CachedEmbedding cached = embeddingCache.get(cacheKey);
        if (cached != null) {
            if (System.currentTimeMillis() - cached.createdAtMillis() < 1_800_000L)
                return cached.vector();
            embeddingCache.remove(cacheKey, cached);
        }
        try {
            Map<String, Object> body = new HashMap<>();
            body.put("content", Map.of(
                    "parts", List.of(Map.of("text", text))));
            if (taskType != null && !taskType.isBlank()) {
                body.put("taskType", taskType);
            }
            if (cleanTitle != null && "RETRIEVAL_DOCUMENT".equals(taskType)) {
                body.put("title", cleanTitle);
            }
            if (effectiveDim > 0) {
                body.put("outputDimensionality", effectiveDim);
            }

            String rawResponse = restClient.post()
                    .uri(embeddingUrl)
                    .header("x-goog-api-key", apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(String.class);

            JsonNode valuesNode = objectMapper.readTree(rawResponse)
                    .path("embedding")
                    .path("values");

            List<Double> vector = new ArrayList<>();
            if (valuesNode.isArray()) {
                for (JsonNode val : valuesNode) {
                    vector.add(val.asDouble());
                }
            }
            List<Double> immutableVector = List.copyOf(vector);
            if (!immutableVector.isEmpty()) {
                if (embeddingCache.size() >= 100)
                    embeddingCache.clear();
                embeddingCache.put(cacheKey, new CachedEmbedding(immutableVector, System.currentTimeMillis()));
            }
            return immutableVector;

        } catch (Exception e) {
            System.err.println("Warning: สร้าง Embedding ไม่สำเร็จ -> " + e.getMessage());
            return List.of();
        }
    }

    public String extractScannedPdfText(String geminiFileUri, String fileName) {
        if (!isApiKeyConfigured() || geminiFileUri == null || geminiFileUri.isBlank()) {
            return "";
        }
        String label = (fileName != null && !fileName.isBlank()) ? fileName.trim() : "document.pdf";
        String ocrPrompt = "Transcribe all text from PDF \"" + label + "\" accurately in Thai and English, "
                + "page by page, starting every page with [PAGE 1], [PAGE 2], etc. "
                + "Include text in images/slides, tables (readable Markdown/text), and math/science formulas "
                + "using Unicode symbols (e.g., x², √, ∫, ∑, ≤, ≥, ≠, ÷, ×, α, β). "
                + "Do not summarize, omit content, or add commentary.";
        List<Object> contents = List.of(Map.of(
                "role", "user",
                "parts", List.of(
                        Map.of("fileData", Map.of("mimeType", "application/pdf", "fileUri", geminiFileUri)),
                        Map.of("text", ocrPrompt))));
        Map<String, Object> requestBody = Map.of(
                "contents", contents,
                "generationConfig", Map.of(
                        "temperature", 0.1,
                        "maxOutputTokens", 8_192));
        try {
            String rawResponse = restClient.post()
                    .uri(apiUrl)
                    .header("x-goog-api-key", apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(requestBody)
                    .retrieve()
                    .body(String.class);
            if (rawResponse == null || rawResponse.isBlank()) {
                return "";
            }
            JsonNode root = objectMapper.readTree(rawResponse);
            recordUsage(root);
            StringBuilder transcribed = new StringBuilder(extractChatText(root));
            String finishReason = root.path("candidates").path(0).path("finishReason").asText("");
            for (int cont = 0; cont < 2 && "MAX_TOKENS".equals(finishReason); cont++) {
                List<Object> continued = new ArrayList<>();
                continued.add(contents.get(0));
                continued.add(Map.of("role", "model", "parts", List.of(Map.of("text", transcribed.toString()))));
                continued.add(Map.of("role", "user", "parts", List.of(Map.of(
                        "text", "Continue transcribing the remaining PDF pages immediately from where you stopped. Do not repeat earlier pages."))));
                Map<String, Object> contBody = Map.of(
                        "contents", continued,
                        "generationConfig", Map.of(
                                "temperature", 0.1,
                                "maxOutputTokens", 8_192));
                String rawCont = restClient.post()
                        .uri(apiUrl)
                        .header("x-goog-api-key", apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(contBody)
                        .retrieve()
                        .body(String.class);
                if (rawCont == null || rawCont.isBlank()) {
                    break;
                }
                JsonNode contRoot = objectMapper.readTree(rawCont);
                recordUsage(contRoot);
                String extra = extractChatText(contRoot);
                if (extra.isBlank()) {
                    break;
                }
                transcribed.append("\n").append(extra.stripLeading());
                finishReason = contRoot.path("candidates").path(0).path("finishReason").asText("");
            }
            return transcribed.toString().trim();
        } catch (Exception e) {
            System.err.println("Warning: OCR จาก Gemini ไม่สำเร็จ (" + label + ") -> " + e.getMessage());
            return "";
        }
    }

    public ChatGenerationResult askChatbotRouted(String systemPrompt, List<Object> contents, String latestUserText) {
        requireApiKey();
        RoutingTier tier = classifyTier(contents, latestUserText);
        recordTierCount(tier);
        return askChatbotRoutedInternal(systemPrompt, contents, latestUserText, tier, false);
    }

    private ChatGenerationResult askChatbotRoutedInternal(String systemPrompt, List<Object> contents,
            String latestUserText, RoutingTier tier, boolean preferFallbackFirst) {
        String preferredUrl = resolveUrlForTier(tier);
        String cachedContentName = preferFallbackFirst ? null : tryResolveContextCache(preferredUrl, systemPrompt);
        boolean usedContextCache = cachedContentName != null;

        Map<String, Object> inlineRequestBody = buildChatRequestBody(systemPrompt, contents, null, 8_192, CHAT_TEMPERATURE);
        Map<String, Object> primaryRequestBody = usedContextCache
                ? buildChatRequestBody(systemPrompt, contents, cachedContentName, 8_192, CHAT_TEMPERATURE)
                : inlineRequestBody;

        try {
            String rawResponse;
            try {
                rawResponse = generateContentWithRetry(
                        primaryRequestBody, inlineRequestBody, tier, preferFallbackFirst);
            } catch (RestClientResponseException rejected) {
                int status = rejected.getStatusCode().value();
                if (usedContextCache && (status == 400 || status == 404)) {
                    invalidateContextCache(preferredUrl, systemPrompt);
                    usedContextCache = false;
                    rawResponse = generateContentWithRetry(
                            inlineRequestBody, inlineRequestBody, tier, preferFallbackFirst);
                } else if (hasFileDataParts(contents) && (status == 400 || status == 403 || status == 404 || status == 503)) {
                    // กรณี Gemini File URI หมดอายุ ถูกลบ หรือโมเดลรับไฟล์ PDF แล้ว overload (503) → ตัด fileData แล้วใช้ข้อความที่สกัดจาก PDF ใน systemPrompt แทน
                    System.err.println("Gemini rejected fileData URI (HTTP " + status
                            + "); retrying with extracted text context only");
                    List<Object> textOnlyContents = stripFileDataParts(contents);
                    Map<String, Object> textOnlyBody = buildChatRequestBody(
                            systemPrompt, textOnlyContents, null, 8_192, CHAT_TEMPERATURE);
                    usedContextCache = false;
                    rawResponse = generateContentWithRetry(
                            textOnlyBody, textOnlyBody, tier, preferFallbackFirst);
                } else {
                    throw rejected;
                }
            }

            JsonNode root = objectMapper.readTree(rawResponse);
            recordUsage(root);
            String finishReason = root.path("candidates").path(0).path("finishReason").asText("");
            StringBuilder reply = new StringBuilder(extractChatText(root));
            if (reply.toString().isBlank()) {
                throw new RuntimeException("Gemini ไม่ได้ส่งข้อความกลับมา");
            }

            for (int continuation = 0; continuation < 2
                    && needsChatContinuation(reply.toString(), finishReason); continuation++) {
                List<Object> continuedContents = new ArrayList<>(contents);
                continuedContents.add(Map.of("role", "model", "parts", List.of(Map.of("text", reply.toString()))));
                continuedContents.add(Map.of("role", "user", "parts", List.of(Map.of(
                        "text", CHAT_CONTINUATION_PROMPT))));
                Map<String, Object> continuationRequest = buildChatRequestBody(systemPrompt, continuedContents, null,
                        4_096, 0.3);

                JsonNode continuationRoot = objectMapper.readTree(generateContentWithRetry(
                        continuationRequest, continuationRequest, tier, preferFallbackFirst));
                recordUsage(continuationRoot);
                String continuationText = extractChatText(continuationRoot);
                if (continuationText.isBlank())
                    break;
                reply.append("\n").append(continuationText.stripLeading());
                finishReason = continuationRoot.path("candidates").path(0).path("finishReason").asText("");
            }
            if (needsChatContinuation(reply.toString(), finishReason)) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                        "AI ส่งคำตอบไม่จบ กรุณาลองส่งคำถามอีกครั้ง");
            }
            recoverIncompleteReplyIfNeeded(systemPrompt, contents, reply, finishReason,
                    latestUserText, tier, preferFallbackFirst, root, null);
            return new ChatGenerationResult(reply.toString(), tier.name(), usedContextCache);
        } catch (ResponseStatusException e) {
            throw e;
        } catch (RestClientResponseException e) {
            System.err.println("=== GEMINI CHAT HTTP ERROR (" + e.getStatusCode() + ") ===");
            System.err.println(e.getResponseBodyAsString());
            HttpStatus responseStatus = e.getStatusCode().value() == 429
                    ? HttpStatus.TOO_MANY_REQUESTS
                    : e.getStatusCode().value() == 503
                            ? HttpStatus.SERVICE_UNAVAILABLE
                            : HttpStatus.BAD_GATEWAY;
            String message = e.getStatusCode().value() == 503
                    ? "Gemini ยังมีคำขอหนาแน่นหลังลองเชื่อมต่อหลายครั้ง กรุณารอสักครู่แล้วส่งใหม่"
                    : "Gemini API ตอบกลับไม่สำเร็จ (HTTP " + e.getStatusCode().value() + ")";
            throw new ResponseStatusException(responseStatus, message, e);
        } catch (Exception e) {
            if (hasCause(e, SocketTimeoutException.class) || hasCause(e, HttpTimeoutException.class)) {
                throw new ResponseStatusException(
                        HttpStatus.GATEWAY_TIMEOUT, "AI ตอบสนองช้ากว่าปกติ กรุณากดลองส่งอีกครั้ง", e);
            }
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY, "ประมวลผลข้อความจาก AI ไม่สำเร็จ", e);
        }
    }

    public String askShortPrompt(String systemPrompt, String userPrompt, int maxOutputTokens) {
        requireApiKey();
        recordTierCount(RoutingTier.SIMPLE);
        int cappedTokens = Math.max(64, Math.min(2_048, maxOutputTokens));
        List<Object> contents = List.of(Map.of("role", "user", "parts", List.of(Map.of("text", userPrompt))));
        Map<String, Object> requestBody = buildChatRequestBody(systemPrompt, contents, null, cappedTokens, 0.3);
        try {
            String rawResponse = generateContentWithRetry(requestBody, RoutingTier.SIMPLE);
            JsonNode root = objectMapper.readTree(rawResponse);
            recordUsage(root);
            return MathTextSanitizer.sanitize(extractChatText(root));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "ประมวลผลคำตอบไม่สำเร็จ", e);
        }
    }

    public String askMultimodalPrompt(String systemPrompt, String userPrompt,
                                      String mimeType, byte[] fileBytes, int maxOutputTokens) {
        requireApiKey();
        if (fileBytes == null || fileBytes.length == 0 || mimeType == null || mimeType.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ไม่พบไฟล์สำหรับให้ AI วิเคราะห์");
        }
        recordTierCount(RoutingTier.STANDARD);
        int cappedTokens = Math.max(256, Math.min(4_096, maxOutputTokens));
        String encoded = Base64.getEncoder().encodeToString(fileBytes);
        List<Object> parts = List.of(
                Map.of("text", userPrompt == null ? "" : userPrompt),
                Map.of("inlineData", Map.of("mimeType", mimeType, "data", encoded)));
        List<Object> contents = List.of(Map.of("role", "user", "parts", parts));
        Map<String, Object> requestBody = buildChatRequestBody(systemPrompt, contents, null, cappedTokens, 0.25);
        try {
            String rawResponse = generateContentWithRetry(requestBody, RoutingTier.STANDARD);
            JsonNode root = objectMapper.readTree(rawResponse);
            recordUsage(root);
            return extractChatText(root);
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "วิเคราะห์ไฟล์ด้วย AI ไม่สำเร็จ", e);
        }
    }

    public String askAnalysisPrompt(String systemPrompt, String userPrompt) {
        requireApiKey();
        recordTierCount(RoutingTier.COMPLEX);
        List<Object> contents = new ArrayList<>();
        contents.add(Map.of("role", "user", "parts", List.of(Map.of("text", userPrompt))));
        Map<String, Object> requestBody = buildChatRequestBody(systemPrompt, contents, null, 8_192, 0.35);
        try {
            String rawResponse = generateContentWithRetry(requestBody, RoutingTier.COMPLEX);
            JsonNode root = objectMapper.readTree(rawResponse);
            recordUsage(root);
            StringBuilder text = new StringBuilder(extractChatText(root));
            String finishReason = root.path("candidates").path(0).path("finishReason").asText("");

            if (text.toString().isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "AI ไม่ส่งผลการวิเคราะห์กลับมา");
            }
            // หากข้อความยาวจนถูกตัดกลางประโยค (MAX_TOKENS) ให้ต่อให้จบสมบูรณ์
            for (int cont = 0; cont < 2 && "MAX_TOKENS".equals(finishReason); cont++) {
                List<Object> continued = new ArrayList<>(contents);
                continued.add(Map.of("role", "model", "parts", List.of(Map.of("text", text.toString()))));
                continued.add(Map.of("role", "user", "parts", List.of(Map.of(
                        "text",
                        "คำตอบก่อนหน้าตัดกลางคัน ให้เขียนต่อจากตำแหน่งที่ค้างทันทีจนครบทุกข้อ ห้ามเริ่มซ้ำตั้งแต่ต้น"))));
                Map<String, Object> contBody = buildChatRequestBody(systemPrompt, continued, null, 6_000, 0.35);
                JsonNode contRoot = objectMapper.readTree(generateContentWithRetry(contBody, RoutingTier.COMPLEX));
                recordUsage(contRoot);
                String extra = extractChatText(contRoot);
                if (extra.isBlank())
                    break;
                text.append("\n").append(extra.stripLeading());
                finishReason = contRoot.path("candidates").path(0).path("finishReason").asText("");
            }
            return MathTextSanitizer.sanitize(text.toString());
        } catch (ResponseStatusException e) {
            throw e;
        } catch (RestClientResponseException e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "วิเคราะห์ข้อมูลด้วย AI ไม่สำเร็จ (HTTP " + e.getStatusCode().value() + ")", e);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "วิเคราะห์ข้อมูลด้วย AI ไม่สำเร็จ", e);
        }
    }

    // 5. สตรีมคำตอบจาก Gemini ทีละชิ้น (SSE) พร้อมบันทึก Token Usage และ Fallback
    // อัตโนมัติ
    public ChatGenerationResult streamChatbotRouted(String systemPrompt, List<Object> contents,
            String latestUserText, Consumer<String> onChunk) {
        requireApiKey();
        RoutingTier tier = classifyTier(contents, latestUserText);
        recordTierCount(tier);

        String targetUrl = resolveUrlForTier(tier);
        String streamUrl = targetUrl.replace(":generateContent", ":streamGenerateContent")
                + (targetUrl.contains("?") ? "&alt=sse" : "?alt=sse");

        String cachedContentName = tryResolveContextCache(targetUrl, systemPrompt);
        boolean usedContextCache = cachedContentName != null;
        Map<String, Object> requestBody = buildChatRequestBody(systemPrompt, contents, cachedContentName, 8_192, CHAT_TEMPERATURE);

        boolean emittedAnyChunk = false;
        try {
            String jsonBody = objectMapper.writeValueAsString(requestBody);
            HttpRequest httpRequest = HttpRequest.newBuilder()
                    .uri(URI.create(streamUrl))
                    .header("Content-Type", "application/json")
                    .header("x-goog-api-key", apiKey)
                    .timeout(Duration.ofSeconds(45))
                    .POST(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8))
                    .build();

            HttpResponse<InputStream> response = streamingHttpClient.send(
                    httpRequest, HttpResponse.BodyHandlers.ofInputStream());

            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                try (InputStream errBody = response.body()) {
                    if (errBody != null) {
                        errBody.readNBytes(512);
                    }
                } catch (Exception ignored) { }
                if (usedContextCache)
                    invalidateContextCache(targetUrl, systemPrompt);
                System.err.println("Gemini stream returned HTTP " + response.statusCode()
                        + " on " + targetUrl + "; switching directly to fallback model");
                ChatGenerationResult fallback = askChatbotRoutedInternal(
                        systemPrompt, contents, latestUserText, tier, true);
                if (onChunk != null && fallback.reply() != null)
                    onChunk.accept(fallback.reply());
                return fallback;
            }

            StringBuilder fullReply = new StringBuilder();
            JsonNode lastUsageRoot = null;
            String lastFinishReason = "";
            long streamDeadline = System.currentTimeMillis() + 90_000L;
            try (InputStream bodyStream = response.body();
                 BufferedReader reader = new BufferedReader(
                         new InputStreamReader(bodyStream, StandardCharsets.UTF_8))) {
                ScheduledFuture<?> deadlineGuard = streamWatchdog.schedule(() -> {
                    try {
                        bodyStream.close();
                    } catch (IOException ignored) { }
                }, 90_000L, TimeUnit.MILLISECONDS);
                try {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (System.currentTimeMillis() > streamDeadline) {
                            throw new HttpTimeoutException("Gemini stream exceeded 90s deadline");
                        }
                        if (!line.startsWith("data:"))
                            continue;
                        String payload = line.substring(5).trim();
                        if (payload.isEmpty() || "[DONE]".equals(payload))
                            continue;
                        JsonNode chunkRoot = objectMapper.readTree(payload);
                        if (chunkRoot.has("usageMetadata"))
                            lastUsageRoot = chunkRoot;
                        String chunkFinish = chunkRoot.path("candidates").path(0).path("finishReason").asText("");
                        if (!chunkFinish.isBlank())
                            lastFinishReason = chunkFinish;
                        String chunkText = extractChatText(chunkRoot);
                        if (!chunkText.isEmpty()) {
                            fullReply.append(chunkText);
                            emittedAnyChunk = true;
                            if (onChunk != null)
                                onChunk.accept(chunkText);
                        }
                    }
                } finally {
                    deadlineGuard.cancel(false);
                }
            }
            if (lastUsageRoot != null)
                recordUsage(lastUsageRoot);
            if (fullReply.toString().isBlank()) {
                System.err.println("Gemini stream returned empty body; switching directly to fallback model");
                ChatGenerationResult fallback = askChatbotRoutedInternal(
                        systemPrompt, contents, latestUserText, tier, true);
                if (onChunk != null && fallback.reply() != null)
                    onChunk.accept(fallback.reply());
                return fallback;
            }
            for (int continuation = 0; continuation < 2
                    && needsChatContinuation(fullReply.toString(), lastFinishReason); continuation++) {
                try {
                    List<Object> continuedContents = new ArrayList<>(contents);
                    continuedContents.add(Map.of("role", "model", "parts", List.of(Map.of("text", fullReply.toString()))));
                    continuedContents.add(Map.of("role", "user", "parts", List.of(Map.of(
                            "text", CHAT_CONTINUATION_PROMPT))));
                    Map<String, Object> continuationRequest = buildChatRequestBody(systemPrompt, continuedContents, null,
                            4_096, 0.3);
                    String rawContJson;
                    try {
                        rawContJson = generateContentWithRetry(continuationRequest, continuationRequest, tier, false);
                    } catch (RestClientResponseException rejected) {
                        int status = rejected.getStatusCode().value();
                        if (hasFileDataParts(continuedContents) && (status == 400 || status == 403 || status == 404)) {
                            List<Object> strippedContents = stripFileDataParts(continuedContents);
                            Map<String, Object> strippedRequest = buildChatRequestBody(
                                    systemPrompt, strippedContents, null, 4_096, 0.3);
                            rawContJson = generateContentWithRetry(strippedRequest, strippedRequest, tier, false);
                        } else {
                            throw rejected;
                        }
                    }
                    JsonNode continuationRoot = objectMapper.readTree(rawContJson);
                    recordUsage(continuationRoot);
                    lastUsageRoot = continuationRoot;
                    String continuationText = extractChatText(continuationRoot);
                    if (continuationText.isBlank())
                        break;
                    String delta = "\n" + continuationText.stripLeading();
                    fullReply.append(delta);
                    if (onChunk != null)
                        onChunk.accept(delta);
                    lastFinishReason = continuationRoot.path("candidates").path(0).path("finishReason").asText("");
                } catch (Exception contError) {
                    System.err.println("Gemini stream continuation failed (" + contError.getClass().getSimpleName()
                            + ": " + contError.getMessage() + "); finalizing already-streamed reply");
                    break;
                }
            }
            recoverIncompleteReplyIfNeeded(systemPrompt, contents, fullReply, lastFinishReason,
                    latestUserText, tier, false, lastUsageRoot, onChunk);
            return new ChatGenerationResult(fullReply.toString(), tier.name(), usedContextCache);
        } catch (Exception streamError) {
            // Never append a second full reply onto an already-streamed partial response.
            if (emittedAnyChunk) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                        "การสตรีมคำตอบขาดช่วง กรุณากดลองส่งอีกครั้ง", streamError);
            }
            System.err.println("Gemini stream failed (" + streamError.getClass().getSimpleName()
                    + ": " + streamError.getMessage() + "); switching directly to fallback model");
            ChatGenerationResult fallback = askChatbotRoutedInternal(
                    systemPrompt, contents, latestUserText, tier, true);
            if (onChunk != null && fallback.reply() != null)
                onChunk.accept(fallback.reply());
            return fallback;
        }
    }

    private void recordUsage(JsonNode root) {
        JsonNode usage = root.path("usageMetadata");
        if (usage.isMissingNode() || usage.isNull())
            return;
        long prompt = usage.path("promptTokenCount").asLong(0L);
        long output = usage.path("candidatesTokenCount").asLong(0L);
        long cached = usage.path("cachedContentTokenCount").asLong(0L);
        if (prompt > 0)
            totalPromptTokens.addAndGet(prompt);
        if (output > 0)
            totalOutputTokens.addAndGet(output);
        if (cached > 0)
            totalCachedTokens.addAndGet(cached);
    }

    public boolean isApiKeyConfigured() {
        return apiKey != null && !apiKey.isBlank();
    }

    public void recordFaqHit() {
        faqCacheHitCount.incrementAndGet();
    }

    public Map<String, Object> getAiMetrics() {
        Map<String, Object> metrics = new HashMap<>();
        metrics.put("simpleRoutedCount", simpleRoutedCount.get());
        metrics.put("standardRoutedCount", standardRoutedCount.get());
        metrics.put("complexRoutedCount", complexRoutedCount.get());
        metrics.put("contextCacheHits", contextCacheHitCount.get());
        metrics.put("contextCacheMisses", contextCacheMissCount.get());
        metrics.put("activeContextCacheEntries", contextCache.size());
        metrics.put("embeddingCacheEntries", embeddingCache.size());
        metrics.put("faqCacheHits", faqCacheHitCount.get());
        metrics.put("totalPromptTokens", totalPromptTokens.get());
        metrics.put("totalOutputTokens", totalOutputTokens.get());
        metrics.put("totalCachedTokens", totalCachedTokens.get());
        metrics.put("simpleModelUrl", fallbackUrl);
        metrics.put("standardModelUrl", apiUrl);
        metrics.put("complexModelUrl", (complexUrl == null || complexUrl.isBlank()) ? apiUrl : complexUrl);
        return metrics;
    }

    private Map<String, Object> buildChatRequestBody(String systemPrompt, List<Object> contents,
            String cachedContentName, int maxTokens, double temperature) {
        Map<String, Object> body = new HashMap<>();
        if (cachedContentName != null && !cachedContentName.isBlank()) {
            body.put("cachedContent", cachedContentName);
        } else {
            body.put("systemInstruction", Map.of("parts", List.of(Map.of("text", systemPrompt))));
        }
        body.put("contents", contents);
        body.put("generationConfig", Map.of(
                "temperature", temperature,
                "maxOutputTokens", maxTokens));
        return body;
    }

    private RoutingTier classifyTier(List<Object> contents, String latestUserText) {
        if (hasFileDataParts(contents) || totalTextChars(contents) > 12_000
                || containsComplexKeywords(latestUserText)) {
            return RoutingTier.COMPLEX;
        }
        String clean = latestUserText == null ? "" : latestUserText.trim().toLowerCase();
        if (contents != null && contents.size() <= 2 && clean.length() <= 60 && isSimplePrompt(clean)) {
            return RoutingTier.SIMPLE;
        }
        return RoutingTier.STANDARD;
    }

    private int totalTextChars(List<Object> contents) {
        if (contents == null) return 0;
        int total = 0;
        for (Object item : contents) {
            if (item instanceof Map<?, ?> entry && entry.get("parts") instanceof List<?> parts) {
                for (Object part : parts) {
                    if (part instanceof Map<?, ?> partMap && partMap.get("text") instanceof String s) {
                        total += s.length();
                    }
                }
            }
        }
        return total;
    }

    private boolean containsComplexKeywords(String text) {
        if (text == null)
            return false;
        return text.contains("พิสูจน์") || text.contains("หลายขั้นตอน") || text.contains("วิเคราะห์")
                || text.contains("อนุพันธ์") || text.contains("อินทิเกรต") || text.length() > 500;
    }

    private boolean isSimplePrompt(String clean) {
        return clean.matches("^(สวัสดี|หวัดดี|ขอบคุณ|เข้าใจแล้ว|โอเค|ok|hi|hello|รับทราบ|ขอคำใบ้).*")
                || (clean.length() <= 25 && !clean.matches(".*\\d+.*[+\\-*/=].*"));
    }

    private void recordTierCount(RoutingTier tier) {
        switch (tier) {
            case SIMPLE -> simpleRoutedCount.incrementAndGet();
            case STANDARD -> standardRoutedCount.incrementAndGet();
            case COMPLEX -> complexRoutedCount.incrementAndGet();
        }
    }

    // ใช้โมเดลหลักที่เก่งที่สุดสำหรับทุกคำถามนักเรียน (เก็บ fallbackUrl ไว้เฉพาะกรณี error/timeout)
    String resolveUrlForTier(RoutingTier tier) {
        if (complexUrl != null && !complexUrl.isBlank()) {
            return complexUrl;
        }
        return apiUrl;
    }

    // shortcut: disabled explicit cachedContents because systemPrompt includes per-student progress/context (~0% hit rate, adds up to 5s/turn)
    private String tryResolveContextCache(String targetUrl, String systemPrompt) {
        return null;
    }

    @SuppressWarnings("unused")
    private String tryResolveContextCacheLegacy(String targetUrl, String systemPrompt) {
        if (systemPrompt == null || systemPrompt.length() < CONTEXT_CACHE_MIN_CHARS) {
            return null;
        }
        String modelPath = extractModelPath(targetUrl);
        if (modelPath == null)
            return null;

        String cacheKey = digest(modelPath + "|" + systemPrompt);
        long now = System.currentTimeMillis();
        CachedContext cached = contextCache.get(cacheKey);
        if (cached != null && now < cached.expiresAtMillis()) {
            contextCacheHitCount.incrementAndGet();
            return cached.name();
        }
        if (cached != null)
            contextCache.remove(cacheKey, cached);

        Long failureCooldownUntil = contextCacheFailureUntil.get(cacheKey);
        if (failureCooldownUntil != null && now < failureCooldownUntil) {
            return null;
        }

        try {
            Map<String, Object> body = Map.of(
                    "model", modelPath,
                    "systemInstruction", Map.of("parts", List.of(Map.of("text", systemPrompt))),
                    "ttl", "1800s");
            String raw = contextCacheRestClient.post()
                    .uri(contextCacheUrl)
                    .header("x-goog-api-key", apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(String.class);
            String name = objectMapper.readTree(raw).path("name").asText("");
            if (!name.isBlank()) {
                if (contextCache.size() >= 100)
                    contextCache.clear();
                contextCacheFailureUntil.remove(cacheKey);
                contextCache.put(cacheKey,
                        new CachedContext(name, System.currentTimeMillis() + CONTEXT_CACHE_TTL_MILLIS));
                contextCacheMissCount.incrementAndGet();
                return name;
            }
        } catch (Exception ignored) {
            contextCacheMissCount.incrementAndGet();
        }
        if (contextCacheFailureUntil.size() >= 100) {
            contextCacheFailureUntil.clear();
        }
        contextCacheFailureUntil.put(cacheKey, System.currentTimeMillis() + CONTEXT_CACHE_FAILURE_COOLDOWN_MILLIS);
        return null;
    }

    private void invalidateContextCache(String targetUrl, String systemPrompt) {
        String modelPath = extractModelPath(targetUrl);
        if (modelPath == null || systemPrompt == null)
            return;
        contextCache.remove(digest(modelPath + "|" + systemPrompt));
    }

    private static final Pattern MODEL_PATH_PATTERN = Pattern.compile("/(models/[^/:]+)");

    private String extractModelPath(String url) {
        if (url == null)
            return null;
        Matcher matcher = MODEL_PATH_PATTERN.matcher(url);
        return matcher.find() ? matcher.group(1) : null;
    }

    String extractChatText(JsonNode root) {
        JsonNode parts = root.path("candidates").path(0).path("content").path("parts");
        StringBuilder text = new StringBuilder();
        if (parts.isArray()) {
            for (JsonNode part : parts) {
                if (part.path("thought").asBoolean(false)) {
                    continue;
                }
                String value = part.path("text").asText("");
                if (!value.isEmpty()) {
                    if (!text.isEmpty() && text.charAt(text.length() - 1) != '\n' && value.charAt(0) != '\n'
                            && looksLikeBlockBoundary(text, value)) {
                        text.append("\n");
                    }
                    text.append(value);
                }
            }
        }
        return text.toString();
    }

    private static boolean looksLikeBlockBoundary(StringBuilder existing, String incoming) {
        char last = existing.charAt(existing.length() - 1);
        char first = incoming.charAt(0);
        boolean endOfSentenceOrBlock = last == '.' || last == '?' || last == '!' || last == ']' || last == ')';
        boolean startsBlockMarker = first == '#' || first == '-' || first == '*' || first == '[' || Character.isDigit(first);
        return endOfSentenceOrBlock || startsBlockMarker;
    }

    private static final String CHAT_CONTINUATION_PROMPT =
            "คำตอบก่อนหน้าหยุดก่อนจบ ให้ต่อจากตำแหน่งที่หยุดทันที ห้ามเริ่มใหม่หรือพูดซ้ำ "
                    + "ทำประโยคและขั้นตอนที่ค้างอยู่ให้สมบูรณ์ ปิด Markdown ตัวหนาที่ยังเปิดอยู่ "
                    + "และปิดท้ายด้วยแท็กบรรทัดเดียว [[LEARNZY_META:{...}]] ให้ครบถ้วนหากยังไม่ได้ส่ง";

    private static final String INCOMPLETE_REPLY_RECOVERY_PROMPT =
            "คำตอบก่อนหน้าสั้นเกินไปหรือหยุดก่อนจบ (มีเพียงคำเกริ่นหรือแท็กไม่สมบูรณ์) "
                    + "ให้เขียนเนื้อหา คำถาม หรือขั้นตอนที่นักเรียนขอต่อจากคำเกริ่นนั้นทันทีเป็นข้อความปกติที่สมบูรณ์ "
                    + "(ใส่ quickQuiz เป็น null และเขียนคำถามลงในข้อความหลักโดยตรง) ห้ามหยุดแค่คำเกริ่น "
                    + "ห้ามเฉลยคำตอบสุดท้ายแทนนักเรียนเด็ดขาด "
                    + "และปิดท้ายด้วยแท็ก [[LEARNZY_META:{...}]] ที่เป็น JSON ถูกต้องครบถ้วน";

    boolean needsChatContinuation(String text, String finishReason) {
        return text != null && !text.isBlank() && "MAX_TOKENS".equals(finishReason);
    }

    boolean needsIncompleteReplyRecovery(String rawReply, String finishReason, String latestUserText) {
        if (rawReply == null || rawReply.isBlank()) {
            return false;
        }
        String visible = stripMetaTailForContinuation(rawReply);
        boolean visibleIncomplete = visible.length() < 40
                || hasUnclosedBold(visible)
                || hasDanglingTrailingLine(visible)
                || visible.endsWith(":")
                || visible.endsWith("：");
        int lastTagIdx = rawReply.lastIndexOf("[LEARNZY_META:");
        boolean hasValidQuickQuiz = false;
        if (lastTagIdx < 0) {
            if (findTrailingPartialMetaPrefixStart(rawReply) >= 0) {
                return visibleIncomplete;
            }
        } else {
            int jsonStart = lastTagIdx + "[LEARNZY_META:".length();
            int jsonEnd = findBalancedJsonEnd(rawReply, jsonStart);
            if (jsonEnd <= jsonStart) {
                return visibleIncomplete;
            }
            int openBrace = rawReply.indexOf('{', jsonStart);
            String jsonStr = rawReply.substring(openBrace, jsonEnd);
            try {
                JsonNode metaNode = objectMapper.readTree(jsonStr);
                hasValidQuickQuiz = isValidQuickQuizNode(metaNode.path("quickQuiz"));
            } catch (Exception ignored) {
                return visibleIncomplete;
            }
        }

        if (lastTagIdx < 0) {
            if (finishReason != null && !finishReason.isBlank()
                    && !"STOP".equals(finishReason) && !"MAX_TOKENS".equals(finishReason)) {
                return true;
            }
            if (hasUnclosedBold(visible) || hasDanglingTrailingLine(visible)) {
                return true;
            }
            String cleanQuery = latestUserText == null ? "" : latestUserText.trim().toLowerCase();
            if (visible.length() >= 40 && !isSimplePrompt(cleanQuery) && !endsWithNaturalSentenceEnding(visible)) {
                return true;
            }
        }
        if (!hasValidQuickQuiz) {
            String cleanQuery = latestUserText == null ? "" : latestUserText.trim().toLowerCase();
            if (visible.length() < 20 && !isSimplePrompt(cleanQuery)) {
                return true;
            }
            if ((visible.endsWith(":") || visible.endsWith("：")) && visible.length() < 120) {
                return true;
            }
            if (finishReason != null && !finishReason.isBlank()
                    && !"STOP".equals(finishReason) && !"MAX_TOKENS".equals(finishReason)
                    && visible.length() < 40) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasUnclosedBold(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        String withoutCode = text.replaceAll("(?s)```[\\s\\S]*?```", "")
                .replaceAll("`[^`\\n]+`", "");
        int count = 0;
        int idx = 0;
        while ((idx = withoutCode.indexOf("**", idx)) >= 0) {
            count++;
            idx += 2;
        }
        return (count % 2) != 0;
    }

    private static boolean endsWithNaturalSentenceEnding(String visible) {
        if (visible == null || visible.isBlank()) {
            return false;
        }
        String trimmed = visible.stripTrailing();
        char last = trimmed.charAt(trimmed.length() - 1);
        if ("?!.…\"')]}»`".indexOf(last) >= 0 || last == '\u201D' || last == '\u2019') {
            return true;
        }
        String[] endings = {
                "ครับ", "ค่ะ", "คะ", "นะ", "ไหม", "มั้ย", "เลย", "กัน", "ด้วย", "เถอะ", "ได้", "อยู่", "แล้ว", "จ้า", "จ้ะ"
        };
        for (String ending : endings) {
            if (trimmed.endsWith(ending)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasDanglingTrailingLine(String visible) {
        if (visible == null || visible.isBlank()) {
            return false;
        }
        String[] lines = visible.split("\\R");
        for (int i = lines.length - 1; i >= 0; i--) {
            String lastLine = lines[i].trim();
            if (lastLine.isEmpty()) {
                continue;
            }
            if (lastLine.matches("(?i)^(?:\\*\\*)?(?:Step|ขั้นที่)\\s+\\d+(?:\\s*\\([^)]*\\))?\\s*[:.]?(?:\\*\\*)?$")) {
                return true;
            }
            return lastLine.matches("^(?:[-*•]|\\d+[.)])$");
        }
        return false;
    }

    String stripMetaTailForContinuation(String rawReply) {
        if (rawReply == null || rawReply.isEmpty()) {
            return "";
        }
        int idx = rawReply.indexOf("[LEARNZY_META:");
        int start = idx >= 0
                ? ((idx > 0 && rawReply.charAt(idx - 1) == '[') ? idx - 1 : idx)
                : findTrailingPartialMetaPrefixStart(rawReply);
        if (start < 0) {
            return rawReply.trim();
        }
        return rawReply.substring(0, start)
                .replaceFirst("(?s)\\s*```(?:[a-zA-Z0-9_-]+)?\\s*$", "")
                .trim();
    }

    private void recoverIncompleteReplyIfNeeded(
            String systemPrompt,
            List<Object> contents,
            StringBuilder fullReply,
            String finishReason,
            String latestUserText,
            RoutingTier tier,
            boolean preferFallbackFirst,
            JsonNode lastUsageRoot,
            Consumer<String> onChunk) {
        boolean needsRecovery = needsIncompleteReplyRecovery(fullReply.toString(), finishReason, latestUserText);
        if ((finishReason != null && !finishReason.isBlank() && !"STOP".equals(finishReason)) || needsRecovery) {
            JsonNode usage = (lastUsageRoot == null) ? null : lastUsageRoot.path("usageMetadata");
            long thoughtsTokens = usage == null ? -1L : usage.path("thoughtsTokenCount").asLong(-1L);
            long candidateTokens = usage == null ? -1L : usage.path("candidatesTokenCount").asLong(-1L);
            System.err.println("Gemini response diagnostic: finishReason="
                    + (finishReason == null || finishReason.isBlank() ? "NONE" : finishReason)
                    + " thoughtsTokens=" + thoughtsTokens
                    + " candidatesTokens=" + candidateTokens
                    + " replyLen=" + fullReply.length()
                    + " recovery=" + needsRecovery);
        }
        if (!needsRecovery) {
            return;
        }
        try {
            String currentRaw = fullReply.toString();
            boolean hadMetaTag = currentRaw.contains("[LEARNZY_META:") || findTrailingPartialMetaPrefixStart(currentRaw) >= 0;
            String cleanPrefix = stripMetaTailForContinuation(currentRaw);
            List<Object> recoveryContents = new ArrayList<>(stripFileDataParts(contents));
            recoveryContents.add(Map.of("role", "model", "parts",
                    List.of(Map.of("text", cleanPrefix.isEmpty() ? currentRaw : cleanPrefix))));
            recoveryContents.add(Map.of("role", "user", "parts",
                    List.of(Map.of("text", INCOMPLETE_REPLY_RECOVERY_PROMPT))));
            Map<String, Object> recoveryRequest = buildChatRequestBody(
                    systemPrompt, recoveryContents, null, 4_096, 0.3);
            JsonNode recoveryRoot = objectMapper.readTree(
                    generateContentWithRetry(recoveryRequest, recoveryRequest, tier, preferFallbackFirst));
            recordUsage(recoveryRoot);
            String recoveredText = extractChatText(recoveryRoot);
            if (recoveredText.isBlank()) {
                return;
            }
            String joiner = cleanPrefix.isEmpty()
                    ? ""
                    : (!endsWithNaturalSentenceEnding(cleanPrefix) ? " " : "\n\n");
            String delta = joiner + recoveredText.stripLeading();
            fullReply.setLength(0);
            if (!cleanPrefix.isEmpty()) {
                fullReply.append(cleanPrefix);
            }
            fullReply.append(delta);
            if (onChunk != null && !hadMetaTag) {
                onChunk.accept(delta);
            }
        } catch (Exception recError) {
            System.err.println("Gemini incomplete reply recovery failed ("
                    + recError.getClass().getSimpleName() + ": " + recError.getMessage()
                    + "); keeping existing reply");
        }
    }

    private static int findTrailingPartialMetaPrefixStart(String text) {
        if (text == null || text.isEmpty()) {
            return -1;
        }
        int lastBracket = text.lastIndexOf('[');
        if (lastBracket < 0) {
            return -1;
        }
        int start = (lastBracket > 0 && text.charAt(lastBracket - 1) == '[') ? lastBracket - 1 : lastBracket;
        String tail = text.substring(start).stripTrailing();
        if (tail.length() >= 3 && ("[[LEARNZY_META:".startsWith(tail) || "[LEARNZY_META:".startsWith(tail))) {
            return start;
        }
        return -1;
    }

    private static int findBalancedJsonEnd(String text, int fromIndex) {
        int openBrace = text.indexOf('{', fromIndex);
        if (openBrace < 0) {
            return -1;
        }
        String between = text.substring(fromIndex, openBrace).trim();
        if (!between.isEmpty() && !between.matches("(?i)```(?:json)?")) {
            return -1;
        }
        int depth = 0;
        boolean inString = false;
        boolean escape = false;
        for (int i = openBrace; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (inString) {
                if (escape) {
                    escape = false;
                } else if (ch == '\\') {
                    escape = true;
                } else if (ch == '"') {
                    inString = false;
                }
            } else if (ch == '"') {
                inString = true;
            } else if (ch == '{') {
                depth++;
            } else if (ch == '}') {
                depth--;
                if (depth == 0) {
                    return i + 1;
                }
            }
        }
        return -1;
    }

    private static boolean isValidQuickQuizNode(JsonNode quizNode) {
        if (quizNode == null || !quizNode.isObject()) {
            return false;
        }
        String question = quizNode.path("question").asText("").trim();
        JsonNode optsNode = quizNode.path("options");
        if (question.isBlank() || !optsNode.isArray()) {
            return false;
        }
        int validOpts = 0;
        for (JsonNode opt : optsNode) {
            if (!opt.asText("").trim().isBlank()) {
                validOpts++;
            }
        }
        if (validOpts < 2) {
            return false;
        }
        int idx = quizNode.has("correctIndex")
                ? quizNode.path("correctIndex").asInt(-1)
                : quizNode.path("correct_index").asInt(-1);
        return idx >= 0 && idx < Math.min(4, validOpts);
    }

    private void requireApiKey() {
        if (apiKey == null || apiKey.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "ยังไม่ได้ตั้งค่า GEMINI_API_KEY");
        }
    }

    private String generateContentWithRetry(Map<String, Object> requestBody, RoutingTier tier) {
        return generateContentWithRetry(requestBody, requestBody, tier, false);
    }

    private String generateContentWithRetry(Map<String, Object> primaryRequestBody,
            Map<String, Object> fallbackRequestBody, RoutingTier tier, boolean preferFallbackFirst) {
        String preferredUrl = resolveUrlForTier(tier);
        boolean hasFallback = fallbackUrl != null && !fallbackUrl.isBlank();
        Set<String> triedUrls = new HashSet<>();
        boolean lastWasModelError = false;

        for (int attempt = 0; attempt < MAX_CONTENT_ATTEMPTS; attempt++) {
            String targetUrl = resolveRetryAttemptUrl(
                    preferredUrl, hasFallback, preferFallbackFirst, attempt, lastWasModelError, triedUrls);
            triedUrls.add(targetUrl);
            boolean switchedModel = !targetUrl.equals(preferredUrl);
            Map<String, Object> bodyToSend = (switchedModel && fallbackRequestBody != null)
                    ? fallbackRequestBody
                    : primaryRequestBody;

            try {
                return restClient.post()
                        .uri(targetUrl)
                        .header("x-goog-api-key", apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(bodyToSend)
                        .retrieve()
                        .body(String.class);
            } catch (RestClientResponseException e) {
                int status = e.getStatusCode().value();
                lastWasModelError = status == 503 || status == 429 || status == 404;
                String nextUrl = attempt < MAX_CONTENT_ATTEMPTS - 1
                        ? resolveRetryAttemptUrl(
                                preferredUrl, hasFallback, preferFallbackFirst, attempt + 1, lastWasModelError, triedUrls)
                        : targetUrl;
                boolean switchingModel = !nextUrl.equals(targetUrl);
                if ((!isRetryableStatus(status) && !(status == 404 && switchingModel))
                        || attempt == MAX_CONTENT_ATTEMPTS - 1) {
                    System.err.println("Gemini HTTP " + status + " on " + targetUrl + ": " + e.getResponseBodyAsString());
                    throw e;
                }
                long delayMillis = switchingModel ? 250L : retryDelayMillis(attempt, e.getResponseHeaders());
                System.err.println("Gemini returned HTTP " + status + " on " + targetUrl
                        + "; retrying in " + delayMillis + " ms");
                pauseBeforeRetry(delayMillis);
            } catch (ResourceAccessException e) {
                lastWasModelError = false;
                handleRetryableClientError(e, attempt, targetUrl);
            } catch (RestClientException e) {
                // Spring 7 RestClient หุ้ม SocketTimeoutException/IOException ระหว่างอ่าน response header เป็น RestClientException
                if (!isNetworkOrTimeoutError(e)) {
                    throw e;
                }
                lastWasModelError = false;
                handleRetryableClientError(e, attempt, targetUrl);
            }
        }
        throw new ResponseStatusException(
                HttpStatus.BAD_GATEWAY, "Gemini ไม่ตอบกลับหลังจากลองซ้ำแล้ว");
    }

    private String resolveRetryAttemptUrl(String preferredUrl, boolean hasFallback,
            boolean preferFallbackFirst, int attempt, boolean lastWasModelError, Set<String> triedUrls) {
        if (attempt >= 2 && lastWasModelError) {
            for (String emergencyUrl : EMERGENCY_FALLBACK_URLS) {
                if (!triedUrls.contains(emergencyUrl)) {
                    return emergencyUrl;
                }
            }
        }
        return resolveAttemptUrl(preferredUrl, hasFallback, preferFallbackFirst, attempt);
    }

    private String resolveAttemptUrl(String preferredUrl, boolean hasFallback,
            boolean preferFallbackFirst, int attempt) {
        boolean useFallbackModel;
        if (preferFallbackFirst && hasFallback) {
            // หลัง stream โมเดลหลักล้ม/ช้า ให้สลับไปโมเดลสำรองก่อน แล้วสลับกลับมาโมเดลหลักในรอบถัดไปถ้าโมเดลสำรองมีปัญหา
            useFallbackModel = (attempt % 2 == 0);
        } else {
            useFallbackModel = attempt >= FALLBACK_MODEL_FIRST_ATTEMPT && hasFallback;
        }
        return useFallbackModel ? fallbackUrl : preferredUrl;
    }

    private boolean hasFileDataParts(List<Object> contents) {
        if (contents == null) return false;
        for (Object item : contents) {
            if (item instanceof Map<?, ?> entry && entry.get("parts") instanceof List<?> parts) {
                for (Object part : parts) {
                    if (part instanceof Map<?, ?> partMap && partMap.containsKey("fileData")) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private List<Object> stripFileDataParts(List<Object> contents) {
        List<Object> cleaned = new ArrayList<>();
        if (contents == null) return cleaned;
        for (Object item : contents) {
            if (!(item instanceof Map<?, ?> entry)) {
                cleaned.add(item);
                continue;
            }
            Object rawParts = entry.get("parts");
            if (!(rawParts instanceof List<?> partsList)) {
                cleaned.add(item);
                continue;
            }
            List<Object> filteredParts = new ArrayList<>();
            for (Object part : partsList) {
                if (part instanceof Map<?, ?> partMap && partMap.containsKey("fileData")) {
                    continue;
                }
                filteredParts.add(part);
            }
            if (filteredParts.isEmpty()) {
                filteredParts.add(Map.of("text", " "));
            }
            Map<Object, Object> copy = new HashMap<>((Map<Object, Object>) entry);
            copy.put("parts", filteredParts);
            cleaned.add(copy);
        }
        return cleaned;
    }

    private boolean isNetworkOrTimeoutError(Throwable error) {
        return hasCause(error, SocketTimeoutException.class)
                || hasCause(error, HttpTimeoutException.class)
                || hasCause(error, SSLHandshakeException.class)
                || hasCause(error, IOException.class);
    }

    private void handleRetryableClientError(Exception e, int attempt, String targetUrl) {
        if (hasCause(e, SSLHandshakeException.class)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "เชื่อมต่อ Gemini API ผ่าน HTTPS/TLS ไม่สำเร็จ ตรวจสอบ Proxy/VPN, ไฟร์วอลล์ และใบรับรอง SSL ของ Java แล้วลองใหม่",
                    e);
        }
        boolean isTimeout = hasCause(e, SocketTimeoutException.class) || hasCause(e, HttpTimeoutException.class);
        if (attempt == MAX_CONTENT_ATTEMPTS - 1) {
            if (isTimeout) {
                throw new ResponseStatusException(
                        HttpStatus.GATEWAY_TIMEOUT,
                        "AI ตอบสนองช้ากว่าปกติ กรุณากดลองส่งอีกครั้ง",
                        e);
            }
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "เชื่อมต่อ Gemini API ไม่ได้ ตรวจสอบอินเทอร์เน็ตหรือไฟร์วอลล์แล้วลองใหม่",
                    e);
        }
        long delayMillis = Math.min(500L << attempt, 4_000L);
        System.err.println("Gemini " + (isTimeout ? "read timed out" : "network I/O failed")
                + " on " + targetUrl + "; retrying in " + delayMillis + " ms");
        pauseBeforeRetry(delayMillis);
    }

    private String digest(String value) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }

    private record CachedEmbedding(List<Double> vector, long createdAtMillis) {
    }

    private record CachedContext(String name, long expiresAtMillis) {
    }

    public record ChatGenerationResult(String reply, String routingTier, boolean contextCached) {
    }

    private boolean isRetryableStatus(int statusCode) {
        return statusCode == 429 || statusCode == 500 || statusCode == 502
                || statusCode == 503 || statusCode == 504;
    }

    private long retryDelayMillis(int attempt, HttpHeaders headers) {
        if (headers != null) {
            String retryAfter = headers.getFirst(HttpHeaders.RETRY_AFTER);
            if (retryAfter != null) {
                try {
                    return Math.min(Long.parseLong(retryAfter.trim()) * 1_000L, 8_000L);
                } catch (NumberFormatException ignored) {
                    // Retry-After can also be an HTTP date
                }
            }
        }
        long baseDelay = Math.min(1_000L << attempt, 6_000L);
        long jitter = ThreadLocalRandom.current().nextLong(Math.max(1L, baseDelay / 4L));
        return baseDelay + jitter;
    }

    private void pauseBeforeRetry(long delayMillis) {
        try {
            Thread.sleep(delayMillis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "คำขอไปยัง Gemini ถูกขัดจังหวะ กรุณาลองใหม่",
                    interrupted);
        }
    }

    private boolean hasCause(Throwable error, Class<? extends Throwable> causeType) {
        Throwable current = error;
        while (current != null) {
            if (causeType.isInstance(current))
                return true;
            if (current.getCause() == current)
                break;
            current = current.getCause();
        }
        return false;
    }
}
