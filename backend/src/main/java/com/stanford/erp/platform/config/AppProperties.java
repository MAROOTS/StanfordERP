package com.stanford.erp.platform.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app")
public record AppProperties(String publicUrl, Mail mail, Invitations invitations, PasswordReset passwordReset) {
    public record Mail(String from) {}
    public record Invitations(Duration ttl) {}
    public record PasswordReset(Duration ttl) {}
}