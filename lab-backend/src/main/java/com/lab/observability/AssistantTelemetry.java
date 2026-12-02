package com.lab.observability;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import java.time.Instant;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Minimal call metadata for the InferOps log adapter. */
public final class AssistantTelemetry {
    private static final Logger LOGGER = LoggerFactory.getLogger("inferops.assistant");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_EVENTS = 2000;
    private static final Duration RETENTION = Duration.ofHours(1);
    private static final Deque<Map<String, Object>> RECENT = new ArrayDeque<>();

    private AssistantTelemetry() {
    }

    public static String requestId() {
        String traceId = MDC.get("traceId");
        return traceId == null || traceId.isEmpty() ? UUID.randomUUID().toString() : traceId;
    }

    public static void record(String traceId, String event, Integer status) {
        Map<String, Object> fields = new LinkedHashMap<>();
        Instant now = Instant.now();
        fields.put("timestamp", now.toString());
        fields.put("traceId", traceId);
        fields.put("event", event);
        if (status != null) {
            fields.put("status", status);
        }
        synchronized (RECENT) {
            evict(now);
            if (RECENT.size() == MAX_EVENTS) RECENT.removeFirst();
            RECENT.addLast(fields);
        }
        try {
            LOGGER.info("INFEROPS_AI_EVENT {}", JSON.writeValueAsString(fields));
        } catch (JsonProcessingException error) {
            LOGGER.warn("Assistant event serialization failed");
        }
    }

    public static List<Map<String, Object>> recentEvents(String traceId) {
        List<Map<String, Object>> matches = new ArrayList<>();
        synchronized (RECENT) {
            evict(Instant.now());
            for (Map<String, Object> event : RECENT) {
                if (traceId.equals(event.get("traceId"))) matches.add(new LinkedHashMap<>(event));
            }
        }
        return matches;
    }

    private static void evict(Instant now) {
        Instant cutoff = now.minus(RETENTION);
        RECENT.removeIf(event -> Instant.parse((String) event.get("timestamp")).isBefore(cutoff));
    }
}
