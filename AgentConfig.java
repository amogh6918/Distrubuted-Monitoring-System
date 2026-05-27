package com.monitor.common;

/**
 * AgentConfig — all tuneable parameters for an Agent node.
 *
 * In a real project you would load these from a .properties file or
 * environment variables. Here they are plain constants so you can see
 * exactly which values drive the system.
 */
public class AgentConfig {

    /** Hostname or IP of the Central Collector server */
    public static final String COLLECTOR_HOST = "localhost";

    /** TCP port the Collector listens on */
    public static final int COLLECTOR_PORT = 9090;

    /**
     * How often the agent sends a full METRICS packet (milliseconds).
     * 5 000 ms = every 5 seconds.
     */
    public static final long METRICS_INTERVAL_MS = 5_000;

    /**
     * How often the agent sends a lightweight HEARTBEAT packet (milliseconds).
     * 30 000 ms = every 30 seconds.
     */
    public static final long HEARTBEAT_INTERVAL_MS = 30_000;

    /**
     * How long the agent waits before retrying a lost connection (milliseconds).
     * Exponential back-off is a better approach in production, but a fixed
     * delay is easier to understand for a learning project.
     */
    public static final long RECONNECT_DELAY_MS = 5_000;

    /**
     * CPU measurement window (milliseconds).
     * OSHI samples CPU usage over this interval — higher = more accurate,
     * but slows down startup slightly.
     */
    public static final long CPU_SAMPLE_WINDOW_MS = 500;

    private AgentConfig() {} // utility class — no instances
}
