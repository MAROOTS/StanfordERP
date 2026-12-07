package com.stanford.erp.platform.mail;

import com.fasterxml.jackson.databind.JsonNode;
import com.stanford.erp.platform.outbox.OutboxHandler;
import org.springframework.stereotype.Component;

@Component
public class EmailOutboxHandler implements OutboxHandler {

    public static final String TYPE = "email.send";

    private final EmailSender sender;

    public EmailOutboxHandler(EmailSender sender) {
        this.sender = sender;
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public void handle(JsonNode payload) throws Exception {
        sender.send(new EmailMessage(
                payload.get("to").asText(),
                payload.get("subject").asText(),
                payload.get("text").asText(),
                payload.get("html").asText()));
    }
}