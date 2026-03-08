package com.mycloud.web;

import com.mycloud.web.json.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HandlerTemplateStatusCodeTest {

    private HttpServer server;
    private HttpClient client;
    private int port;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        port = server.getAddress().getPort();
        client = HttpClient.newHttpClient();

        RouteDispatcher dispatcher = new RouteDispatcher();
        dispatcher.register("/api/too-large", new ThrowingHandler(new WebException("PayloadTooLarge", "too large", 413)));
        dispatcher.register("/api/slow-down", new ThrowingHandler(new WebException("SlowDown", "slow down", 503)));
        server.createContext("/api/", dispatcher);
        server.start();
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void preservesArbitraryWebExceptionStatusCodes() throws Exception {
        HttpResponse<String> tooLarge = get("/api/too-large");
        assertEquals(413, tooLarge.statusCode());
        assertEquals("PayloadTooLarge", errorCode(tooLarge));

        HttpResponse<String> slowDown = get("/api/slow-down");
        assertEquals(503, slowDown.statusCode());
        assertEquals("SlowDown", errorCode(slowDown));
    }

    private HttpResponse<String> get(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .GET()
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @SuppressWarnings("unchecked")
    private String errorCode(HttpResponse<String> response) {
        Map<String, Object> body = new JsonParser().parseObject(response.body());
        return ((Map<String, Object>) body.get("Error")).get("Code").toString();
    }

    private static final class ThrowingHandler extends HandlerTemplate {
        private final WebException exception;

        private ThrowingHandler(WebException exception) {
            this.exception = exception;
        }

        @Override
        protected Set<String> supportedMethods() {
            return Set.of("GET");
        }

        @Override
        protected void validate(Map<String, String> params) throws ValidationException {}

        @Override
        protected Object execute(Map<String, String> params, HttpExchange exchange) {
            throw exception;
        }
    }
}
