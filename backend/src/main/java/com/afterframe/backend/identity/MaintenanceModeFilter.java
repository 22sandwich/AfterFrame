package com.afterframe.backend.identity;

import java.io.IOException;
import java.util.Map;
import java.util.Set;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.dao.DataAccessException;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

final class MaintenanceModeFilter extends OncePerRequestFilter {
    private static final Set<String> READ_METHODS = Set.of("GET", "HEAD", "OPTIONS");
    private static final PathPatternRequestMatcher MEMBERS = PathPatternRequestMatcher.withDefaults().matcher("/api/me/**");
    private static final PathPatternRequestMatcher ONBOARDING = PathPatternRequestMatcher.withDefaults().matcher("/api/auth/onboarding");
    private final SiteSettings settings;
    private final JsonMapper json;

    MaintenanceModeFilter(SiteSettings settings, JsonMapper json) {
        this.settings = settings;
        this.json = json;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return READ_METHODS.contains(request.getMethod()) || !(MEMBERS.matches(request) || ONBOARDING.matches(request));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        boolean maintenance;
        try {
            maintenance = settings.maintenanceMode();
        } catch (DataAccessException unavailable) {
            unavailable(response, "Site settings are temporarily unavailable. Try again later.");
            return;
        }
        if (maintenance) {
            unavailable(response, "AfterFrame is in maintenance mode. Changes and natural-language requests are paused.");
            return;
        }
        chain.doFilter(request, response);
    }

    private void unavailable(HttpServletResponse response, String detail) throws IOException {
        response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
        response.setContentType("application/problem+json");
        response.setHeader("Cache-Control", "no-store");
        json.writeValue(response.getOutputStream(), Map.of("status", 503, "detail", detail));
    }
}
