package com.afterframe.backend.identity;

import java.net.URI;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/auth/password-reset")
@Profile("local-db & !wikidata-import")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(name = "afterframe.password-reset.enabled", havingValue = "true")
class PasswordRecoveryController {
    private static final Logger log = LoggerFactory.getLogger(PasswordRecoveryController.class);
    private final PasswordRecovery recovery;
    private final AccountMailDelivery mail;
    private final ExecutorService executor;
    private final String senderAddress;
    private final URI frontendOrigin;

    PasswordRecoveryController(PasswordRecovery recovery, AccountMailDelivery mail,
                               @Qualifier("passwordResetMailExecutor") ExecutorService executor,
                               @Value("${afterframe.password-reset.from:${afterframe.registration.from:}}") String sender,
                               @Value("${afterframe.password-reset.frontend-origin:http://127.0.0.1:5173}") String origin) {
        this.recovery = recovery;
        this.mail = mail;
        this.executor = executor;
        this.senderAddress = IdentityInput.email(sender);
        this.frontendOrigin = validateOrigin(origin);
    }

    @PostMapping("/request")
    ResponseEntity<Void> request(@RequestBody RequestBodyEmail request) {
        String email = IdentityInput.email(request.email());
        try {
            executor.execute(() -> deliver(email));
        } catch (RejectedExecutionException exception) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Password reset is busy. Try again later.");
        }
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/confirm")
    ResponseEntity<Void> confirm(@RequestBody ResetRequest request) {
        try {
            recovery.reset(request.token(), IdentityInput.newPassword(request.password()));
        } catch (PasswordRecovery.InvalidResetToken exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The password reset link is invalid or expired.");
        }
        return ResponseEntity.noContent().build();
    }

    private void deliver(String email) {
        try {
            recovery.requestReset(email).ifPresent(delivery -> {
                var message = new SimpleMailMessage();
                message.setFrom(senderAddress);
                message.setTo(delivery.email());
                message.setSubject("Reset your AfterFrame password");
                URI link = frontendOrigin.resolve("/reset-password#token=" + delivery.token());
                message.setText("Open this link to choose a new password for AfterFrame.\n\n" + link
                        + "\n\nIf you did not request a reset, you can ignore this email.");
                mail.send(AccountMailDelivery.Flow.PASSWORD_RESET, message);
            });
        } catch (RuntimeException exception) {
            log.warn("Password reset delivery could not be completed.");
        }
    }

    private static URI validateOrigin(String value) {
        URI origin = URI.create(value);
        String host = origin.getHost();
        boolean loopbackHttp = "http".equalsIgnoreCase(origin.getScheme())
                && ("localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host) || "[::1]".equals(host));
        if (host == null || (!loopbackHttp && !"https".equalsIgnoreCase(origin.getScheme()))
                || origin.getRawUserInfo() != null || origin.getRawQuery() != null || origin.getRawFragment() != null
                || (!origin.getRawPath().isEmpty() && !"/".equals(origin.getRawPath()))) {
            throw new IllegalArgumentException("Password reset frontend origin must be HTTPS or loopback HTTP.");
        }
        return origin;
    }

    record RequestBodyEmail(String email) {
        @Override
        public String toString() {
            return "PasswordResetEmail";
        }
    }

    record ResetRequest(String token, String password) {
        @Override
        public String toString() {
            return "PasswordResetRequest";
        }
    }
}

@Configuration(proxyBeanMethods = false)
@Profile("local-db & !wikidata-import")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(name = "afterframe.password-reset.enabled", havingValue = "true")
class PasswordRecoveryMailConfiguration {
    @Bean(destroyMethod = "shutdown", defaultCandidate = false)
    ExecutorService passwordResetMailExecutor() {
        return new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(32),
                Thread.ofPlatform().daemon().name("afterframe-password-email-", 0).factory());
    }
}
