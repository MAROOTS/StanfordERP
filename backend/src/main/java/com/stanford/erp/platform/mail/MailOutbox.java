package com.stanford.erp.platform.mail;

import com.stanford.erp.platform.outbox.OutboxService;
import java.util.Map;
import org.springframework.stereotype.Service;

/** Queue an email inside the current transaction; the outbox worker delivers it after commit. */
@Service
public class MailOutbox {

    private final OutboxService outbox;

    public MailOutbox(OutboxService outbox) {
        this.outbox = outbox;
    }

    public void queue(EmailMessage message) {
        outbox.enqueue(EmailOutboxHandler.TYPE, Map.of(
                "to", message.to(), "subject", message.subject(), "text", message.text(), "html", message.html()));
    }
}