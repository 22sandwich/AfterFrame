package com.afterframe.backend.identity;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OpenAiRecommendationInterpreterTest {
    @Test
    @Timeout(15)
    void stalledProviderReturnsARecoverableErrorWithoutRetrying() throws IOException {
        var calls = new AtomicInteger();
        var releaseResponse = new CountDownLatch(1);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                calls.incrementAndGet();
                releaseResponse.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        try {
            String origin = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
            var interpreter = new OpenAiRecommendationInterpreter("fixture-key", origin);
            var result = interpreter.interpret("Recommend unwatched films within 120 minutes.");

            assertEquals(OpenAiUsage.Outcome.TIMEOUT, result.outcome());
            assertNull(result.inputTokens());
            assertEquals(1, calls.get());
        } finally {
            releaseResponse.countDown();
            server.stop(0);
        }
    }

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
                int status = call == 8 ? 429 : 200;
                String content = switch (call) {
                    case 1 -> "{\"runtimeMinutes\":120,\"boundaryPhrase\":\"within\"}";
                    case 2 -> "{\"runtimeMinutes\":90,\"boundaryPhrase\":\"以内\"}";
                    case 3 -> "{\"runtimeMinutes\":90,\"boundaryPhrase\":\"少于\"}";
                    case 4 -> "{\"runtimeMinutes\":90.5,\"boundaryPhrase\":\"under\"}";
                    case 5 -> "{\"runtimeMinutes\":null,\"boundaryPhrase\":null}";
                    case 6 -> "{\"runtimeMinutes\":90,\"boundaryPhrase\":\"under\"}";
                    default -> "{\"runtimeMinutes\":-5,\"boundaryPhrase\":\"within\"}";
                };
                String reply = status == 429 ? "{\"error\":{\"message\":\"test quota\"}}" : """
                        {"id":"fixture","object":"chat.completion","created":1,"model":"gpt-6-luna",
                         "choices":[{"index":0,"message":{"role":"assistant","content":%s},"finish_reason":"stop"}]%s}
                        """.formatted(json.writeValueAsString(content), call == 1
                                ? """
                                ,"usage":{"prompt_tokens":165,"completion_tokens":22,"total_tokens":187}
                                """ : "");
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
            var result = interpreter.interpret(prompt);
            assertEquals(120, result.runtime());
            assertEquals(OpenAiUsage.Outcome.SUCCEEDED, result.outcome());
            assertEquals(165, result.inputTokens());
            assertEquals(22, result.outputTokens());
            var sent = json.readTree(request.get());
            assertEquals("gpt-6-luna", sent.path("model").stringValue());
            assertEquals(128, sent.path("max_completion_tokens").intValue());
            assertFalse(sent.path("store").booleanValue());
            assertEquals("none", sent.path("reasoning_effort").stringValue());
            assertEquals(2, sent.path("messages").size());
            assertTrue(sent.path("messages").get(1).path("content").toString().contains(prompt));
            assertTrue(sent.path("response_format").path("json_schema").path("strict").booleanValue());
            assertFalse(sent.has("tools"));
            assertEquals(90, interpreter.interpret("我想看一部没看过的电影，一个半小时以内。").runtime());
            assertEquals(89, interpreter.interpret("推荐一部少于一个半小时的未看电影").runtime());
            assertEquals(90, interpreter.interpret("Find a film under 90.5 minutes").runtime());
            var unsupported = interpreter.interpret("Only comedies");
            assertEquals(OpenAiUsage.Outcome.UNSUPPORTED, unsupported.outcome());
            assertNull(unsupported.inputTokens());
            assertEquals(OpenAiUsage.Outcome.INVALID_REPLY,
                    interpreter.interpret("找一部一个半小时以内的电影").outcome());
            assertEquals(OpenAiUsage.Outcome.INVALID_REPLY, interpreter.interpret(prompt).outcome());
            assertEquals(OpenAiUsage.Outcome.PROVIDER_REJECTED, interpreter.interpret(prompt).outcome());
            assertEquals(8, calls.get());
        } finally {
            server.stop(0);
        }
    }
}
