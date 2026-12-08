package com.afterframe.backend.identity;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

class AuthRateLimitFilter extends OncePerRequestFilter {
    private static final int MAX_TRACKED_KEYS = 10_000;
    private static final String DETAIL = "Too many authentication attempts. Try again shortly.";

    private final boolean enabled;
    private final Duration window;
    private final int loginMaxRequests;
    private final int emailMaxRequests;
    private final int confirmMaxRequests;
    private final boolean trustForwardedFor;
    private final JsonMapper json;
    private final Clock clock;
    private final ConcurrentHashMap<String, Deque<Instant>> buckets = new ConcurrentHashMap<>();

    AuthRateLimitFilter(boolean enabled, Duration window, int loginMaxRequests, int emailMaxRequests,
                        int confirmMaxRequests, boolean trustForwardedFor, JsonMapper json, Clock clock) {
        if (window == null || window.isZero() || window.isNegative()) {
            throw new IllegalArgumentException("Auth rate-limit window must be positive.");
        }
        if (loginMaxRequests < 1 || emailMaxRequests < 1 || confirmMaxRequests < 1) {
            throw new IllegalArgumentException("Auth rate-limit thresholds must be positive.");
        }
        this.enabled = enabled;
        this.window = window;
        this.loginMaxRequests = loginMaxRequests;
        this.emailMaxRequests = emailMaxRequests;
        this.confirmMaxRequests = confirmMaxRequests;
        this.trustForwardedFor = trustForwardedFor;
        this.json = json;
        this.clock = clock;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!enabled || !HttpMethod.POST.matches(request.getMethod())) {
            chain.doFilter(request, response);
            return;
        }
        Rule rule = matchRule(request.getRequestURI());
        if (rule == null) {
            chain.doFilter(request, response);
            return;
        }
        Instant now = clock.instant();
        Instant cutoff = now.minus(window);
        if (buckets.size() > MAX_TRACKED_KEYS) {
            prune(cutoff);
        }
        String key = rule.bucket() + ":" + clientAddress(request);
        Deque<Instant> timestamps = buckets.computeIfAbsent(key, ignored -> new ArrayDeque<>());
        long retryAfterSeconds = 0;
        synchronized (timestamps) {
            while (!timestamps.isEmpty() && !timestamps.peekFirst().isAfter(cutoff)) {
                timestamps.removeFirst();
            }
            if (timestamps.size() >= rule.maxRequests()) {
                Duration remaining = Duration.between(now, timestamps.peekFirst().plus(window));
                retryAfterSeconds = Math.max(1L, (remaining.toMillis() + 999L) / 1000L);
            } else {
                timestamps.addLast(now);
            }
        }
        if (retryAfterSeconds > 0) {
            writeTooManyRequests(response, retryAfterSeconds);
            return;
        }
        chain.doFilter(request, response);
    }

    private Rule matchRule(String path) {
        if (path == null) return null;
        return switch (path) {
            case "/api/auth/login" -> new Rule("login", loginMaxRequests);
            case "/api/auth/register/verify-email", "/api/auth/password-reset/request" -> new Rule("email", emailMaxRequests);
            case "/api/auth/register", "/api/auth/password-reset/confirm" -> new Rule("confirm", confirmMaxRequests);
            default -> null;
        };
    }

    private String clientAddress(HttpServletRequest request) {
        if (trustForwardedFor) {
            String forwarded = request.getHeader("X-Forwarded-For");
            if (forwarded != null) {
                int comma = forwarded.indexOf(',');
                String first = (comma >= 0 ? forwarded.substring(0, comma) : forwarded).strip();
                if (!first.isEmpty()) {
                    return first.length() > 64 ? first.substring(0, 64) : first;
                }
            }
        }
        String remote = request.getRemoteAddr();
        return remote == null || remote.isBlank() ? "unknown" : remote;
    }

    private void prune(Instant cutoff) {
        buckets.entrySet().removeIf(entry -> {
            Deque<Instant> deque = entry.getValue();
            synchronized (deque) {
                while (!deque.isEmpty() && !deque.peekFirst().isAfter(cutoff)) {
                    deque.removeFirst();
                }
                return deque.isEmpty();
            }
        });
    }

    private void writeTooManyRequests(HttpServletResponse response, long retryAfterSeconds) throws IOException {
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds));
        response.setHeader(HttpHeaders.CACHE_CONTROL, CacheControl.noStore().getHeaderValue());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        json.writeValue(response.getWriter(), Map.of(
                "type", "about:blank",
                "title", HttpStatus.TOO_MANY_REQUESTS.getReasonPhrase(),
                "status", HttpStatus.TOO_MANY_REQUESTS.value(),
                "detail", DETAIL));
    }

    private record Rule(String bucket, int maxRequests) {}
}
