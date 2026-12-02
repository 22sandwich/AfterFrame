package com.afterframe.backend.identity;

import java.util.Map;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;

@Configuration(proxyBeanMethods = false)
@Profile("local-db & !wikidata-import")
class IdentityCredentials {
    @Bean
    PasswordEncoder memberPasswords() {
        String id = "afterframe-pbkdf2-v1";
        return new DelegatingPasswordEncoder(id, Map.of(id, new Pbkdf2PasswordEncoder("", 16, 600_000,
                Pbkdf2PasswordEncoder.SecretKeyFactoryAlgorithm.PBKDF2WithHmacSHA256)));
    }
}
