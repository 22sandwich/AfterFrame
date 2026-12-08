package com.afterframe.backend.identity;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthRateLimitFilterTest {
    private static final JsonMapper json = JsonMapper.builder().build();

    @Test
    void enforcesPerBucketLimitsAndResetsAfterWindow() throws Exception {
        var now = new AtomicReference<>(Instant.parse("2026-12-09T00:00:00Z"));
        var filter = new AuthRateLimitFilter(true, Duration.ofSeconds(60), 2, 2, 2, false, json, mutableClock(now));

        assertEquals(200, run(filter, "POST", "/api/auth/login", "203.0.113.10", null).status());
        assertEquals(200, run(filter, "POST", "/api/auth/login", "203.0.113.10", null).status());

        var blocked = run(filter, "POST", "/api/auth/login", "203.0.113.10", null);
        assertEquals(429, blocked.status());
        assertEquals("60", blocked.headers().get("Retry-After"));
        assertTrue(blocked.headers().get("Cache-Control").contains("no-store"));
        assertTrue(blocked.contentType().startsWith("application/problem+json"));
        assertEquals(429, json.readTree(blocked.body()).path("status").intValue());

        // Email bucket is independent from login bucket and shared between verify-email and password-reset request.
        assertEquals(200, run(filter, "POST", "/api/auth/register/verify-email", "203.0.113.10", null).status());
        assertEquals(200, run(filter, "POST", "/api/auth/password-reset/request", "203.0.113.10", null).status());
        assertEquals(429, run(filter, "POST", "/api/auth/password-reset/request", "203.0.113.10", null).status());

        // Confirm bucket is shared between register and password-reset confirm.
        assertEquals(200, run(filter, "POST", "/api/auth/register", "203.0.113.10", null).status());
        assertEquals(200, run(filter, "POST", "/api/auth/password-reset/confirm", "203.0.113.10", null).status());
        assertEquals(429, run(filter, "POST", "/api/auth/register", "203.0.113.10", null).status());

        // Advancing past the 60-second window restores access.
        now.set(now.get().plusSeconds(61));
        assertEquals(200, run(filter, "POST", "/api/auth/login", "203.0.113.10", null).status());
    }

    @Test
    void isolatesClientsAndHonorsForwardedForOnlyWhenTrusted() throws Exception {
        var now = new AtomicReference<>(Instant.parse("2026-12-09T00:00:00Z"));

        var untrusted = new AuthRateLimitFilter(true, Duration.ofSeconds(60), 1, 1, 1, false, json, mutableClock(now));
        assertEquals(200, run(untrusted, "POST", "/api/auth/login", "198.51.100.1", "192.0.2.1").status());
        // Spoofed X-Forwarded-For does not bypass remoteAddr when trustForwardedFor is false.
        assertEquals(429, run(untrusted, "POST", "/api/auth/login", "198.51.100.1", "192.0.2.2").status());
        // A distinct remoteAddr has its own bucket.
        assertEquals(200, run(untrusted, "POST", "/api/auth/login", "198.51.100.2", null).status());

        var trusted = new AuthRateLimitFilter(true, Duration.ofSeconds(60), 1, 1, 1, true, json, mutableClock(now));
        assertEquals(200, run(trusted, "POST", "/api/auth/login", "10.0.0.5", "192.0.2.10, 10.0.0.1").status());
        assertEquals(429, run(trusted, "POST", "/api/auth/login", "10.0.0.5", "192.0.2.10, 10.0.0.1").status());
        assertEquals(200, run(trusted, "POST", "/api/auth/login", "10.0.0.5", "192.0.2.11, 10.0.0.1").status());
    }

    @Test
    void doesNotThrottleCatalogReadsCsrfLogoutOrWhenDisabled() throws Exception {
        var now = new AtomicReference<>(Instant.parse("2026-12-09T00:00:00Z"));
        var filter = new AuthRateLimitFilter(true, Duration.ofSeconds(60), 1, 1, 1, false, json, mutableClock(now));
        assertEquals(200, run(filter, "POST", "/api/auth/login", "203.0.113.5", null).status());
        assertEquals(429, run(filter, "POST", "/api/auth/login", "203.0.113.5", null).status());

        assertEquals(200, run(filter, "GET", "/api/movies/browse", "203.0.113.5", null).status());
        assertEquals(200, run(filter, "GET", "/api/auth/csrf", "203.0.113.5", null).status());
        assertEquals(200, run(filter, "POST", "/api/auth/logout", "203.0.113.5", null).status());

        var disabled = new AuthRateLimitFilter(false, Duration.ofSeconds(60), 1, 1, 1, false, json, mutableClock(now));
        assertEquals(200, run(disabled, "POST", "/api/auth/login", "203.0.113.5", null).status());
        assertEquals(200, run(disabled, "POST", "/api/auth/login", "203.0.113.5", null).status());
    }

    private static Result run(AuthRateLimitFilter filter, String method, String path,
                              String remoteAddr, String forwardedFor) throws Exception {
        var attributes = new HashMap<String, Object>();
        var request = (HttpServletRequest) Proxy.newProxyInstance(
                HttpServletRequest.class.getClassLoader(),
                new Class<?>[] { HttpServletRequest.class },
                (proxy, m, args) -> switch (m.getName()) {
                    case "getMethod" -> method;
                    case "getRequestURI" -> path;
                    case "getRemoteAddr" -> remoteAddr;
                    case "getHeader" -> "X-Forwarded-For".equalsIgnoreCase((String) args[0]) ? forwardedFor : null;
                    case "getAttribute" -> attributes.get(args[0]);
                    case "setAttribute" -> { attributes.put((String) args[0], args[1]); yield null; }
                    case "removeAttribute" -> { attributes.remove(args[0]); yield null; }
                    default -> m.getReturnType() == boolean.class ? false : null;
                });
        var status = new AtomicInteger(200);
        var headers = new HashMap<String, String>();
        var contentType = new AtomicReference<>("");
        var body = new StringWriter();
        var writer = new PrintWriter(body);
        var response = (HttpServletResponse) Proxy.newProxyInstance(
                HttpServletResponse.class.getClassLoader(),
                new Class<?>[] { HttpServletResponse.class },
                (proxy, m, args) -> switch (m.getName()) {
                    case "setStatus" -> { status.set((int) args[0]); yield null; }
                    case "setHeader" -> { headers.put((String) args[0], (String) args[1]); yield null; }
                    case "setContentType" -> { contentType.set((String) args[0]); yield null; }
                    case "setCharacterEncoding" -> null;
                    case "getWriter" -> writer;
                    default -> m.getReturnType() == boolean.class ? false : null;
                });
        FilterChain chain = (req, res) -> {};
        filter.doFilter(request, response, chain);
        writer.flush();
        return new Result(status.get(), headers, contentType.get(), body.toString());
    }

    private record Result(int status, Map<String, String> headers, String contentType, String body) {}

    private static Clock mutableClock(AtomicReference<Instant> ref) {
        return new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return ref.get();
            }
        };
    }
}
