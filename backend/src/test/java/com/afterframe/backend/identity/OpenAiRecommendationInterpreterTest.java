package com.afterframe.backend.identity;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OpenAiRecommendationInterpreterTest {
    @Test
    void sendsOnlyThePromptAndHandlesStructuredResponsesAndProviderErrors() throws IOException {
        var json = JsonMapper.builder().build();
        var request = new AtomicReference<String>();
        var calls = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                request.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                int call = calls.incrementAndGet();
                int status = call == 4 ? 429 : 200;
                String content = switch (call) {
                    case 1 -> "{\"maxRuntimeMinutes\":120}";
                    case 2 -> "{\"maxRuntimeMinutes\":null}";
                    default -> "{\"maxRuntimeMinutes\":-5}";
                };
                String reply = status == 429 ? "{\"error\":{\"message\":\"test quota\"}}" : """
                        {"id":"fixture","object":"chat.completion","created":1,"model":"gpt-6-luna",
                         "choices":[{"index":0,"message":{"role":"assistant","content":%s},"finish_reason":"stop"}]}
                        """.formatted(json.writeValueAsString(content));
                byte[] bytes = reply.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        try {
            String origin = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
            var interpreter = new OpenAiRecommendationInterpreter("fixture-key", origin);
            String prompt = "Can we watch an unwatched film within two hours?";
            assertEquals(120, interpreter.interpret(prompt));
            var sent = json.readTree(request.get());
            assertEquals("gpt-6-luna", sent.path("model").stringValue());
            assertEquals(128, sent.path("max_completion_tokens").intValue());
            assertFalse(sent.path("store").booleanValue());
            assertEquals("none", sent.path("reasoning_effort").stringValue());
            assertEquals(2, sent.path("messages").size());
            assertTrue(sent.path("messages").get(1).path("content").toString().contains(prompt));
            assertTrue(sent.path("response_format").path("json_schema").path("strict").booleanValue());
            assertFalse(sent.has("tools"));
            assertNull(interpreter.interpret("Only comedies"));
            assertEquals(HttpStatus.BAD_GATEWAY,
                    assertThrows(ResponseStatusException.class, () -> interpreter.interpret(prompt)).getStatusCode());
            assertEquals(HttpStatus.BAD_GATEWAY,
                    assertThrows(ResponseStatusException.class, () -> interpreter.interpret(prompt)).getStatusCode());
            assertEquals(4, calls.get());
        } finally {
            server.stop(0);
        }
    }
}
