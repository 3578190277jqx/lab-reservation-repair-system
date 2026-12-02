package com.lab.observability;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import cn.dev33.satoken.SaManager;
import cn.dev33.satoken.context.SaTokenContext;
import cn.dev33.satoken.dao.SaTokenDao;
import cn.dev33.satoken.dao.SaTokenDaoDefaultImpl;
import cn.dev33.satoken.spring.SaTokenContextForSpring;
import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lab.common.BusinessException;
import com.lab.common.GlobalExceptionHandler;
import com.lab.common.ResultCode;
import com.lab.config.AssistantConfig;
import com.lab.config.SaTokenConfig;
import com.lab.controller.AssistantController;
import com.lab.entity.User;
import com.lab.service.AssistantService;
import com.lab.service.RateLimitService;
import com.lab.service.UserService;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.validation.ValidationAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.DispatcherServletAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.ServletWebServerFactoryAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@SpringBootTest(
        classes = AssistantHttpTraceIntegrationTest.HttpFixture.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        args = "--spring.config.location=optional:classpath:/inferops-http-fixture.yml",
        properties = {
                "server.address=127.0.0.1",
                "assistant.enabled=true",
                "assistant.endpoint=https://api.deepseek.com/chat/completions",
                "assistant.api-key=fixture-only",
                "assistant.model=deepseek-chat"
        }
)
@DirtiesContext
class AssistantHttpTraceIntegrationTest {
    private static final String LOGGER = "inferops.assistant";
    private static final String ENDPOINT = "https://api.deepseek.com/chat/completions";

    @Autowired @Qualifier("assistantHttp")
    private RestTemplate provider;
    @Autowired
    private RateLimitService limiter;
    @Autowired
    private cn.dev33.satoken.stp.StpInterface roles;
    @LocalServerPort
    private int port;

    @Test
    void realHttpRequestsReturnGeneratedTraceIdsAndExportMatchingEvents() throws Exception {
        MockRestServiceServer upstream = MockRestServiceServer.createServer(provider);
        upstream.expect(requestTo(ENDPOINT)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        upstream.expect(requestTo(ENDPOINT)).andRespond(request -> { throw new SocketTimeoutException("fixture"); });
        upstream.expect(requestTo(ENDPOINT)).andRespond(withSuccess(
                "{\"choices\":[{\"message\":{\"content\":\"fixture answer\"}}]}", MediaType.APPLICATION_JSON));
        doThrow(new BusinessException(ResultCode.TOO_MANY_REQUESTS))
                .when(limiter).check("assistant-minute", "1", 5, 60);

        SaTokenContext previousContext = SaManager.getSaTokenContext();
        SaTokenDao previousDao = SaManager.getSaTokenDao();
        cn.dev33.satoken.stp.StpInterface previousRoles = SaManager.getStpInterface();
        cn.dev33.satoken.config.SaTokenConfig previousConfig = SaManager.getConfig();
        Logger logger = (Logger) LoggerFactory.getLogger(LOGGER);
        ListAppender<ILoggingEvent> capture = new ListAppender<>();
        capture.start();
        logger.addAppender(capture);
        try {
            SaManager.setSaTokenContext(new SaTokenContextForSpring());
            SaManager.setSaTokenDao(new SaTokenDaoDefaultImpl());
            SaManager.setStpInterface(roles);
            SaManager.setConfig(new cn.dev33.satoken.config.SaTokenConfig()
                    .setTokenName("Authorization").setTokenPrefix("Bearer"));

            TestRestTemplate http = new TestRestTemplate();
            SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
            requestFactory.setOutputStreaming(false);
            http.getRestTemplate().setRequestFactory(requestFactory);
            assertEquals(401, ask(http, null).getStatusCodeValue());
            Map<String, String> traces = new LinkedHashMap<>();
            traces.put("lab-gateway-001", check(ask(http, token(1L)), 429, null));
            traces.put("lab-upstream-001", check(ask(http, token(2L)), 200, "unavailable"));
            traces.put("lab-timeout-001", check(ask(http, token(3L)), 200, "unavailable"));
            traces.put("lab-normal-001", check(ask(http, token(4L), "/assistant/ask/"), 200, "model"));
            upstream.verify();
            assertEquals(4, traces.values().stream().distinct().count());

            ObjectMapper mapper = new ObjectMapper();
            String diagnostics = "http://127.0.0.1:" + port
                    + "/assistant/diagnostics/events?traceId=" + traces.get("lab-upstream-001");
            assertEquals(401, http.getForEntity(diagnostics, String.class).getStatusCodeValue());
            HttpHeaders student = new HttpHeaders();
            student.setBearerAuth(token(2L));
            assertEquals(403, http.exchange(diagnostics, HttpMethod.GET,
                    new HttpEntity<>(student), String.class).getStatusCodeValue());
            HttpHeaders admin = new HttpHeaders();
            admin.setBearerAuth(token(99L));
            ResponseEntity<String> evidence = http.exchange(diagnostics, HttpMethod.GET,
                    new HttpEntity<>(admin), String.class);
            assertEquals(200, evidence.getStatusCodeValue());
            JsonNode events = mapper.readTree(evidence.getBody()).path("data");
            assertEquals(2, events.size());
            assertEquals(429, events.get(1).path("status").asInt());
            List<String> lines = capture.list.stream()
                    .map(event -> LOGGER + " - " + event.getFormattedMessage()).collect(Collectors.toList());
            assertEquals(7, lines.size());
            int index = 0;
            for (Map.Entry<String, String> scenario : traces.entrySet()) {
                int size = scenario.getKey().equals("lab-gateway-001") ? 1 : 2;
                for (int step = 0; step < size; step++) {
                    String line = lines.get(index++);
                    JsonNode json = mapper.readTree(line.substring(line.indexOf('{')));
                    assertEquals(scenario.getValue(), json.path("traceId").asText());
                    assertFalse(line.contains("fixture-only") || line.contains("fixture question"));
                }
            }
            String output = System.getProperty("inferops.http.evidence.output");
            if (output != null) {
                Files.write(Paths.get(output), lines, StandardCharsets.UTF_8);
                mapper.writeValue(Paths.get(output + ".traces.json").toFile(), traces);
            }
        } finally {
            logger.detachAppender(capture);
            capture.stop();
            SaManager.setSaTokenContext(previousContext);
            SaManager.setSaTokenDao(previousDao);
            SaManager.setStpInterface(previousRoles);
            SaManager.setConfig(previousConfig);
        }
    }

    private ResponseEntity<String> ask(TestRestTemplate http, String token) {
        return ask(http, token, "/assistant/ask");
    }

    private ResponseEntity<String> ask(TestRestTemplate http, String token, String path) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Trace-Id", "user-selected-id");
        if (token != null) {
            headers.setBearerAuth(token);
        }
        return http.exchange("http://127.0.0.1:" + port + path, HttpMethod.POST,
                new HttpEntity<>("{\"question\":\"fixture question\"}", headers), String.class);
    }

