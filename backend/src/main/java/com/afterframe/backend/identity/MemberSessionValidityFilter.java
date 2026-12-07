package com.afterframe.backend.identity;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.web.filter.OncePerRequestFilter;

final class MemberSessionValidityFilter extends OncePerRequestFilter {
    private final JdbcClient jdbc;
    private final SecurityContextLogoutHandler logout = new SecurityContextLogoutHandler();

    MemberSessionValidityFilter(JdbcClient jdbc, SecurityContextRepository contexts) {
        this.jdbc = jdbc;
        logout.setSecurityContextRepository(contexts);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof IdentitySecurity.MemberPrincipal member) {
            boolean current;
            try {
                current = jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM users
                            WHERE id = :id AND credential_version = :version
                              AND role = :role AND status = 'ACTIVE')
                        """).param("id", member.id()).param("version", member.credentialVersion())
                        .param("role", member.role())
                        .query(Boolean.class).single();
            } catch (DataAccessException exception) {
                response.sendError(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
                return;
            }
            if (!current) {
                logout.logout(request, response, authentication);
            }
        }
        chain.doFilter(request, response);
    }
}
