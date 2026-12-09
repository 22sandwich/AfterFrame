package com.afterframe.backend.catalog;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Captures the client's preferred UI locale (en, es-MX, zh-CN) for the duration of an HTTP request
 * so catalog queries can localize film titles automatically without duplicating parameters across controllers.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class RequestLocaleContext extends OncePerRequestFilter {
    public static final String HEADER_NAME = "X-AfterFrame-Locale";
    private static final ThreadLocal<String> CURRENT = new ThreadLocal<>();

    public static String current() {
        String locale = CURRENT.get();
        return locale == null ? "en" : locale;
    }

    public static String normalize(String raw) {
        if (raw == null || raw.isBlank()) return "en";
        String lower = raw.strip().toLowerCase(java.util.Locale.ROOT);
        if (lower.equals("es") || lower.startsWith("es-")) return "es-MX";
        if (lower.equals("zh") || lower.startsWith("zh-")) return "zh-CN";
        return "en";
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String raw = request.getHeader(HEADER_NAME);
        if (raw == null || raw.isBlank()) {
            raw = request.getParameter("locale");
        }
        CURRENT.set(normalize(raw));
        try {
            chain.doFilter(request, response);
        } finally {
            CURRENT.remove();
        }
    }
}
