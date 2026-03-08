package com.mycloud.web;

import com.mycloud.web.json.JsonSerializer;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Central routing component that dispatches HTTP requests to the correct {@link HandlerTemplate}
 * based on longest-prefix path matching.
 *
 * <p>Routing rules:
 * <ol>
 *   <li>OPTIONS requests are answered immediately with 200 + CORS headers (preflight support).</li>
 *   <li>The registered path whose string is the longest prefix of the request path wins.</li>
 *   <li>No matching prefix → HTTP 404 with {@code ResourceNotFoundException}.</li>
 *   <li>Method not supported by the matched handler → HTTP 405 (delegated to HandlerTemplate).</li>
 *   <li>CORS headers are added to every response, including errors.</li>
 * </ol>
 *
 * <p>Usage:
 * <pre>{@code
 * RouteDispatcher dispatcher = new RouteDispatcher();
 * dispatcher.register("/api/services", new ServiceDiscoveryHandler(dataPlane));
 * dispatcher.register("/api/health",   new HealthHandler(dataPlane));
 * }</pre>
 */
public final class RouteDispatcher implements HttpHandler {

    private static final Logger LOGGER = Logger.getLogger(RouteDispatcher.class.getName());

    // CORS header values
    private static final String CORS_ORIGIN  = "*";
    private static final String CORS_METHODS = "GET, POST, DELETE, OPTIONS";
    private static final String CORS_HEADERS = "Content-Type, X-Amzn-RequestId";

    private final JsonSerializer serializer = new JsonSerializer();

    /**
     * Handlers keyed by registered path prefix.
     * TreeMap with reverse-length ordering ensures longest prefix is checked first.
     */
    private final Map<String, HandlerTemplate> handlers =
            new TreeMap<>((a, b) -> b.length() != a.length() ? b.length() - a.length() : a.compareTo(b));

    // -------------------------------------------------------------------------
    // Registration
    // -------------------------------------------------------------------------

    /**
     * Registers a handler for the given path prefix.
     *
     * @param path    the path prefix (e.g. {@code "/api/services"})
     * @param handler the handler to invoke for requests matching this prefix
     */
    public void register(String path, HandlerTemplate handler) {
        handlers.put(path, handler);
        LOGGER.info("Registered handler for path: " + path);
    }

    // -------------------------------------------------------------------------
    // HttpHandler implementation
    // -------------------------------------------------------------------------

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        addCorsHeaders(exchange);

        String method = exchange.getRequestMethod().toUpperCase();

        // Handle CORS preflight immediately — no body needed
        if ("OPTIONS".equals(method)) {
            exchange.sendResponseHeaders(200, -1);
            return;
        }

        String requestPath = exchange.getRequestURI().getPath();
        HandlerTemplate handler = findHandler(requestPath);

        if (handler == null) {
            sendNotFound(exchange, requestPath);
            return;
        }

        // Delegate to the matched handler (it handles method validation internally)
        handler.handle(exchange);
    }

    // -------------------------------------------------------------------------
    // Private helpers
    // -------------------------------------------------------------------------

    /**
     * Finds the handler whose registered path is the longest prefix of {@code requestPath}.
     * Returns {@code null} if no registered path is a prefix of the request path.
     */
    private HandlerTemplate findHandler(String requestPath) {
        // handlers is sorted longest-first, so the first match is the longest prefix
        for (Map.Entry<String, HandlerTemplate> entry : handlers.entrySet()) {
            String registeredPath = entry.getKey();
            if (requestPath.startsWith(registeredPath)) {
                return entry.getValue();
            }
        }
        return null;
    }

    /** Adds CORS headers to the response. Called before every response is sent. */
    private void addCorsHeaders(HttpExchange exchange) {
        exchange.getResponseHeaders().set("Access-Control-Allow-Origin",  CORS_ORIGIN);
        exchange.getResponseHeaders().set("Access-Control-Allow-Methods", CORS_METHODS);
        exchange.getResponseHeaders().set("Access-Control-Allow-Headers", CORS_HEADERS);
    }

    /** Sends a 404 ApiError JSON response for an unregistered path. */
    private void sendNotFound(HttpExchange exchange, String requestPath) throws IOException {
        String requestId = UUID.randomUUID().toString();
        String message = "Resource '" + requestPath + "' not found";
        Map<String, Object> errorMap = new ApiError("ResourceNotFoundException", message, requestId).toMap();
        String json = serializer.serialize(errorMap);

        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.getResponseHeaders().set("X-Amzn-RequestId", requestId);
        exchange.sendResponseHeaders(404, body.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(body);
        }
    }
}
