package com.afterframe.backend.identity;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.authentication.session.CompositeSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class IdentitySecurity {
    private static final String[] PUBLIC_READS = {"/actuator/health", "/api/movies", "/api/movies/browse", "/api/movies/{id}",
        "/api/movies/{id}/series", "/api/site/status", "/api/directors/{id}/movies", "/api/directors/{id}/portrait", "/api/directors/{id}/portrait/{assetId}"};

    @Bean
    @Profile("local-db & !wikidata-import")
    SecurityFilterChain memberFilterChain(HttpSecurity http, JdbcClient jdbc, HttpSessionSecurityContextRepository contexts,
                                          HttpSessionCsrfTokenRepository csrf, SiteSettings settings, JsonMapper json,
                                          @Value("${afterframe.auth.rate-limit.enabled:true}") boolean rateLimitEnabled,
                                          @Value("${afterframe.auth.rate-limit.window:PT1M}") String rateLimitWindow,
                                          @Value("${afterframe.auth.rate-limit.login-max-requests:10}") int loginMaxRequests,
                                          @Value("${afterframe.auth.rate-limit.email-max-requests:5}") int emailMaxRequests,
                                          @Value("${afterframe.auth.rate-limit.confirm-max-requests:10}") int confirmMaxRequests,
                                          @Value("${afterframe.auth.rate-limit.trust-forwarded-for:false}") boolean trustForwardedFor)
            throws Exception {
        var authRateLimit = new AuthRateLimitFilter(rateLimitEnabled, Duration.parse(rateLimitWindow),
                loginMaxRequests, emailMaxRequests, confirmMaxRequests, trustForwardedFor, json, Clock.systemUTC());
        return http
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, PUBLIC_READS).permitAll()
                        .requestMatchers(HttpMethod.HEAD, PUBLIC_READS).permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/auth/csrf").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/auth/login", "/api/auth/register",
                                "/api/auth/register/verify-email", "/api/auth/logout",
                                "/api/auth/password-reset/request", "/api/auth/password-reset/confirm").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/auth/session").authenticated()
                        .requestMatchers(HttpMethod.PUT, "/api/auth/onboarding").authenticated()
                        .requestMatchers("/api/me/profile", "/api/me/profile/avatar", "/api/me/profile/locale").authenticated()
                        .requestMatchers("/api/me/movies", "/api/me/movies/statuses", "/api/me/movies/{movieId}",
                                "/api/me/movies/{movieId}/series-progress", "/api/me/seasons/{seasonId}").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/me/movies/{movieId}/journal").authenticated()
                        .requestMatchers(HttpMethod.PUT, "/api/me/movies/{movieId}/rating",
                                "/api/me/movies/{movieId}/note").authenticated()
                        .requestMatchers(HttpMethod.DELETE, "/api/me/movies/{movieId}/rating",
                                "/api/me/movies/{movieId}/note").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/me/directors/{id}/movies",
                                "/api/me/director-affinity",
                                "/api/me/friends",
                                "/api/me/friends/search",
                                "/api/me/friends/{friendId}/match",
                                "/api/me/friends/{friendId}/match/preview",
                                "/api/me/friends/{friendId}/compatibility",
                                "/api/me/invitations",
                                "/api/me/collections",
                                "/api/me/collections/{id}",
                                "/api/me/movies/{movieId}/collections",
                                "/api/me/cinematic-dna",
                                "/api/me/taste-grids",
                                "/api/me/taste-grids/{id}",
                                "/api/me/movies/{movieId}/friend-ratings",
                                "/api/members/{id}",
                                "/api/members/{id}/avatar").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/me/friends/requests",
                                "/api/me/friends/requests/{otherUserId}/accept",
                                "/api/me/friends/requests/{otherUserId}/decline",
                                "/api/me/friends/{friendId}/match",
                                "/api/me/invitations",
                                "/api/me/invitations/{id}/revoke",
                                "/api/me/collections",
                                "/api/me/collections/{id}/items",
                                "/api/me/cinematic-dna/refresh",
                                "/api/me/taste-grids").authenticated()
                        .requestMatchers(HttpMethod.DELETE, "/api/me/friends/requests/{otherUserId}",
                                "/api/me/friends/{otherUserId}",
                                "/api/me/collections/{id}",
                                "/api/me/collections/{id}/leave",
                                "/api/me/collections/{id}/items/{movieId}",
                                "/api/me/collections/{id}/members/{userId}",
                                "/api/me/taste-grids/{id}").authenticated()
                        .requestMatchers(HttpMethod.PUT, "/api/me/director-affinity/preferences",
                                "/api/me/friends/sharing",
                                "/api/me/friends/{friendId}/match/consent",
                                "/api/me/collections/{id}",
                                "/api/me/collections/{id}/items/order",
                                "/api/me/collections/{id}/members",
                                "/api/me/cinematic-dna/settings",
                                "/api/me/taste-grids/{id}").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/me/recommendations/candidates",
                                "/api/me/recommendations/curated",
                                "/api/me/recommendations/interpret").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/me/recommendations/interpret",
                                "/api/me/recommendations/ask",
                                "/api/me/recommendations/curated/refresh").authenticated()
                        .requestMatchers("/api/admin", "/api/admin/**").hasRole("ADMIN")
                        .anyRequest().denyAll())
                .exceptionHandling(errors -> errors.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .requestCache(AbstractHttpConfigurer::disable)
                .securityContext(security -> security.securityContextRepository(contexts))
                .addFilterBefore(authRateLimit, CsrfFilter.class)
                .addFilterAfter(new MemberSessionValidityFilter(jdbc, contexts), SecurityContextHolderFilter.class)
                .addFilterAfter(new MaintenanceModeFilter(settings, json), AuthorizationFilter.class)
                .csrf(protection -> protection.csrfTokenRepository(csrf))
                .logout(logout -> logout.logoutUrl("/api/auth/logout").deleteCookies("AFSESSION")
                        .logoutSuccessHandler(new HttpStatusReturningLogoutSuccessHandler(HttpStatus.NO_CONTENT)))
                .build();
    }

    @Bean
    @Profile("!local-db | wikidata-import")
    SecurityFilterChain standaloneFilterChain(HttpSecurity http) throws Exception {
        return http.authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/admin", "/api/admin/**").denyAll()
                        .anyRequest().permitAll())
                .requestCache(AbstractHttpConfigurer::disable)
                .csrf(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .build();
    }

    @Bean
    @Profile("local-db & !wikidata-import")
    HttpSessionSecurityContextRepository memberSecurityContexts() {
        var repository = new HttpSessionSecurityContextRepository();
        repository.setDisableUrlRewriting(true);
        return repository;
    }

    @Bean
    @Profile("local-db & !wikidata-import")
    HttpSessionCsrfTokenRepository memberCsrfTokens() {
        return new HttpSessionCsrfTokenRepository();
    }

    @Bean
    @Profile("local-db & !wikidata-import")
    SessionAuthenticationStrategy memberSessionAuthentication(HttpSessionCsrfTokenRepository csrf) {
        return new CompositeSessionAuthenticationStrategy(List.of(
                new ChangeSessionIdAuthenticationStrategy(), new CsrfAuthenticationStrategy(csrf)));
    }

    @Bean
    @Profile("local-db & !wikidata-import")
    AuthenticationManager memberAuthentication(JdbcClient jdbc, PasswordEncoder passwords) {
        var provider = new DaoAuthenticationProvider(email -> jdbc.sql("""
                SELECT id, email, password_hash, role, status, credential_version
                FROM users WHERE lower(email) = lower(:email)
                """).param("email", email)
                .query((row, index) -> new MemberPrincipal(row.getLong("id"), row.getString("email"),
                        row.getString("password_hash"), row.getString("role"), "ACTIVE".equals(row.getString("status")),
                        row.getLong("credential_version")))
                .optional().orElseThrow(() -> new UsernameNotFoundException("Account not found.")));
        provider.setPasswordEncoder(passwords);
        provider.setUserDetailsPasswordService((user, newPassword) -> {
            MemberPrincipal principal = (MemberPrincipal) user;
            jdbc.sql("UPDATE users SET password_hash = :hash WHERE id = :id")
                    .param("hash", newPassword).param("id", principal.id()).update();
            return new MemberPrincipal(principal.id(), principal.getUsername(), newPassword,
                    principal.role(), principal.isEnabled(), principal.credentialVersion());
        });
        return new ProviderManager(provider);
    }

    static final class MemberPrincipal extends User {
        private final long id;
        private final String role;
        private final long credentialVersion;

        MemberPrincipal(long id, String email, String hash, String role, boolean active, long credentialVersion) {
            super(email, hash, active, true, true, true, List.of(new SimpleGrantedAuthority("ROLE_" + role)));
            this.id = id;
            this.role = role;
            this.credentialVersion = credentialVersion;
        }

        long id() {
            return id;
        }

        String role() {
            return role;
        }

        long credentialVersion() {
            return credentialVersion;
        }
    }
}
