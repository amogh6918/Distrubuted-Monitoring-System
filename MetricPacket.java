package com.monitor.common;

/**
 * MetricPacket — the single unit of data that flows from Agent → Collector.
 *
 * Serialized as a one-line JSON string over TCP so the server can use
 * readLine() to delimit packets cleanly.
 *
 * Example JSON:
 * {"agentId":"agent-web-01","type":"METRICS","timestamp":1712580000000,
 *  "cpuPercent":34.2,"ramUsedMb":3812.5,"diskUsedGb":48.7}
 */
public class MetricPacket {

    // ── Packet types ───────────────────────────────────────────────────────────
    public static final String TYPE_METRICS    = "METRICS";
    public static final String TYPE_HEARTBEAT  = "HEARTBEAT";

    // ── Fields ─────────────────────────────────────────────────────────────────
    /** Unique name of the reporting agent, e.g. "agent-web-01" */
    public String agentId;

    /** Either TYPE_METRICS or TYPE_HEARTBEAT */
    public String type;

    /** Unix epoch in milliseconds — System.currentTimeMillis() */
    public long timestamp;

    /** System-wide CPU usage 0.0–100.0 */
    public double cpuPercent;

    /** RAM currently in use, in megabytes */
    public double ramUsedMb;

    /** Total RAM on the machine, in megabytes */
    public double ramTotalMb;

    /** Disk space used on the primary partition, in gigabytes */
    public double diskUsedGb;

    /** Total disk capacity on the primary partition, in gigabytes */
    public double diskTotalGb;

    // ── Constructors ───────────────────────────────────────────────────────────
    /** No-arg constructor required by Gson */
    public MetricPacket() {}

    /** Full constructor for convenience */
    public MetricPacket(String agentId, String type, long timestamp,
                        double cpuPercent,
                        double ramUsedMb, double ramTotalMb,
                        double diskUsedGb, double diskTotalGb) {
        this.agentId     = agentId;
        this.type        = type;
        this.timestamp   = timestamp;
        this.cpuPercent  = cpuPercent;
        this.ramUsedMb   = ramUsedMb;
        this.ramTotalMb  = ramTotalMb;
        this.diskUsedGb  = diskUsedGb;
        this.diskTotalGb = diskTotalGb;
    }

    // ── Helpers ────────────────────────────────────────────────────────────────
    public double ramUsedPercent() {
        return ramTotalMb == 0 ? 0 : (ramUsedMb / ramTotalMb) * 100.0;
    }

    public double diskUsedPercent() {
        return diskTotalGb == 0 ? 0 : (diskUsedGb / diskTotalGb) * 100.0;
    }

    @Override
    public String toString() {
        return String.format("[%s] cpu=%.1f%% ram=%.1f%% disk=%.1f%%",
                agentId, cpuPercent, ramUsedPercent(), diskUsedPercent());
    }
}
