package com.monitor.collector;

import com.monitor.common.MetricPacket;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

/**
 * Database — thin SQLite wrapper used by the Central Collector.
 *
 * Schema:
 *   metrics  (id, agent_id, timestamp, cpu_percent, ram_used_mb,
 *             ram_total_mb, disk_used_gb, disk_total_gb)
 *
 * SQLite is a file-based, zero-install database — perfect for a student
 * project because there is nothing to start or configure. All data lives in
 * a single file (monitor.db) in the working directory.
 *
 * Thread safety:
 *   Every public method opens its own Connection from the pool and closes it
 *   in a try-with-resources block, so multiple AgentHandler threads can call
 *   insert() concurrently without sharing a Connection object.
 *   (SQLite's WAL mode handles the actual locking on the file side.)
 */
public class Database {

    /** Path to the SQLite database file. Created automatically if absent. */
    private static final String DB_URL = "jdbc:sqlite:monitor.db";

    // ── Initialisation ─────────────────────────────────────────────────────────

    /**
     * Creates the metrics table if it does not exist yet.
     * Call once at Collector startup before any insert/query.
     */
    public static void init() throws SQLException {
        try (Connection conn = DriverManager.getConnection(DB_URL);
             Statement stmt = conn.createStatement()) {

            // Enable WAL mode so readers don't block writers (important with threads)
            stmt.execute("PRAGMA journal_mode=WAL;");

            stmt.execute("""
                CREATE TABLE IF NOT EXISTS metrics (
                    id            INTEGER PRIMARY KEY AUTOINCREMENT,
                    agent_id      TEXT    NOT NULL,
                    timestamp     INTEGER NOT NULL,
                    cpu_percent   REAL    NOT NULL,
                    ram_used_mb   REAL    NOT NULL,
                    ram_total_mb  REAL    NOT NULL,
                    disk_used_gb  REAL    NOT NULL,
                    disk_total_gb REAL    NOT NULL
                );
            """);

            // Index makes queries like "latest 20 rows for agent X" fast
            stmt.execute("""
                CREATE INDEX IF NOT EXISTS idx_agent_time
                    ON metrics (agent_id, timestamp DESC);
            """);

            System.out.println("[Database] Initialised → monitor.db");
        }
    }

    // ── Write ──────────────────────────────────────────────────────────────────

    /**
     * Inserts a MetricPacket row. Called by AgentHandler for every METRICS packet.
     * HEARTBEAT packets are not persisted (they carry no metric data).
     */
    public static void insert(MetricPacket p) throws SQLException {
        String sql = """
            INSERT INTO metrics
                (agent_id, timestamp, cpu_percent, ram_used_mb,
                 ram_total_mb, disk_used_gb, disk_total_gb)
            VALUES (?, ?, ?, ?, ?, ?, ?);
        """;

        try (Connection conn = DriverManager.getConnection(DB_URL);
             PreparedStatement ps = conn.prepareStatement(sql)) {

            ps.setString(1, p.agentId);
            ps.setLong(  2, p.timestamp);
            ps.setDouble(3, p.cpuPercent);
            ps.setDouble(4, p.ramUsedMb);
            ps.setDouble(5, p.ramTotalMb);
            ps.setDouble(6, p.diskUsedGb);
            ps.setDouble(7, p.diskTotalGb);
            ps.executeUpdate();
        }
    }

    // ── Read ───────────────────────────────────────────────────────────────────

    /**
     * Returns the N most recent rows for a given agent, newest first.
     * Used by the CLI/JavaFX dashboard to display live data.
     */
    public static List<MetricPacket> getLatest(String agentId, int limit) throws SQLException {
        String sql = """
            SELECT agent_id, timestamp, cpu_percent, ram_used_mb,
                   ram_total_mb, disk_used_gb, disk_total_gb
            FROM   metrics
            WHERE  agent_id = ?
            ORDER  BY timestamp DESC
            LIMIT  ?;
        """;

        List<MetricPacket> results = new ArrayList<>();
        try (Connection conn = DriverManager.getConnection(DB_URL);
             PreparedStatement ps = conn.prepareStatement(sql)) {

            ps.setString(1, agentId);
            ps.setInt(   2, limit);

            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                MetricPacket p = new MetricPacket();
                p.agentId      = rs.getString("agent_id");
                p.timestamp    = rs.getLong(  "timestamp");
                p.cpuPercent   = rs.getDouble("cpu_percent");
                p.ramUsedMb    = rs.getDouble("ram_used_mb");
                p.ramTotalMb   = rs.getDouble("ram_total_mb");
                p.diskUsedGb   = rs.getDouble("disk_used_gb");
                p.diskTotalGb  = rs.getDouble("disk_total_gb");
                results.add(p);
            }
        }
        return results;
    }

    /**
     * Returns distinct agent IDs that have sent data in the last {@code windowMs}
     * milliseconds. Used by the dashboard to auto-discover agents.
     */
    public static List<String> getActiveAgents(long windowMs) throws SQLException {
        String sql = """
            SELECT DISTINCT agent_id
            FROM   metrics
            WHERE  timestamp >= ?
            ORDER  BY agent_id;
        """;

        List<String> agents = new ArrayList<>();
        try (Connection conn = DriverManager.getConnection(DB_URL);
             PreparedStatement ps = conn.prepareStatement(sql)) {

            ps.setLong(1, System.currentTimeMillis() - windowMs);
            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                agents.add(rs.getString("agent_id"));
            }
        }
        return agents;
    }

    /**
     * Returns the single most recent MetricPacket for every known agent.
     * Handy for a "status overview" view.
     */
    public static List<MetricPacket> getLatestPerAgent() throws SQLException {
        String sql = """
            SELECT m.agent_id, m.timestamp, m.cpu_percent,
                   m.ram_used_mb, m.ram_total_mb,
                   m.disk_used_gb, m.disk_total_gb
            FROM   metrics m
            INNER JOIN (
                SELECT agent_id, MAX(timestamp) AS max_ts
                FROM   metrics
                GROUP  BY agent_id
            ) latest ON m.agent_id = latest.agent_id
                     AND m.timestamp = latest.max_ts;
        """;

        List<MetricPacket> results = new ArrayList<>();
        try (Connection conn = DriverManager.getConnection(DB_URL);
             Statement stmt = conn.createStatement()) {

            ResultSet rs = stmt.executeQuery(sql);
            while (rs.next()) {
                MetricPacket p = new MetricPacket();
                p.agentId      = rs.getString("agent_id");
                p.timestamp    = rs.getLong(  "timestamp");
                p.cpuPercent   = rs.getDouble("cpu_percent");
                p.ramUsedMb    = rs.getDouble("ram_used_mb");
                p.ramTotalMb   = rs.getDouble("ram_total_mb");
                p.diskUsedGb   = rs.getDouble("disk_used_gb");
                p.diskTotalGb  = rs.getDouble("disk_total_gb");
                results.add(p);
            }
        }
        return results;
    }

    private Database() {} // utility class
}
