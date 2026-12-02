package com.lab.service;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lab.common.BusinessException;
import com.lab.common.ResultCode;
import com.lab.config.AssistantConfig;
import com.lab.config.AssistantProperties;
import com.lab.observability.TraceIdFilter;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

class AssistantTelemetryIntegrationTest {
    private static final String LOGGER = "inferops.assistant";
    private static final String MARKER = "INFEROPS_AI_EVENT ";
    private static final String ENDPOINT = "https://api.deepseek.com/chat/completions";

    @Test
    void exportsCorrelatedEvidenceForLocalLimitProvider429AndTimeout() throws Exception {
        AssistantProperties properties = new AssistantProperties();
        properties.setEnabled(true);
        properties.setApiKey("fixture-secret");
        properties.setEndpoint(ENDPOINT);
        properties.setModel("deepseek-chat");
        RestTemplate client = new AssistantConfig().assistantHttp();
        RateLimitService limiter = mock(RateLimitService.class);
        AssistantService service = new AssistantService(properties, client, limiter);
        MockRestServiceServer fakeDeepSeek = MockRestServiceServer.createServer(client);
        fakeDeepSeek.expect(requestTo(ENDPOINT)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).body("private-error-body"));
        fakeDeepSeek.expect(requestTo(ENDPOINT)).andRespond(req -> { throw new SocketTimeoutException("read timed out"); });
        doThrow(new BusinessException(ResultCode.TOO_MANY_REQUESTS))
                .when(limiter).check("assistant-minute", "1", 5, 60);

        Logger logger = (Logger) LoggerFactory.getLogger(LOGGER);
        ListAppender<ILoggingEvent> captured = new ListAppender<>();
        captured.start();
        logger.addAppender(captured);
        try {
            assertEquals(429, assertThrows(BusinessException.class,
                    () -> invoke("lab-gateway-001", () -> service.ask(1L, "private-question"))).getCode());
            invoke("lab-upstream-001", () -> assertEquals("unavailable", service.ask(2L, "private-question").getMode()));
            invoke("lab-timeout-001", () -> assertEquals("unavailable", service.ask(3L, "private-question").getMode()));
            fakeDeepSeek.verify();

            ObjectMapper mapper = new ObjectMapper();
            List<String> events = new ArrayList<>();
            List<String> output = new ArrayList<>();
            for (ILoggingEvent entry : captured.list) {
                String message = entry.getFormattedMessage();
                assertTrue(message.startsWith(MARKER));
                JsonNode json = mapper.readTree(message.substring(MARKER.length()));
                assertTrue(json.hasNonNull("timestamp"));
                assertEquals(json.has("status") ? 4 : 3, json.size());
                assertFalse(message.contains("private-question") || message.contains("fixture-secret")
                        || message.contains("private-error-body"));
                events.add(json.get("traceId").asText() + ":" + json.get("event").asText()
                        + (json.has("status") ? ":" + json.get("status").asInt() : ""));
                output.add(LOGGER + " - " + message);
            }
            assertEquals(Arrays.asList(
                    "lab-gateway-001:gateway_rate_limited:429",
                    "lab-upstream-001:upstream_dispatched",
                    "lab-upstream-001:upstream_response:429",
                    "lab-timeout-001:upstream_dispatched",
                    "lab-timeout-001:upstream_timeout"
            ), events);

            String exportPath = System.getProperty("inferops.evidence.output");
            if (exportPath != null && !exportPath.isEmpty()) {
                Files.write(Paths.get(exportPath), output, StandardCharsets.UTF_8);
            }
        } finally {
            logger.detachAppender(captured);
            captured.stop();
        }
    }

    private void invoke(String traceId, Runnable action) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Trace-Id", traceId);
        MockHttpServletResponse response = new MockHttpServletResponse();
        new TraceIdFilter().doFilter(request, response, (req, res) -> action.run());
        assertEquals(traceId, response.getHeader("X-Trace-Id"));
    }
}
