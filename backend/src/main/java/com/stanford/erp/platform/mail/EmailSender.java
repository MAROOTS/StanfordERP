package com.stanford.erp.platform.mail;

public interface EmailSender {
    void send(EmailMessage message) throws Exception;
}