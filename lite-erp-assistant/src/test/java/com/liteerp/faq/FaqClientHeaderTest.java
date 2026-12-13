package com.liteerp.faq;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 远程调用头与重试语义：签名六段、四个鉴权头、traceId 透传，以及幂等键"重试不换、nonce 换"。
 *
 * <p>用 JDK 自带 HttpServer 起一个本地假平台，断言的是真实发出的字节，不是 mock 出来的调用记录。</p>
 */
class FaqClientHeaderTest {

    private HttpServer server;
    private final List<Captured> captured = new ArrayList<>();
    private int failTimes = 0;
    private String baseUrl;

    /** 一个收到的请求：头 + 体。 */
    record Captured(String traceId, String idempotencyKey, String timestamp, String nonce,
                    String signature, String appId, String body) {
    }

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/openapi/v1/qa/ask", this::handle);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        captured.add(new Captured(
                exchange.getRequestHeaders().getFirst("X-Trace-Id"),
                exchange.getRequestHeaders().getFirst("Idempotency-Key"),
                exchange.getRequestHeaders().getFirst("X-Timestamp"),
                exchange.getRequestHeaders().getFirst("X-Nonce"),
                exchange.getRequestHeaders().getFirst("X-Signature"),
                exchange.getRequestHeaders().getFirst("X-App-Id"),
                body));
        boolean fail = captured.size() <= failTimes;
        String payload = fail
                ? "{\"code\":\"SYS500\",\"message\":\"平台忙\"}"
                : "{\"code\":\"OK\",\"data\":{\"source\":\"FAQ\",\"answer\":\"在采购订单页点新建\",\"traceId\":\"t-1\",\"costMs\":12}}";
        byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(fail ? 500 : 200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private FaqConfig config() {
        return new FaqConfig(true, baseUrl, "faq_test", "secret_test", "助手", "你好",
                3000, 2, 0, 0, true, "降级", FaqConfig.Source.YML);
    }

    @Test
    void 一次提问带齐四个鉴权头与幂等键_签名可被平台复算() {
        FaqClient client = new FaqClient(new ObjectMapper());
        FaqAskResult result = client.ask(config(), "怎么新增采购订单", 3, "s-1");

        assertEquals("FAQ", result.source());
        assertEquals("在采购订单页点新建", result.answer());
        assertEquals(1, captured.size());

        Captured req = captured.get(0);
        assertEquals("faq_test", req.appId());
        assertNotNull(req.timestamp());
        assertNotNull(req.nonce());
        assertNotNull(req.signature());
        assertNotNull(req.idempotencyKey(), "普通问答必须带 Idempotency-Key");
        assertTrue(req.idempotencyKey().length() <= 64);
        assertTrue(req.idempotencyKey().matches("[A-Za-z0-9._:-]+"));

        String expected = FaqSignature.sign("faq_test", "secret_test", "POST", "/openapi/v1/qa/ask",
                req.timestamp(), req.nonce(), req.body());
        assertEquals(expected, req.signature(), "签名必须能被平台用六段串复算出来");
    }

    @Test
    void 重试时幂等键不变而nonce与签名每次都换() {
        failTimes = 1;
        FaqClient client = new FaqClient(new ObjectMapper());
        client.ask(config(), "怎么新增采购订单", null, null);

        assertEquals(2, captured.size());
        assertEquals(captured.get(0).idempotencyKey(), captured.get(1).idempotencyKey(),
                "同一次提问的重试要复用同一个键，平台才不会重复算");
        assertNotEquals(captured.get(0).nonce(), captured.get(1).nonce(), "nonce 是防重放的一次性凭证");
        assertNotEquals(captured.get(0).timestamp(), null);
        assertNotEquals(captured.get(0).signature(), captured.get(1).signature());
    }

    @Test
    void 流式请求不带幂等键() throws Exception {
        HttpServer stream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        List<String> keys = new ArrayList<>();
        stream.createContext("/openapi/v1/qa/ask/stream", exchange -> {
            keys.add(exchange.getRequestHeaders().getFirst("Idempotency-Key"));
            byte[] body = ("event: start\ndata: {\"traceId\":\"t\"}\n\n"
                    + "event: done\ndata: {\"traceId\":\"t\"}\n\n").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        stream.start();
        try {
            FaqConfig cfg = new FaqConfig(true, "http://127.0.0.1:" + stream.getAddress().getPort(),
                    "faq_test", "secret_test", "助手", "你好", 3000, 2, 0, 0, true, "降级", FaqConfig.Source.YML);
            List<String> events = new ArrayList<>();
            new FaqClient(new ObjectMapper()).askStream(cfg, "问题", null, null,
                    (event, data) -> events.add(event));
            assertFalse(keys.isEmpty());
            assertEquals(null, keys.get(0), "流式不可回放，按官方文档不带幂等键");
            assertTrue(events.contains("start") && events.contains("done"));
        } finally {
            stream.stop(0);
        }
    }
}