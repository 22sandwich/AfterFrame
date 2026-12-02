package com.afterframe.backend;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class AfterFrameBackendApplication {

    public static void main(String[] args) {
        var context = SpringApplication.run(AfterFrameBackendApplication.class, args);
        if (context.getEnvironment().matchesProfiles("wikidata-import | bootstrap-admin")) {
            context.close();
        }
    }
}
