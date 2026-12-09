package com.stanford.erp.platform.web;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.rate-limit")
public record RateLimitProperties(boolean enabled, int authPerMinute, int recoveryPerMinute) {}