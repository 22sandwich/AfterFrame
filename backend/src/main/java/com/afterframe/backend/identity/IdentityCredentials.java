package com.afterframe.backend.identity;

import java.util.Map;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;

@Configuration(proxyBeanMethods = false)
@Profile("local-db & !wikidata-import")
class IdentityCredentials {
    static final String BCRYPT_ID = "bcrypt";
    static final String LEGACY_PBKDF2_ID = "afterframe-pbkdf2-v1";

    @Bean
    PasswordEncoder memberPasswords() {
        return new DelegatingPasswordEncoder(BCRYPT_ID, Map.of(
                BCRYPT_ID, new BCryptPasswordEncoder(10),
                LEGACY_PBKDF2_ID, new Pbkdf2PasswordEncoder("", 16, 600_000,
                        Pbkdf2PasswordEncoder.SecretKeyFactoryAlgorithm.PBKDF2WithHmacSHA256)));
    }
}
