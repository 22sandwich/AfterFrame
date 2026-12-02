package com.afterframe.backend.identity;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@Profile("bootstrap-admin")
class AdminBootstrap implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(AdminBootstrap.class);
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final PasswordEncoder passwords;
    private final String email;
    private final String password;

    AdminBootstrap(JdbcTemplate jdbc, TransactionTemplate transactions, PasswordEncoder passwords,
                   @Value("${afterframe.bootstrap-admin.email:}") String email,
                   @Value("${afterframe.bootstrap-admin.password:}") String password) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.passwords = passwords;
        this.email = email;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        String address = IdentityInput.email(email);
        String hash = passwords.encode(IdentityInput.newPassword(password));
        transactions.executeWithoutResult(transaction -> {
            jdbc.execute("LOCK TABLE users IN SHARE ROW EXCLUSIVE MODE");
            if (Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM users WHERE role = 'ADMIN')", Boolean.class))) {
                throw new IllegalStateException("An administrator already exists.");
            }
            int inserted = jdbc.update("""
                    INSERT INTO users (email, password_hash, email_verified_at, role)
                    VALUES (?, ?, statement_timestamp(), 'ADMIN')
                    ON CONFLICT DO NOTHING
                    """, address, hash);
            if (inserted != 1) {
                throw new IllegalStateException("That address already belongs to an account.");
            }
        });
        log.info("The first administrator account was created.");
    }
}
