package com.stanford.erp.platform.outbox;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.outbox")
public record OutboxProperties(boolean enabled, long pollIntervalMs, int batchSize, int maxAttempts) {}