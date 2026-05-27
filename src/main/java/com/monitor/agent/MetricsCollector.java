package com.monitor.agent;

import com.monitor.common.AgentConfig;
import com.monitor.common.MetricPacket;
import oshi.SystemInfo;
import oshi.hardware.CentralProcessor;
import oshi.hardware.GlobalMemory;
import oshi.software.os.OSFileStore;
import oshi.software.os.OperatingSystem;

import java.util.List;

/**
 * MetricsCollector — thin wrapper around the OSHI library.
 *
 * OSHI (Operating System and Hardware Information) lets you read real
 * hardware stats in pure Java without any native JNI code of your own.
 *
 * Usage:
 *   MetricsCollector mc = new MetricsCollector("agent-web-01");
 *   MetricPacket packet  = mc.collect();
 */
public class MetricsCollector {

    private final String agentId;
    private final SystemInfo systemInfo;
    private final CentralProcessor processor;
    private final GlobalMemory memory;
    private final OperatingSystem os;

    // OSHI needs two ticks snapshots to compute CPU %; store the previous one.
    private long[] prevTicks;

    public MetricsCollector(String agentId) {
        this.agentId    = agentId;
        this.systemInfo = new SystemInfo();
        this.processor  = systemInfo.getHardware().getProcessor();
        this.memory     = systemInfo.getHardware().getMemory();
        this.os         = systemInfo.getOperatingSystem();

        // Take an initial tick snapshot so the first real reading is accurate.
        this.prevTicks  = processor.getSystemCpuLoadTicks();
    }

    /**
     * Collect a full METRICS packet.
     *
     * CPU measurement requires a short sleep between two tick snapshots —
     * OSHI handles the sleep internally when you pass a non-zero delay.
     * We use the configured sample window (default 500 ms).
     */
    public MetricPacket collect() {
        double cpu      = getCpuPercent();
        double ramUsed  = getRamUsedMb();
        double ramTotal = getRamTotalMb();
        double diskUsed = getDiskUsedGb();
        double diskTotal= getDiskTotalGb();

        return new MetricPacket(
                agentId,
                MetricPacket.TYPE_METRICS,
                System.currentTimeMillis(),
                cpu,
                ramUsed, ramTotal,
                diskUsed, diskTotal
        );
    }

    /**
     * Build a lightweight HEARTBEAT packet.
     * Metric fields are zero — the server only needs to see this to know
     * the agent is still alive.
     */
    public MetricPacket heartbeat() {
        return new MetricPacket(
                agentId,
                MetricPacket.TYPE_HEARTBEAT,
                System.currentTimeMillis(),
                0, 0, 0, 0, 0
        );
    }

    // ── Private helpers ────────────────────────────────────────────────────────

    /**
     * Returns system-wide CPU utilisation as a percentage (0–100).
     *
     * OSHI computes this by comparing two arrays of CPU ticks
     * (user, nice, system, idle, …) taken at different moments.
     * We keep prevTicks as instance state so we can call this repeatedly.
     */
    private double getCpuPercent() {
        // getSystemCpuLoadBetweenTicks sleeps internally for the window duration
        double load = processor.getSystemCpuLoadBetweenTicks(prevTicks) * 100.0;
        prevTicks   = processor.getSystemCpuLoadTicks(); // update for next call
        return Math.round(load * 10.0) / 10.0;           // 1 decimal place
    }

    /** Returns RAM currently in use, converted from bytes to MB. */
    private double getRamUsedMb() {
        long usedBytes = memory.getTotal() - memory.getAvailable();
        return Math.round((usedBytes / 1_048_576.0) * 10.0) / 10.0;
    }

    /** Returns total installed RAM in MB. */
    private double getRamTotalMb() {
        return Math.round((memory.getTotal() / 1_048_576.0) * 10.0) / 10.0;
    }

    /**
     * Returns disk space used on the largest file store (primary partition),
     * converted from bytes to GB.
     */
    private double getDiskUsedGb() {
        OSFileStore fs = getPrimaryFileStore();
        if (fs == null) return 0;
        long usedBytes = fs.getTotalSpace() - fs.getFreeSpace();
        return Math.round((usedBytes / 1_073_741_824.0) * 100.0) / 100.0;
    }

    /** Returns total disk capacity on the primary partition in GB. */
    private double getDiskTotalGb() {
        OSFileStore fs = getPrimaryFileStore();
        if (fs == null) return 0;
        return Math.round((fs.getTotalSpace() / 1_073_741_824.0) * 100.0) / 100.0;
    }

    /**
     * Picks the file store with the most total space — a reasonable proxy
     * for "the main disk" on most systems.
     */
    private OSFileStore getPrimaryFileStore() {
        List<OSFileStore> stores = os.getFileSystem().getFileStores();
        return stores.stream()
                .max(java.util.Comparator.comparingLong(OSFileStore::getTotalSpace))
                .orElse(null);
    }
}
