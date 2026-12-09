package com.stanford.erp.platform.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Claims due events (FOR UPDATE SKIP LOCKED + a 2-minute lease), runs the handler OUTSIDE any database
 * transaction, then records the outcome. A crashed worker's lease simply expires and the event is retried.
 */
@Component
public class OutboxProcessor {

    private static final Logger log = LoggerFactory.getLogger(OutboxProcessor.class);

    private record Claimed(UUID id, String type, String payload, int attempts) {}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final ObjectMapper mapper;
    private final OutboxProperties props;
    private final Map<String, OutboxHandler> handlers;

    public OutboxProcessor(JdbcTemplate jdbc, TransactionTemplate tx, ObjectMapper mapper,
                           OutboxProperties props, List<OutboxHandler> handlers) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.mapper = mapper;
        this.props = props;
        this.handlers = handlers.stream().collect(Collectors.toMap(OutboxHandler::type, Function.identity()));
    }

    /** @return how many events were picked up in this round */
    public int processBatch() {
        List<Claimed> claimed = tx.execute(status -> claim());
        if (claimed == null) {
            return 0;
        }
        claimed.forEach(this::process);
        return claimed.size();
    }

    private List<Claimed> claim() {
        return jdbc.query("""
                update platform.outbox_events
                   set status = 'PROCESSING', locked_until = now() + interval '2 minutes', attempts = attempts + 1
                 where id in (
                       select id from platform.outbox_events
                        where (status = 'PENDING' and next_attempt_at <= now())
                           or (status = 'PROCESSING' and locked_until < now())
                        order by created_at
                        limit ?
                        for update skip locked)
                returning id, event_type, payload::text as payload, attempts
                """,
                (rs, i) -> new Claimed(rs.getObject("id", UUID.class), rs.getString("event_type"),
                        rs.getString("payload"), rs.getInt("attempts")),
                props.batchSize());
    }

    private void process(Claimed event) {
        try {
            OutboxHandler handler = handlers.get(event.type());
            if (handler == null) {
                throw new IllegalStateException("No handler for event type " + event.type());
            }
            handler.handle(mapper.readTree(event.payload()));
            // The payload may hold a secret link: once delivered, it is no longer needed.
            jdbc.update("update platform.outbox_events set status = 'SENT', processed_at = now(), "
                            + "locked_until = null, last_error = null, payload = '{\"redacted\": true}'::jsonb where id = ?",
                    event.id());
        } catch (Exception e) {
            fail(event, e);
        }
    }

    private void fail(Claimed event, Exception e) {
        boolean dead = event.attempts() >= props.maxAttempts();
        long delaySeconds = Math.min(3600L, 30L * (1L << Math.min(event.attempts() - 1, 10)));
        String error = e.getClass().getSimpleName() + ": " + e.getMessage();
        if (error.length() > 500) {
            error = error.substring(0, 500);
        }
        jdbc.update("update platform.outbox_events set status = ?, "
                        + "next_attempt_at = now() + make_interval(secs => ?), locked_until = null, last_error = ? where id = ?",
                dead ? "DEAD" : "PENDING", (double) delaySeconds, error, event.id());
        log.warn("Outbox event {} ({}) failed on attempt {}{}", event.id(), event.type(), event.attempts(),
                dead ? " and is now DEAD" : "");
    }
}
