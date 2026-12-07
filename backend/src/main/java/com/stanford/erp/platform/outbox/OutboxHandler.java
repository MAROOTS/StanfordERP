package com.stanford.erp.platform.outbox;

import com.fasterxml.jackson.databind.JsonNode;

/** Handles one kind of outbox event. Delivery is at-least-once, so handlers should be safe to repeat. */
public interface OutboxHandler {
    String type();

    void handle(JsonNode payload) throws Exception;
}