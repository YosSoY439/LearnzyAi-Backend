package th.ac.mju.itsci.learnzy.service;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequest;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GeminiServiceRetryTest {

    private static final String PRIMARY_URL =
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-primary:generateContent";
    private static final String FALLBACK_URL =
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-fallback-lite:generateContent";
    private static final String CACHE_URL =
            "https://generativelanguage.googleapis.com/v1beta/cachedContents";

    private static final String VALID_GEMINI_JSON = """
            {
              "candidates": [
                {
                  "content": { "parts": [ { "text": "คำตอบจากโมเดลสำรองเรียบร้อยครับ" } ] },
                  "finishReason": "STOP"
                }
              ]
            }
            """;

    @Test
    void askChatbotRetriesAndSwitchesToFallbackWhenReadTimesOutInsideRestClientException() {
        List<String> calledUrls = new ArrayList<>();
        RestClient mockRestClient = restClientFor(uri -> {
            calledUrls.add(uri.toString());
            if (uri.toString().equals(PRIMARY_URL)) {
                // จำลอง Spring 7 SimpleClientHttpResponse.getStatusCode() ที่โยน SocketTimeoutException ระหว่างอ่าน header
                return headerTimeoutResponse();
            }
            return jsonOkResponse(VALID_GEMINI_JSON);
        });

        GeminiService service = createService(mockRestClient, mockRestClient, mock(HttpClient.class));

        List<Object> contents = List.of(
                Map.of("role", "user", "parts", List.of(Map.of("text", "อธิบายกฎการเคลื่อนที่ของนิวตันข้อที่ 2 พร้อมตัวอย่างหน่อย"))));
        GeminiService.ChatGenerationResult result = service.askChatbotRouted(
                "คุณคือผู้ช่วยสอนฟิสิกส์", contents, "อธิบายกฎการเคลื่อนที่ของนิวตันข้อที่ 2 พร้อมตัวอย่างหน่อย");

        assertEquals("คำตอบจากโมเดลสำรองเรียบร้อยครับ", result.reply());
        assertEquals(List.of(PRIMARY_URL, FALLBACK_URL), calledUrls);
    }

    @Test
    void askChatbotReturns504GatewayTimeoutWhenAllAttemptsReadTimeout() {
        RestClient alwaysTimeoutClient = restClientFor(uri -> headerTimeoutResponse());
        GeminiService service = createService(alwaysTimeoutClient, alwaysTimeoutClient, mock(HttpClient.class));

        List<Object> contents = List.of(
                Map.of("role", "user", "parts", List.of(Map.of("text", "อธิบายกฎของนิวตันข้อที่ 3 ให้หน่อย"))));

        ResponseStatusException thrown = assertThrows(ResponseStatusException.class, () ->
                service.askChatbotRouted("คุณคือผู้ช่วยสอนฟิสิกส์", contents, "อธิบายกฎของนิวตันข้อที่ 3 ให้หน่อย"));

        assertEquals(HttpStatus.GATEWAY_TIMEOUT, thrown.getStatusCode());
        assertTrue(thrown.getReason() != null && thrown.getReason().contains("ช้ากว่าปกติ"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void streamChatbotSwitchesDirectlyToFallbackModelAfterPrimaryStreamTimesOut() throws Exception {
        HttpClient mockStreamingClient = mock(HttpClient.class);
        when(mockStreamingClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenThrow(new HttpTimeoutException("request timed out"));

        List<String> calledUrls = new ArrayList<>();
        RestClient mockRestClient = restClientFor(uri -> {
            calledUrls.add(uri.toString());
            return jsonOkResponse(VALID_GEMINI_JSON);
        });

        GeminiService service = createService(mockRestClient, mockRestClient, mockStreamingClient);
        List<String> streamedChunks = new ArrayList<>();
        List<Object> contents = List.of(
                Map.of("role", "user", "parts", List.of(Map.of("text", "ช่วยสรุปเรื่องแรงเสียดทานสถิตและจลน์ให้หน่อย"))));

        GeminiService.ChatGenerationResult result = service.streamChatbotRouted(
                "คุณคือผู้ช่วยสอนฟิสิกส์", contents, "ช่วยสรุปเรื่องแรงเสียดทานสถิตและจลน์ให้หน่อย",
                streamedChunks::add);

        assertEquals("คำตอบจากโมเดลสำรองเรียบร้อยครับ", result.reply());
        assertEquals(List.of("คำตอบจากโมเดลสำรองเรียบร้อยครับ"), streamedChunks);
        // ต้องยิงไป FALLBACK_URL ทันทีโดยไม่ย้อนไปรอ PRIMARY_URL ซ้ำ
        assertEquals(List.of(FALLBACK_URL), calledUrls);
    }

    @Test
    void contextCacheFailureEntersCooldownAndDoesNotBlockSubsequentRequests() {
        AtomicInteger cacheCalls = new AtomicInteger();
        RestClient mockCacheClient = restClientFor(uri -> {
            cacheCalls.incrementAndGet();
            return headerTimeoutResponse();
        });
        RestClient mockChatClient = restClientFor(uri -> jsonOkResponse(VALID_GEMINI_JSON));

        GeminiService service = createService(mockChatClient, mockCacheClient, mock(HttpClient.class));
        String longSystemPrompt = "เนื้อหาบทเรียนฟิสิกส์ ".repeat(300); // > 3800 chars
        List<Object> contents = List.of(
                Map.of("role", "user", "parts", List.of(Map.of("text", "อธิบายแรงลัพธ์และกฎข้อ 1 หน่อย"))));

        service.askChatbotRouted(longSystemPrompt, contents, "อธิบายแรงลัพธ์และกฎข้อ 1 หน่อย");
        service.askChatbotRouted(longSystemPrompt, contents, "อธิบายแรงลัพธ์และกฎข้อ 1 หน่อย");

        // Explicit cachedContents ถูกปิดเพื่อเลี่ยง per-student cache thrashing และพึ่ง Gemini implicit caching แทน
        assertEquals(0, cacheCalls.get());
    }

    @Test
    void askChatbotStripsStaleFileDataAndRetriesWhenGeminiReturns404() {
        List<String> requestBodies = new ArrayList<>();
        ClientHttpRequestFactory factory = (uri, httpMethod) -> new ClientHttpRequest() {
            private final HttpHeaders headers = new HttpHeaders();
            private final Map<String, Object> attributes = new HashMap<>();
            private final ByteArrayOutputStream body = new ByteArrayOutputStream();

            @Override
            public HttpMethod getMethod() {
                return httpMethod;
            }

            @Override
            public URI getURI() {
                return uri;
            }

            @Override
            public Map<String, Object> getAttributes() {
                return attributes;
            }

            @Override
            public HttpHeaders getHeaders() {
                return headers;
            }

            @Override
            public OutputStream getBody() {
                return body;
            }

            @Override
            public ClientHttpResponse execute() {
                String payload = body.toString(StandardCharsets.UTF_8);
                requestBodies.add(payload);
                if (payload.contains("fileData")) {
                    return errorResponse(HttpStatus.NOT_FOUND, "{\"error\":{\"code\":404,\"message\":\"File not found\"}}");
                }
                return jsonOkResponse(VALID_GEMINI_JSON);
            }
        };
        RestClient mockRestClient = RestClient.builder().requestFactory(factory).build();
        GeminiService service = createService(mockRestClient, mockRestClient, mock(HttpClient.class));

        List<Object> contents = List.of(Map.of(
                "role", "user",
                "parts", List.of(
                        Map.of("text", "ช่วยสรุปเนื้อหาสำคัญจากสไลด์ให้หน่อย"),
                        Map.of("fileData", Map.of(
                                "mimeType", "application/pdf",
                                "fileUri", "https://generativelanguage.googleapis.com/v1beta/files/stale-file")))));

        GeminiService.ChatGenerationResult result = service.askChatbotRouted(
                "เนื้อหาที่สกัดจาก PDF ของอาจารย์", contents, "ช่วยสรุปเนื้อหาสำคัญจากสไลด์ให้หน่อย");

        assertEquals("คำตอบจากโมเดลสำรองเรียบร้อยครับ", result.reply());
        assertTrue(requestBodies.stream().anyMatch(b -> b.contains("fileData")));
        assertTrue(requestBodies.get(requestBodies.size() - 1).contains("ช่วยสรุปเนื้อหาสำคัญจากสไลด์ให้หน่อย"));
        assertTrue(!requestBodies.get(requestBodies.size() - 1).contains("fileData"));
    }

    private GeminiService createService(RestClient restClient, RestClient cacheClient, HttpClient streamingClient) {
        GeminiService service = new GeminiService(new ObjectMapper(), restClient, cacheClient, streamingClient);
        ReflectionTestUtils.setField(service, "apiKey", "test-api-key");
        ReflectionTestUtils.setField(service, "apiUrl", PRIMARY_URL);
        ReflectionTestUtils.setField(service, "fallbackUrl", FALLBACK_URL);
        ReflectionTestUtils.setField(service, "complexUrl", PRIMARY_URL);
        ReflectionTestUtils.setField(service, "contextCacheUrl", CACHE_URL);
        return service;
    }

    private RestClient restClientFor(Function<URI, ClientHttpResponse> handler) {
        ClientHttpRequestFactory factory = (uri, httpMethod) -> new ClientHttpRequest() {
            private final HttpHeaders headers = new HttpHeaders();
            private final Map<String, Object> attributes = new HashMap<>();
            private final ByteArrayOutputStream body = new ByteArrayOutputStream();

            @Override
            public HttpMethod getMethod() {
                return httpMethod;
            }

            @Override
            public URI getURI() {
                return uri;
            }

            @Override
            public Map<String, Object> getAttributes() {
                return attributes;
            }

            @Override
            public HttpHeaders getHeaders() {
                return headers;
            }

            @Override
            public OutputStream getBody() {
                return body;
            }

            @Override
            public ClientHttpResponse execute() {
                return handler.apply(uri);
            }
        };
        return RestClient.builder().requestFactory(factory).build();
    }

    private ClientHttpResponse headerTimeoutResponse() {
        return new ClientHttpResponse() {
            @Override
            public HttpStatusCode getStatusCode() throws IOException {
                throw new SocketTimeoutException("Read timed out");
            }

            @Override
            public String getStatusText() throws IOException {
                throw new SocketTimeoutException("Read timed out");
            }

            @Override
            public void close() {
            }

            @Override
            public InputStream getBody() {
                return InputStream.nullInputStream();
            }

            @Override
            public HttpHeaders getHeaders() {
                return new HttpHeaders();
            }
        };
    }

    private ClientHttpResponse errorResponse(HttpStatus status, String json) {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return new ClientHttpResponse() {
            @Override
            public HttpStatusCode getStatusCode() {
                return status;
            }

            @Override
            public String getStatusText() {
                return status.getReasonPhrase();
            }

            @Override
            public void close() {
            }

            @Override
            public InputStream getBody() {
                return new ByteArrayInputStream(bytes);
            }

            @Override
            public HttpHeaders getHeaders() {
                return headers;
            }
        };
    }

    private ClientHttpResponse jsonOkResponse(String json) {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return new ClientHttpResponse() {
            @Override
            public HttpStatusCode getStatusCode() {
                return HttpStatus.OK;
            }

            @Override
            public String getStatusText() {
                return "OK";
            }

            @Override
            public void close() {
            }

            @Override
            public InputStream getBody() {
                return new ByteArrayInputStream(bytes);
            }

            @Override
            public HttpHeaders getHeaders() {
                return headers;
            }
        };
    }
}
