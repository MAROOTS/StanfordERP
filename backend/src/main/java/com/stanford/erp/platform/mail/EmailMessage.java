package com.stanford.erp.platform.mail;

public record EmailMessage(String to, String subject, String text, String html) {}