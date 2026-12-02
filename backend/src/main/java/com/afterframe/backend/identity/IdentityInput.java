package com.afterframe.backend.identity;

import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class IdentityInput {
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
                || password.codePointCount(0, password.length()) < 15
                || password.codePointCount(0, password.length()) > 128) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Password must contain 15 to 128 characters.");
        }
        return password;
    }
}
