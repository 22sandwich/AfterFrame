package com.afterframe.backend.identity;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.mail.MailSendException;
import org.springframework.mail.MailSender;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@Profile("local-db & !wikidata-import & !bootstrap-admin")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(name = "afterframe.mail.resend.enabled", havingValue = "true")
final class ResendMailSender implements MailSender {
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(5);
    private final URI endpoint;
    private final String authorization;
    private final HttpClient client;
    private final JsonMapper json = JsonMapper.builder().build();

    ResendMailSender(@Value("${AFTERFRAME_RESEND_API_KEY:}") String apiKey,
                     @Value("${afterframe.mail.resend.endpoint:https://api.resend.com/emails}") URI endpoint) {
        if (apiKey.isEmpty() || apiKey.chars().anyMatch(character -> character < 33 || character > 126)) {
            throw new IllegalArgumentException("Set AFTERFRAME_RESEND_API_KEY to a valid key when Resend is enabled.");
        }
        boolean loopbackHttp = "http".equalsIgnoreCase(endpoint.getScheme())
                && "127.0.0.1".equals(endpoint.getHost());
        if (endpoint.getHost() == null || endpoint.getRawUserInfo() != null
                || (!"https".equalsIgnoreCase(endpoint.getScheme()) && !loopbackHttp)) {
            throw new IllegalArgumentException("Resend endpoint must use HTTPS or loopback HTTP.");
        }
        this.endpoint = endpoint;
        this.authorization = "Bearer " + apiKey;
        this.client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    }

    @Override
    public void send(SimpleMailMessage message) {
        var payload = new Email(message.getFrom(), message.getTo(), message.getSubject(), message.getText());
        var request = HttpRequest.newBuilder(endpoint).timeout(REQUEST_TIMEOUT)
                .header("Authorization", authorization)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload)))
                .build();
        try {
            var response = client.send(request, HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new MailSendException("Resend rejected account email (HTTP " + response.statusCode() + ").");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new MailSendException("Resend account email delivery was interrupted.");
        } catch (IOException exception) {
            throw new MailSendException("Resend account email delivery could not be completed.");
        }
    }

    @Override
    public void send(SimpleMailMessage... messages) {
        for (SimpleMailMessage message : messages) {
            send(message);
        }
    }

    @PreDestroy
    void close() {
        client.close();
    }

    private record Email(String from, String[] to, String subject, String text) {}
}
