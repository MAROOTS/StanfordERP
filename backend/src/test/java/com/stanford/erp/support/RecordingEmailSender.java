package com.stanford.erp.support;

import com.stanford.erp.platform.mail.EmailMessage;
import com.stanford.erp.platform.mail.EmailSender;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/** Replaces SMTP in tests: records messages, and can be told to fail. */
@Component
@Primary
public class RecordingEmailSender implements EmailSender {

    private final List<EmailMessage> sent = new CopyOnWriteArrayList<>();
    private final AtomicInteger failuresLeft = new AtomicInteger();

    @Override
    public void send(EmailMessage message) {
        if (failuresLeft.getAndUpdate(n -> n > 0 ? n - 1 : 0) > 0) {
            throw new IllegalStateException("smtp down");
        }
        sent.add(message);
    }

    public void failNext(int times) {
        failuresLeft.set(times);
    }

    public void clear() {
        sent.clear();
        failuresLeft.set(0);
    }

    public List<EmailMessage> sentTo(String to) {
        return sent.stream().filter(m -> m.to().equalsIgnoreCase(to)).toList();
    }

    public EmailMessage lastTo(String to) {
        List<EmailMessage> all = sentTo(to);
        if (all.isEmpty()) {
            throw new AssertionError("No email was sent to " + to);
        }
        return all.get(all.size() - 1);
    }
}