package com.afterframe.backend.identity;

import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mail.MailException;
import org.springframework.mail.MailSender;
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
    private final MailSender mail;
    private final String senderAddress;

    RegistrationController(EmailRegistration registration, MailSender mail,
                           @Value("${afterframe.registration.from}") String senderAddress) {
        this.registration = registration;
        this.mail = mail;
        this.senderAddress = validatedAddress(senderAddress);
    }

    @PostMapping("/verify-email")
    ResponseEntity<Void> requestVerification(@RequestBody VerificationRequest request) {
        String email = validatedAddress(request.email());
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
        String password = request.password();
        if (password == null || password.length() > 256
                || password.codePointCount(0, password.length()) < 15
                || password.codePointCount(0, password.length()) > 128) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Password must contain 15 to 128 characters.");
        }
        try {
            registration.register(request.verificationToken(), password);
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
        mail.send(message);
    }

    private static String validatedAddress(String input) {
        String email = input == null ? "" : input.strip();
        if (email.length() <= 254 && email.codePoints().noneMatch(Character::isISOControl)) {
            try {
                var address = new InternetAddress(email, true);
                address.validate();
                if (!address.isGroup() && address.getPersonal() == null && email.equals(address.getAddress())) {
                    return email;
                }
            } catch (AddressException exception) {
                // The response below does not include the supplied address.
            }
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a valid email address.");
    }

    record VerificationRequest(String invitationCode, String email) {
        @Override
        public String toString() {
            return "VerificationRequest";
        }
    }

    record RegistrationRequest(String verificationToken, String password) {
        @Override
        public String toString() {
            return "RegistrationRequest";
        }
    }
}

@RestControllerAdvice(assignableTypes = {RegistrationController.class, MemberSessionController.class})
class IdentityErrors extends ResponseEntityExceptionHandler {}
