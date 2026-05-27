package com.monitor.collector;

import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;
import com.monitor.common.MetricPacket;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.Socket;

/**
 * AgentHandler — handles one agent's TCP connection for its entire lifetime.
 *
 * One instance of this class is submitted to the ExecutorService for every
 * agent that connects. It runs on a pool thread and loops until the agent
 * disconnects or the server shuts down.
 *
 * Responsibilities:
 *  1. Read JSON lines from the socket.
 *  2. Deserialize each line into a MetricPacket.
 *  3. Update the AgentRegistry (so the server knows the agent is alive).
 *  4. Persist METRICS packets to SQLite via Database.insert().
 *  5. Ignore HEARTBEAT packets (they are only for presence detection).
 *  6. Clean up when the connection closes.
 */
public class AgentHandler implements Runnable {

    private final Socket socket;
    private final AgentRegistry registry;
    private final Gson gson = new Gson();

    /** Populated once we receive the first packet and learn the agentId. */
    private String agentId = "unknown";

    public AgentHandler(Socket socket, AgentRegistry registry) {
        this.socket   = socket;
        this.registry = registry;
    }

    @Override
    public void run() {
        String remoteAddr = socket.getRemoteSocketAddress().toString();
        System.out.printf("[AgentHandler] New connection from %s%n", remoteAddr);

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(socket.getInputStream()))) {

            String line;
            // readLine() blocks until a '\n' arrives, then returns the line.
            // Returns null when the agent closes the connection (EOF).
            while ((line = reader.readLine()) != null) {

                if (line.isBlank()) continue; // skip accidental empty lines

                try {
                    MetricPacket packet = gson.fromJson(line, MetricPacket.class);

                    if (packet == null || packet.agentId == null) {
                        System.err.println("[AgentHandler] Malformed packet (null) — skipping.");
                        continue;
                    }

                    // ── First packet: register the agent ─────────────────────
                    if ("unknown".equals(agentId)) {
                        agentId = packet.agentId;
                        System.out.printf("[AgentHandler] Agent identified: %s%n", agentId);
                    }

                    // ── Always update last-seen time ──────────────────────────
                    registry.touch(agentId);

                    // ── Route by packet type ──────────────────────────────────
                    if (MetricPacket.TYPE_METRICS.equals(packet.type)) {
                        Database.insert(packet);
                        System.out.printf("  [%s] cpu=%.1f%%  ram=%.0fMB  disk=%.1fGB%n",
                                agentId, packet.cpuPercent,
                                packet.ramUsedMb, packet.diskUsedGb);

                    } else if (MetricPacket.TYPE_HEARTBEAT.equals(packet.type)) {
                        System.out.printf("  [%s] ♥ heartbeat%n", agentId);

                    } else {
                        System.err.printf("[AgentHandler] Unknown packet type: %s%n", packet.type);
                    }

                } catch (JsonSyntaxException e) {
                    System.err.printf("[AgentHandler] JSON parse error: %s  raw=%s%n",
                            e.getMessage(), line);
                } catch (Exception e) {
                    System.err.printf("[AgentHandler] Error processing packet: %s%n",
                            e.getMessage());
                }
            }

        } catch (IOException e) {
            System.err.printf("[AgentHandler] IO error for %s: %s%n", agentId, e.getMessage());
        } finally {
            // Agent disconnected — clean up regardless of how we got here
            registry.remove(agentId);
            System.out.printf("[AgentHandler] Agent disconnected: %s (%s)%n", agentId, remoteAddr);
            try { socket.close(); } catch (IOException ignored) {}
        }
    }
}
