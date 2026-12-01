package com.afterframe.backend;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class AfterFrameBackendApplication {

    public static void main(String[] args) {
        var context = SpringApplication.run(AfterFrameBackendApplication.class, args);
        if (context.getEnvironment().matchesProfiles("wikidata-import")) {
            context.close();
        }
    }
}
