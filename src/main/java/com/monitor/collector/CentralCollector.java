package com.monitor.collector;

import com.monitor.dashboard.RestApiServer;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.sql.SQLException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * CentralCollector — entry point for the monitoring server.
 *
 * Run with: java -jar collector.jar [port]
 *
 * Architecture:
 *  - One main thread runs the accept-loop (listens for new agent connections).
 *  - Each accepted connection is handed to an AgentHandler and submitted to
 *    the ExecutorService thread pool — so the accept-loop is never blocked
 *    by data processing.
 *  - One shared AgentRegistry tracks agent status in memory.
 *  - All metric data is persisted to SQLite via the Database class.
 *
 * Shutdown:
 *  Press Ctrl+C. The shutdown hook gracefully drains the thread pool
 *  (waits up to 10 s for in-flight handlers to finish) then exits.
 */
public class CentralCollector {

    private static final int DEFAULT_PORT       = 9090;
    private static final int THREAD_POOL_SIZE   = 50;   // max concurrent agents

    public static void main(String[] args) throws IOException, SQLException {

        // ── 1. Resolve port (optional CLI arg) ────────────────────────────────
        int port = DEFAULT_PORT;
        if (args.length > 0) {
            try { port = Integer.parseInt(args[0]); }
            catch (NumberFormatException e) {
                System.err.println("Invalid port argument — using default " + DEFAULT_PORT);
            }
        }

        // ── 2. Initialise SQLite schema ───────────────────────────────────────
        Database.init();

        // ── 3. Shared state ───────────────────────────────────────────────────
        AgentRegistry registry = new AgentRegistry();

        // Fixed-size pool: caps the number of simultaneous agent threads.
        // newCachedThreadPool() would allow unbounded threads — dangerous under load.
        ExecutorService pool = Executors.newFixedThreadPool(THREAD_POOL_SIZE);

        // ── 3b. Start the REST API + Web Dashboard server ─────────────────
        try {
            RestApiServer restApi = new RestApiServer(registry);
            restApi.start();
        } catch (IOException e) {
            System.err.println("[CentralCollector] WARNING: Could not start web dashboard: " + e.getMessage());
            System.err.println("[CentralCollector] TCP collector will continue without the web UI.");
        }

        // ── 4. Graceful shutdown hook ─────────────────────────────────────────
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            System.out.println("\n[CentralCollector] Shutting down — draining thread pool...");
            pool.shutdown();
            try {
                if (!pool.awaitTermination(10, TimeUnit.SECONDS)) {
                    pool.shutdownNow();
                }
            } catch (InterruptedException e) {
                pool.shutdownNow();
            }
            System.out.println("[CentralCollector] Bye.");
        }));

        // ── 5. Accept loop ────────────────────────────────────────────────────
        System.out.println("=== Distributed Monitor — Central Collector ===");
        System.out.printf("Listening on port %d  (max %d concurrent agents)%n",
                port, THREAD_POOL_SIZE);
        System.out.println("===============================================");

        try (ServerSocket serverSocket = new ServerSocket(port)) {

            while (!Thread.currentThread().isInterrupted()) {
                // accept() blocks here until an agent connects.
                // It is the ONLY thing the main thread does — delegation is instant.
                Socket clientSocket = serverSocket.accept();

                System.out.printf("[CentralCollector] Accepted connection from %s%n",
                        clientSocket.getRemoteSocketAddress());

                // Submit the handler to the pool — main thread returns to accept()
                pool.submit(new AgentHandler(clientSocket, registry));

                // Log a quick status line so you can see the system is alive
                System.out.printf("[CentralCollector] Active agents: %d / %d total seen%n",
                        registry.onlineCount(), registry.totalAgents());
            }
        }
    }
}
