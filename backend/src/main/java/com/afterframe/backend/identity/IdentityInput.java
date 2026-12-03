package com.afterframe.backend.identity;

import java.math.BigDecimal;

import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class IdentityInput {
    private static final BigDecimal HALF_STAR = new BigDecimal("0.5");

    private IdentityInput() {}

    static String email(String input) {
        String email = input == null ? "" : input.strip();
        if (email.length() <= 254 && email.codePoints().noneMatch(Character::isISOControl)) {
            try {
                var address = new InternetAddress(email, true);
                address.validate();
                if (!address.isGroup() && address.getPersonal() == null && email.equals(address.getAddress())) {
                    return email;
                }
            } catch (AddressException exception) {
                // The response does not include the supplied address.
            }
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a valid email address.");
    }

    static String newPassword(String password) {
        if (password == null || password.length() > 256
                || password.codePointCount(0, password.length()) < 8
                || password.codePointCount(0, password.length()) > 128) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Password must contain 8 to 128 characters.");
        }
        return password;
    }

    static int ratingHalfStars(BigDecimal rating) {
        if (rating == null || rating.compareTo(HALF_STAR) < 0 || rating.compareTo(BigDecimal.valueOf(5)) > 0
                || rating.remainder(HALF_STAR).signum() != 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a rating from 0.5 to 5 in half-star steps.");
        }
        return rating.divide(HALF_STAR).intValueExact();
    }
}
