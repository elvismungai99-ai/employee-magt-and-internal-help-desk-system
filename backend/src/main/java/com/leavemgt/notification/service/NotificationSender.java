package com.leavemgt.notification.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.leavemgt.platform.entity.Notification;
import com.leavemgt.platform.entity.NotificationChannel;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
@Slf4j
public class NotificationSender {

    private final AtomicBoolean simulateFailure = new AtomicBoolean(false);
    private final ObjectProvider<JavaMailSender> mailSenderProvider;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    @Value("${app.notification.from-email:noreply@leavemgt.local}")
    private String fromEmail;

    @Value("${app.notification.slack-webhook-url:}")
    private String slackWebhookUrl;

    @Value("${app.notification.webhook-url:}")
    private String genericWebhookUrl;

    public NotificationSender(ObjectProvider<JavaMailSender> mailSenderProvider, ObjectMapper objectMapper) {
        this.mailSenderProvider = mailSenderProvider;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    public void setSimulateFailure(boolean fail) {
        this.simulateFailure.set(fail);
    }

    public boolean isSimulateFailure() {
        return this.simulateFailure.get();
    }

    /**
     * Sends the notification across the specified channel (Email, Slack, Webhook).
     * Dispatches real email if JavaMailSender is configured, or sends to Slack/generic webhook.
     * Returns true if delivered to an external transport, or false if the transport is not configured (logged only).
     * Throws an exception on delivery failure.
     */
    public boolean send(Notification notification) throws Exception {
        if (simulateFailure.get()) {
            log.warn("Simulated delivery failure for notification {} (channel={})",
                    notification.getId(), notification.getChannel());
            throw new RuntimeException("Simulated notification delivery failure across channel " + notification.getChannel());
        }

        String recipientEmail = notification.getRecipient() != null ? notification.getRecipient().getEmail() : null;

        if (notification.getChannel() == NotificationChannel.EMAIL) {
            return sendDirectEmail(recipientEmail, "Internal System Notification", notification.getMessage());
        } else if (notification.getChannel() == NotificationChannel.SLACK) {
            if (slackWebhookUrl != null && !slackWebhookUrl.isBlank()) {
                try {
                    URI targetUri = validateWebhookUri(slackWebhookUrl);
                    String jsonBody = objectMapper.writeValueAsString(Map.of("text", notification.getMessage() != null ? notification.getMessage() : ""));
                    HttpRequest request = HttpRequest.newBuilder()
                            .uri(targetUri)
                            .header("Content-Type", "application/json")
                            .timeout(Duration.ofSeconds(10))
                            .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
                            .build();

                    HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                    if (response.statusCode() >= 400) {
                        log.warn("Slack webhook returned error code {}: {}", response.statusCode(), response.body());
                        throw new RuntimeException("Slack webhook returned HTTP " + response.statusCode());
                    }
                    log.info("Successfully posted notification to Slack webhook");
                    return true;
                } catch (Exception e) {
                    log.error("Failed to send Slack webhook notification: {}", e.getMessage());
                    throw e;
                }
            }
            log.info("SKIPPED [SLACK] notification to {} (Slack webhook not configured, logged only): {}",
                    recipientEmail != null ? recipientEmail : "SYSTEM",
                    notification.getMessage());
            return false;
        } else if (notification.getChannel() == NotificationChannel.WEBHOOK) {
            if (genericWebhookUrl != null && !genericWebhookUrl.isBlank()) {
                try {
                    URI targetUri = validateWebhookUri(genericWebhookUrl);
                    String jsonBody = objectMapper.writeValueAsString(Map.of(
                            "recipient", recipientEmail != null ? recipientEmail : "SYSTEM",
                            "message", notification.getMessage() != null ? notification.getMessage() : "",
                            "channel", "WEBHOOK"
                    ));
                    HttpRequest request = HttpRequest.newBuilder()
                            .uri(targetUri)
                            .header("Content-Type", "application/json")
                            .timeout(Duration.ofSeconds(10))
                            .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
                            .build();

                    HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                    if (response.statusCode() >= 400) {
                        log.warn("Generic webhook returned HTTP {}: {}", response.statusCode(), response.body());
                        throw new RuntimeException("Generic webhook returned HTTP " + response.statusCode());
                    }
                    log.info("Successfully posted notification to generic webhook");
                    return true;
                } catch (Exception e) {
                    log.error("Failed to post generic webhook notification: {}", e.getMessage());
                    throw e;
                }
            }
            log.info("SKIPPED [WEBHOOK] notification to {} (webhook URL not configured, logged only): {}",
                    recipientEmail != null ? recipientEmail : "SYSTEM",
                    notification.getMessage());
            return false;
        } else {
            log.info("SKIPPED [{}] notification to {} (unsupported external transport, logged only): {}",
                    notification.getChannel(),
                    recipientEmail != null ? recipientEmail : "SYSTEM",
                    notification.getMessage());
            return false;
        }
    }

    public boolean sendDirectEmail(String recipientEmail, String subject, String body) {
        JavaMailSender mailSender = mailSenderProvider.getIfAvailable();
        if (mailSender != null && recipientEmail != null && !recipientEmail.isBlank()) {
            try {
                SimpleMailMessage mailMessage = new SimpleMailMessage();
                mailMessage.setFrom(fromEmail);
                mailMessage.setTo(recipientEmail);
                mailMessage.setSubject(subject != null ? subject : "Internal System Notification");
                mailMessage.setText(body != null ? body : "");
                mailSender.send(mailMessage);
                log.info("Sent real SMTP email to {}", recipientEmail);
                return true;
            } catch (Exception e) {
                log.error("Failed to send SMTP email to {}: {}", recipientEmail, e.getMessage());
                throw e;
            }
        }
        log.info("SKIPPED [EMAIL] delivery to {} (SMTP not configured, logged only)",
                recipientEmail != null ? recipientEmail : "SYSTEM");
        return false;
    }

    private URI validateWebhookUri(String rawUrl) throws Exception {
        URI uri = URI.create(rawUrl.trim());
        String scheme = uri.getScheme();
        if (scheme == null || !"https".equalsIgnoreCase(scheme)) {
            throw new IllegalArgumentException("Webhook URL must use HTTPS");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("Webhook URL must specify a valid host");
        }
        InetAddress addr = InetAddress.getByName(host);
        if (addr.isAnyLocalAddress() || addr.isLoopbackAddress() || addr.isLinkLocalAddress() || addr.isSiteLocalAddress()) {
            throw new IllegalArgumentException("Webhook target resolves to a disallowed private or loopback network address");
        }
        return uri;
    }
}
