package com.monitor.dashboard;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.monitor.collector.AgentRegistry;
import com.monitor.collector.Database;
import com.monitor.common.MetricPacket;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.Executors;

/**
 * RestApiServer — lightweight embedded HTTP server for the web dashboard.
 *
 * Uses com.sun.net.httpserver.HttpServer (built into JDK 17+).
 * No external dependencies required.
 *
 * Endpoints:
 *   GET /api/agents          → all agents with latest metrics + online/offline
 *   GET /api/metrics/latest  → latest metric per agent
 *   GET /api/metrics/history?agent=X&limit=N → last N readings for agent X
 *   GET /*                   → serves static files (HTML/CSS/JS dashboard)
 */
public class RestApiServer {

    private static final int DEFAULT_HTTP_PORT = 8080;
    private final HttpServer server;
    private final AgentRegistry registry;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();

    public RestApiServer(AgentRegistry registry) throws IOException {
        this(registry, DEFAULT_HTTP_PORT);
    }

    public RestApiServer(AgentRegistry registry, int port) throws IOException {
        this.registry = registry;
        this.server = HttpServer.create(new InetSocketAddress(port), 0);

        // API endpoints
        server.createContext("/api/agents", this::handleAgents);
        server.createContext("/api/metrics/latest", this::handleMetricsLatest);
        server.createContext("/api/metrics/history", this::handleMetricsHistory);

        // Static file serving (must be last — catches everything else)
        server.createContext("/", this::handleStatic);

        server.setExecutor(Executors.newFixedThreadPool(4));
    }

    public void start() {
        server.start();
        System.out.printf("[RestApiServer] Web dashboard available at http://localhost:%d%n",
                server.getAddress().getPort());
    }

    // ── API: /api/agents ────────────────────────────────────────────────────────

    private void handleAgents(HttpExchange exchange) throws IOException {
        setCors(exchange);
        if ("OPTIONS".equals(exchange.getRequestMethod())) { sendEmpty(exchange, 204); return; }

        try {
            List<MetricPacket> latestPerAgent = Database.getLatestPerAgent();
            Map<String, String> statusMap = registry.getStatusMap();

            List<Map<String, Object>> agents = new ArrayList<>();
            for (MetricPacket p : latestPerAgent) {
                Map<String, Object> agent = new LinkedHashMap<>();
                agent.put("agentId", p.agentId);
                agent.put("status", statusMap.getOrDefault(p.agentId, "OFFLINE"));
                agent.put("timestamp", p.timestamp);
                agent.put("cpuPercent", p.cpuPercent);
                agent.put("ramUsedMb", p.ramUsedMb);
                agent.put("ramTotalMb", p.ramTotalMb);
                agent.put("diskUsedGb", p.diskUsedGb);
                agent.put("diskTotalGb", p.diskTotalGb);
                agent.put("ramUsedPercent", p.ramUsedPercent());
                agent.put("diskUsedPercent", p.diskUsedPercent());
                agents.add(agent);
            }

            sendJson(exchange, 200, agents);
        } catch (SQLException e) {
            sendJson(exchange, 500, Map.of("error", e.getMessage()));
        }
    }

    // ── API: /api/metrics/latest ─────────────────────────────────────────────────

    private void handleMetricsLatest(HttpExchange exchange) throws IOException {
        setCors(exchange);
        if ("OPTIONS".equals(exchange.getRequestMethod())) { sendEmpty(exchange, 204); return; }

        try {
            List<MetricPacket> latest = Database.getLatestPerAgent();
            sendJson(exchange, 200, latest);
        } catch (SQLException e) {
            sendJson(exchange, 500, Map.of("error", e.getMessage()));
        }
    }

    // ── API: /api/metrics/history ────────────────────────────────────────────────

    private void handleMetricsHistory(HttpExchange exchange) throws IOException {
        setCors(exchange);
        if ("OPTIONS".equals(exchange.getRequestMethod())) { sendEmpty(exchange, 204); return; }

        Map<String, String> params = parseQuery(exchange.getRequestURI().getQuery());
        String agentId = params.getOrDefault("agent", "");
        int limit = 50;
        try { limit = Integer.parseInt(params.getOrDefault("limit", "50")); }
        catch (NumberFormatException ignored) {}

        if (agentId.isEmpty()) {
            sendJson(exchange, 400, Map.of("error", "Missing 'agent' query parameter"));
            return;
        }

        try {
            List<MetricPacket> history = Database.getLatest(agentId, limit);
            sendJson(exchange, 200, history);
        } catch (SQLException e) {
            sendJson(exchange, 500, Map.of("error", e.getMessage()));
        }
    }

    // ── Static file serving ─────────────────────────────────────────────────────

    private void handleStatic(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        if ("/".equals(path)) path = "/index.html";

        // Load from classpath (resources/static/)
        String resourcePath = "/static" + path;
        InputStream is = getClass().getResourceAsStream(resourcePath);

        if (is == null) {
            // Fallback: try loading from file system for development
            String fsPath = "src/main/resources/static" + path;
            File file = new File(fsPath);
            if (file.exists() && file.isFile()) {
                is = new FileInputStream(file);
            }
        }

        if (is == null) {
            String notFound = "404 Not Found";
            exchange.sendResponseHeaders(404, notFound.length());
            exchange.getResponseBody().write(notFound.getBytes());
            exchange.getResponseBody().close();
            return;
        }

        byte[] bytes = is.readAllBytes();
        is.close();

        String contentType = guessContentType(path);
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.getResponseBody().close();
    }

    // ── Utility methods ─────────────────────────────────────────────────────────

    private void setCors(HttpExchange exchange) {
        exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        exchange.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, OPTIONS");
        exchange.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type");
    }

    private void sendJson(HttpExchange exchange, int status, Object data) throws IOException {
        String json = gson.toJson(data);
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.getResponseBody().close();
    }

    private void sendEmpty(HttpExchange exchange, int status) throws IOException {
        exchange.sendResponseHeaders(status, -1);
        exchange.getResponseBody().close();
    }

    private Map<String, String> parseQuery(String query) {
        Map<String, String> params = new HashMap<>();
        if (query == null || query.isEmpty()) return params;
        for (String pair : query.split("&")) {
            String[] kv = pair.split("=", 2);
            if (kv.length == 2) {
                params.put(kv[0], java.net.URLDecoder.decode(kv[1], StandardCharsets.UTF_8));
            }
        }
        return params;
    }

    private String guessContentType(String path) {
        if (path.endsWith(".html")) return "text/html; charset=utf-8";
        if (path.endsWith(".css"))  return "text/css; charset=utf-8";
        if (path.endsWith(".js"))   return "application/javascript; charset=utf-8";
        if (path.endsWith(".json")) return "application/json; charset=utf-8";
        if (path.endsWith(".png"))  return "image/png";
        if (path.endsWith(".svg"))  return "image/svg+xml";
        if (path.endsWith(".ico"))  return "image/x-icon";
        return "application/octet-stream";
    }
}
