package com.monitor.collector;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * AgentRegistry — tracks the last-seen timestamp of every connected agent.
 *
 * Rules:
 *  - An agent is ONLINE  if its last activity was within TIMEOUT_MS.
 *  - An agent is OFFLINE if it has not been heard from for longer than that.
 *
 * Thread safety:
 *  ConcurrentHashMap means AgentHandler threads can call touch() concurrently
 *  without any explicit synchronization.
 */
public class AgentRegistry {

    /** Agent is considered OFFLINE after this many milliseconds of silence. */
    private static final long TIMEOUT_MS = 60_000; // 60 seconds

    /** agentId → last contact time (epoch millis) */
    private final ConcurrentHashMap<String, Long> lastSeen = new ConcurrentHashMap<>();

    // ── Called by AgentHandler ─────────────────────────────────────────────────

    /**
     * Record that we just received a packet (METRICS or HEARTBEAT) from this agent.
     */
    public void touch(String agentId) {
        lastSeen.put(agentId, System.currentTimeMillis());
    }

    /**
     * Remove an agent entry when its socket connection closes.
     * The agent will still appear in the DB (historic data stays), but it will
     * no longer show as "connected".
     */
    public void remove(String agentId) {
        lastSeen.remove(agentId);
    }

    // ── Status queries ─────────────────────────────────────────────────────────

    public boolean isOnline(String agentId) {
        Long ts = lastSeen.get(agentId);
        if (ts == null) return false;
        return (System.currentTimeMillis() - ts) < TIMEOUT_MS;
    }

    /** Returns all agent IDs currently tracked (including recently disconnected). */
    public Set<String> getAllAgents() {
        return lastSeen.keySet();
    }

    /**
     * Returns a snapshot map of { agentId → "ONLINE" | "OFFLINE" }
     * for display in the dashboard.
     */
    public Map<String, String> getStatusMap() {
        Map<String, String> result = new HashMap<>();
        for (Map.Entry<String, Long> entry : lastSeen.entrySet()) {
            String status = isOnline(entry.getKey()) ? "ONLINE" : "OFFLINE";
            result.put(entry.getKey(), status);
        }
        return result;
    }

    /** Returns total number of agents seen since the collector started. */
    public int totalAgents() {
        return lastSeen.size();
    }

    /** Returns count of currently ONLINE agents. */
    public long onlineCount() {
        return lastSeen.keySet().stream().filter(this::isOnline).count();
    }
}
