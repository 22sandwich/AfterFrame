package com.afterframe.backend.identity;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestController
@RequestMapping("/api/auth/register")
@Profile("local-db & !wikidata-import")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(name = "afterframe.registration.enabled", havingValue = "true")
class RegistrationController {
    private final EmailRegistration registration;
    private final AccountMailDelivery mail;
    private final String senderAddress;

    RegistrationController(EmailRegistration registration, AccountMailDelivery mail,
                           @Value("${afterframe.registration.from}") String senderAddress) {
        this.registration = registration;
        this.mail = mail;
        this.senderAddress = IdentityInput.email(senderAddress);
    }

    @PostMapping("/verify-email")
    ResponseEntity<Void> requestVerification(@RequestBody VerificationRequest request) {
        String email = IdentityInput.email(request.email());
        try {
            registration.requestVerification(request.invitationCode(), email).ifPresent(token -> send(email, token));
        } catch (InvitationService.InvalidInvitationException exception) {
            // Use the same response when an invitation is unavailable or a resend is throttled.
        } catch (MailException exception) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Verification email could not be sent. Try again in one minute.");
        }
        return ResponseEntity.accepted().build();
    }

    @PostMapping
    ResponseEntity<Void> register(@RequestBody RegistrationRequest request) {
        String password = IdentityInput.newPassword(request.password());
        String displayName = MemberProfile.normalizeName(request.displayName());
        try {
            registration.register(request.verificationToken(), password, displayName);
        } catch (InvitationService.InvalidInvitationException | EmailRegistration.InvalidVerificationException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The verification token is invalid or unavailable.");
        } catch (InvitationService.AccountAlreadyExistsException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Registration could not be completed for this email.");
        }
        return ResponseEntity.status(HttpStatus.CREATED).build();
    }

    private void send(String email, String token) {
        var message = new SimpleMailMessage();
        message.setFrom(senderAddress);
        message.setTo(email);
        message.setSubject("Verify your email for AfterFrame");
        message.setText("Use the verification token below to finish creating your AfterFrame account.\n\n"
                + token + "\n\nIf you did not request this email, you can ignore it.");
        mail.send(AccountMailDelivery.Flow.REGISTRATION, message);
    }

    record VerificationRequest(String invitationCode, String email) {
        @Override
        public String toString() {
            return "VerificationRequest";
        }
    }

    record RegistrationRequest(String verificationToken, String password, String displayName) {
        @Override
        public String toString() {
            return "RegistrationRequest";
        }
    }
}

@RestControllerAdvice(assignableTypes = {
    RegistrationController.class, MemberSessionController.class, PasswordRecoveryController.class,
    AdminInvitationController.class, ViewingRecordController.class, RecommendationCandidateController.class,
    SiteSettingsController.class
})
class IdentityErrors extends ResponseEntityExceptionHandler {}