    private String check(ResponseEntity<String> response, int status, String mode) throws Exception {
        assertEquals(status, response.getStatusCodeValue());
        if (mode != null) {
            assertEquals(mode, new ObjectMapper().readTree(response.getBody()).path("data").path("mode").asText());
        }
        String id = response.getHeaders().getFirst("X-Trace-Id");
        assertNotNull(id);
        assertTrue(id.matches("[0-9a-f]{32}"));
        return id;
    }

    private String token(long userId) {
        RequestAttributes previous = RequestContextHolder.getRequestAttributes();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(
                new MockHttpServletRequest(), new MockHttpServletResponse()));
        try {
            StpUtil.login(userId);
            StpUtil.getTokenSession().set("authVersion", 0);
            return StpUtil.getTokenValue();
        } finally {
            RequestContextHolder.setRequestAttributes(previous);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration({
            ServletWebServerFactoryAutoConfiguration.class, DispatcherServletAutoConfiguration.class,
            WebMvcAutoConfiguration.class, JacksonAutoConfiguration.class,
            HttpMessageConvertersAutoConfiguration.class, ValidationAutoConfiguration.class
    })
    @Import({
            AssistantConfig.class, AssistantController.class, AssistantService.class,
            com.lab.controller.AssistantDiagnosticsController.class,
            TraceIdFilter.class, SaTokenConfig.class, GlobalExceptionHandler.class
    })
    static class HttpFixture {
        @Bean
        RateLimitService rateLimitService() {
            return mock(RateLimitService.class);
        }

        @Bean
        UserService userService() {
            UserService service = mock(UserService.class);
            when(service.requireActiveUser(anyLong())).thenAnswer(call -> {
                User user = new User();
                user.setId(call.getArgument(0));
                user.setAuthVersion(0);
                user.setRole(Long.valueOf(99L).equals(call.getArgument(0)) ? "admin" : "student");
                return user;
            });
            return service;
        }
    }
}
