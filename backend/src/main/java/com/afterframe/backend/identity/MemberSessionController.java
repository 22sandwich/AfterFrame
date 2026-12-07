package com.afterframe.backend.identity;

import java.time.Instant;
import java.util.List;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/auth")
@Profile("local-db & !wikidata-import")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class MemberSessionController {
    private final AuthenticationManager authentication;
    private final SessionAuthenticationStrategy sessions;
    private final SecurityContextRepository contexts;
    private final MemberOnboarding onboarding;
    private final MemberProfiles profiles;

    MemberSessionController(AuthenticationManager authentication, SessionAuthenticationStrategy sessions,
                            SecurityContextRepository contexts, MemberOnboarding onboarding, MemberProfiles profiles) {
        this.authentication = authentication;
        this.sessions = sessions;
        this.contexts = contexts;
        this.onboarding = onboarding;
        this.profiles = profiles;
    }

    @GetMapping("/csrf")
    CsrfView csrf(CsrfToken token) {
        return new CsrfView(token.getHeaderName(), token.getToken());
    }

    @PostMapping("/login")
    SessionView login(@RequestBody LoginRequest details, HttpServletRequest request, HttpServletResponse response) {
        if (details.email() == null || details.email().isBlank() || details.email().length() > 254
                || details.password() == null || details.password().length() > 256) {
            throw signInRejected();
        }
        try {
            var result = authentication.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(
                    details.email().strip(), details.password()));
            sessions.onAuthentication(result, request, response);
            var context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(result);
            SecurityContextHolder.setContext(context);
            contexts.saveContext(context, request, response);
            request.getSession(false).setAttribute(AdminConfirmations.SIGNED_IN_AT, Instant.now());
            return session((IdentitySecurity.MemberPrincipal) result.getPrincipal());
        } catch (AuthenticationServiceException exception) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Sign-in is temporarily unavailable.");
        } catch (AuthenticationException exception) {
            throw signInRejected();
        }
    }

    @GetMapping("/session")
    SessionView session(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal principal) {
        return new SessionView(principal.id(), principal.getUsername(), principal.role(), onboarding.pending(principal.id()),
                profiles.read(principal.id()));
    }

    @PutMapping("/onboarding")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void completeOnboarding(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal principal,
                            @RequestBody OnboardingRequest request) {
        onboarding.complete(principal.id(), request.selections());
    }

    private static ResponseStatusException signInRejected() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "The email or password is incorrect.");
    }

    record SessionView(long id, String email, String role, boolean onboardingPending, MemberProfile profile) {}
    record OnboardingRequest(List<MemberOnboarding.Selection> selections) {}
    record CsrfView(String headerName, String token) {}

    record LoginRequest(String email, String password) {
        @Override
        public String toString() {
            return "LoginRequest";
        }
    }
}
