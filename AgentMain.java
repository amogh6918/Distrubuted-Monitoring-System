package com.monitor.agent;

import com.monitor.common.AgentConfig;
import com.monitor.common.MetricPacket;

import java.io.IOException;
import java.net.InetAddress;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * AgentMain — entry point for an Agent node.
 *
 * Run with: java -jar agent.jar [agentId]
 *
 * What it does:
 *  1. Resolves a unique agentId (hostname by default, or pass as arg).
 *  2. Connects to the Central Collector over TCP.
 *  3. Every METRICS_INTERVAL_MS  → collects and sends a full METRICS packet.
 *  4. Every HEARTBEAT_INTERVAL_MS → sends a lightweight HEARTBEAT packet.
 *  5. If the connection drops, retries every RECONNECT_DELAY_MS seconds.
 *
 * Threading model:
 *  - A ScheduledExecutorService fires two recurring tasks (metrics + heartbeat).
 *  - Both tasks share the same AgentSender (no concurrent writes because the
 *    tasks are submitted to a single-threaded scheduler).
 */
public class AgentMain {

    public static void main(String[] args) throws Exception {

        // ── 1. Resolve agent ID ───────────────────────────────────────────────
        String agentId;
        if (args.length > 0) {
            agentId = args[0];
        } else {
            // Default: use the machine's hostname so each machine auto-identifies.
            agentId = "agent-" + InetAddress.getLocalHost().getHostName();
        }
        System.out.println("=== Distributed Monitor — Agent ===");
        System.out.println("Agent ID : " + agentId);
        System.out.printf("Collector: %s:%d%n", AgentConfig.COLLECTOR_HOST, AgentConfig.COLLECTOR_PORT);
        System.out.println("====================================");

        // ── 2. Build the OSHI metrics collector and the TCP sender ────────────
        MetricsCollector metricsCollector = new MetricsCollector(agentId);
        AgentSender sender = new AgentSender(
                AgentConfig.COLLECTOR_HOST,
                AgentConfig.COLLECTOR_PORT
        );

        // ── 3. Register a shutdown hook to close the socket cleanly ──────────
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            System.out.println("\n[AgentMain] Shutting down...");
            sender.close();
        }));

        // ── 4. Counter so we can calculate when to send heartbeats ───────────
        // heartbeat fires every (HEARTBEAT_INTERVAL_MS / METRICS_INTERVAL_MS) ticks
        long heartbeatEveryN = AgentConfig.HEARTBEAT_INTERVAL_MS / AgentConfig.METRICS_INTERVAL_MS;
        AtomicLong tickCount = new AtomicLong(0);

        // ── 5. Connect (with retry loop) then schedule tasks ─────────────────
        connectWithRetry(sender);

        // Single-threaded scheduler: metrics task and heartbeat task share one thread
        // so there is never concurrent access to the socket writer.
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();

        scheduler.scheduleAtFixedRate(() -> {
            // If the connection dropped, try to reconnect before sending.
            if (!sender.isConnected()) {
                System.out.println("[AgentMain] Connection lost — reconnecting...");
                try { connectWithRetry(sender); }
                catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }

            long tick = tickCount.incrementAndGet();

            // ── Send HEARTBEAT on the correct cadence ─────────────────────
            if (tick % heartbeatEveryN == 0) {
                MetricPacket hb = metricsCollector.heartbeat();
                boolean ok = sender.send(hb);
                System.out.printf("[%s] ♥ HEARTBEAT sent (ok=%b)%n", agentId, ok);
            }

            // ── Collect and send METRICS ──────────────────────────────────
            MetricPacket packet = metricsCollector.collect();
            boolean ok = sender.send(packet);
            System.out.printf("[%s] METRICS  cpu=%.1f%%  ram=%.0fMB/%.0fMB  disk=%.1fGB/%.1fGB  sent=%b%n",
                    agentId,
                    packet.cpuPercent,
                    packet.ramUsedMb, packet.ramTotalMb,
                    packet.diskUsedGb, packet.diskTotalGb,
                    ok);

        }, 0, AgentConfig.METRICS_INTERVAL_MS, TimeUnit.MILLISECONDS);

        // Keep the main thread alive — the scheduler's daemon threads would
        // die otherwise.
        Thread.currentThread().join();
    }

    /**
     * Blocking retry loop — keeps attempting to connect until it succeeds.
     * Sleeps RECONNECT_DELAY_MS between each attempt.
     */
    private static void connectWithRetry(AgentSender sender) throws InterruptedException {
        while (true) {
            try {
                sender.connect();
                return; // success
            } catch (IOException e) {
                System.out.printf("[AgentMain] Cannot connect (%s) — retrying in %ds...%n",
                        e.getMessage(),
                        AgentConfig.RECONNECT_DELAY_MS / 1000);
                Thread.sleep(AgentConfig.RECONNECT_DELAY_MS);
            }
        }
    }
}
