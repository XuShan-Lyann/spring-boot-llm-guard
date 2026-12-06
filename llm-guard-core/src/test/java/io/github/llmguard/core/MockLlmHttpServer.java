package io.github.llmguard.core;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Lightweight JDK {@link HttpServer}-based OpenAI mock server for offline tests.
 */
public final class MockLlmHttpServer implements AutoCloseable {

    @FunctionalInterface
    public interface Handler {
        Response handle(RecordedRequest request) throws Exception;
    }

    public record RecordedRequest(String path, String authorization, String body, int callNumber) {}

    public record Response(int status, String body, long delayMs) {
        public static Response json(int status, String body) {
            return new Response(status, body, 0L);
        }

        public static Response delayed(int status, String body, long delayMs) {
            return new Response(status, body, delayMs);
        }
    }

    private final HttpServer server;
    private final AtomicInteger callCount = new AtomicInteger();
    private final List<RecordedRequest> requests = new CopyOnWriteArrayList<>();

    private MockLlmHttpServer(HttpServer server) {
        this.server = server;
    }

    public static MockLlmHttpServer start(Handler handler) throws IOException {
        HttpServer httpServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        httpServer.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        MockLlmHttpServer wrapper = new MockLlmHttpServer(httpServer);
        httpServer.createContext("/", exchange -> wrapper.dispatch(exchange, handler));
        httpServer.start();
        return wrapper;
    }

    private void dispatch(HttpExchange exchange, Handler handler) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        String auth = exchange.getRequestHeaders().getFirst("Authorization");
        int count = callCount.incrementAndGet();
        RecordedRequest recorded = new RecordedRequest(exchange.getRequestURI().getPath(), auth, body, count);
        requests.add(recorded);

        Response response;
        try {
            response = handler.handle(recorded);
        } catch (Exception ex) {
            response = Response.json(500, "{\"error\":\"" + ex.getMessage() + "\"}");
        }
        if (response.delayMs() > 0) {
            try {
                Thread.sleep(response.delayMs());
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
        }
        byte[] bytes = response.body().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(response.status(), bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
    }

    public int callCount() {
        return callCount.get();
    }

    public List<RecordedRequest> requests() {
        return List.copyOf(requests);
    }

    @Override
    public void close() {
        server.stop(0);
    }

    public static String openAiPayload(String model, String content, int promptTokens, int completionTokens) {
        int total = promptTokens + completionTokens;
        return """
                {
                  "id": "chatcmpl-test",
                  "model": "%s",
                  "choices": [{"index": 0, "message": {"role": "assistant", "content": %s}}],
                  "usage": {"prompt_tokens": %d, "completion_tokens": %d, "total_tokens": %d}
                }
                """.formatted(model, jsonQuote(content), promptTokens, completionTokens, total);
    }

    public static String openAiPayloadWithoutUsage(String model, String content) {
        return """
                {
                  "id": "chatcmpl-test",
                  "model": "%s",
                  "choices": [{"index": 0, "message": {"role": "assistant", "content": %s}}]
                }
                """.formatted(model, jsonQuote(content));
    }

    private static String jsonQuote(String s) {
        if (s == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> sb.append(c);
            }
        }
        sb.append('"');
        return sb.toString();
    }
}
