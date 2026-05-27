package com.monitor.dashboard;

import com.monitor.collector.Database;
import com.monitor.common.MetricPacket;

import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Scanner;

/**
 * CLIDashboard — a terminal dashboard that polls SQLite every 2 seconds
 * and prints a formatted status table.
 *
 * Run this from the same machine as the Collector (it reads monitor.db directly).
 *
 * How to run:
 *   java -cp collector.jar com.monitor.dashboard.CLIDashboard
 *
 * Commands (type and press Enter):
 *   q  — quit
 *   h  — show last 10 rows for a specific agent
 *   (anything else refreshes the table immediately)
 */
public class CLIDashboard {

    // ANSI escape codes for coloured terminal output
    private static final String RESET  = "\u001B[0m";
    private static final String GREEN  = "\u001B[32m";
    private static final String YELLOW = "\u001B[33m";
    private static final String RED    = "\u001B[31m";
    private static final String CYAN   = "\u001B[36m";
    private static final String BOLD   = "\u001B[1m";

    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());

    /** Poll interval in milliseconds */
    private static final long POLL_MS = 2_000;

    public static void main(String[] args) throws Exception {

        System.out.println(BOLD + "=== Distributed Monitor — CLI Dashboard ===" + RESET);
        System.out.println("Polling monitor.db every 2 seconds.  Type 'q' to quit, 'h' for history.");
        System.out.println();

        // Background thread polls the DB and reprints the table
        Thread poller = new Thread(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    printDashboard();
                    Thread.sleep(POLL_MS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (SQLException e) {
                    System.err.println("DB error: " + e.getMessage());
                }
            }
        });
        poller.setDaemon(true); // dies when main exits
        poller.start();

        // Main thread handles interactive commands
        Scanner scanner = new Scanner(System.in);
        while (scanner.hasNextLine()) {
            String cmd = scanner.nextLine().trim().toLowerCase();
            if ("q".equals(cmd)) {
                System.out.println("Goodbye.");
                System.exit(0);
            } else if ("h".equals(cmd)) {
                System.out.print("Enter agent ID: ");
                String agentId = scanner.nextLine().trim();
                printHistory(agentId, 10);
            }
            // any other input: the poller will refresh on next cycle
        }
    }

    // ── Rendering ──────────────────────────────────────────────────────────────

    /**
     * Clears the screen and prints one row per agent showing their latest metrics.
     */
    private static void printDashboard() throws SQLException {
        List<MetricPacket> latest = Database.getLatestPerAgent();

        // Move cursor to top-left without clearing (flicker-free on most terminals)
        System.out.print("\033[H\033[2J");
        System.out.flush();

        System.out.println(BOLD + CYAN
                + "╔══════════════════════════════════════════════════════════════════════╗"
                + RESET);
        System.out.println(BOLD + CYAN
                + "║         DISTRIBUTED MONITOR  —  " + TIME_FMT.format(Instant.now())
                + "                          ║"
                + RESET);
        System.out.println(BOLD + CYAN
                + "╚══════════════════════════════════════════════════════════════════════╝"
                + RESET);

        if (latest.isEmpty()) {
            System.out.println("\n  No agents have reported yet. Start an agent node.\n");
            return;
        }

        // Header row
        System.out.printf("%n  %-22s  %-8s  %-18s  %-18s  %-12s%n",
                "AGENT", "CPU %", "RAM (used/total)", "DISK (used/total)", "LAST SEEN");
        System.out.println("  " + "─".repeat(86));

        for (MetricPacket p : latest) {
            String cpu  = colourPercent(p.cpuPercent);
            String ram  = String.format("%.0fMB/%.0fMB", p.ramUsedMb, p.ramTotalMb);
            String disk = String.format("%.1fGB/%.1fGB", p.diskUsedGb, p.diskTotalGb);
            String time = TIME_FMT.format(Instant.ofEpochMilli(p.timestamp));

            // ANSI escape codes have invisible characters that break printf %-Ns padding,
            // so we pad manually: desired visible width + extra chars for ANSI codes.
            int ansiExtra = ansiLen(cpu);
            System.out.printf("  %-22s  %s  %-18s  %-18s  %s%n",
                    p.agentId,
                    padRight(cpu, 8 + ansiExtra),
                    ram,
                    disk,
                    time);
        }

        System.out.printf("%n  %d agent(s) reporting.  Commands: [h]istory  [q]uit%n", latest.size());
    }

    /**
     * Prints the last {@code n} rows for a given agent as a scrolling table.
     */
    private static void printHistory(String agentId, int n) throws SQLException {
        List<MetricPacket> rows = Database.getLatest(agentId, n);
        if (rows.isEmpty()) {
            System.out.printf("No data found for agent '%s'.%n", agentId);
            return;
        }

        System.out.printf("%n  Last %d records for %s%n", rows.size(), agentId);
        System.out.printf("  %-10s  %-8s  %-10s  %-10s%n", "TIME", "CPU %", "RAM MB", "DISK GB");
        System.out.println("  " + "─".repeat(50));

        for (MetricPacket p : rows) {
            System.out.printf("  %-10s  %-8.1f  %-10.0f  %-10.1f%n",
                    TIME_FMT.format(Instant.ofEpochMilli(p.timestamp)),
                    p.cpuPercent,
                    p.ramUsedMb,
                    p.diskUsedGb);
        }
        System.out.println();
    }

    // ── Helpers ────────────────────────────────────────────────────────────────

    /**
     * Returns a coloured percentage string:
     *   green  < 60%
     *   yellow 60–85%
     *   red    > 85%
     */
    private static String colourPercent(double pct) {
        String color = pct > 85 ? RED : pct > 60 ? YELLOW : GREEN;
        return color + String.format("%.1f%%", pct) + RESET;
    }

    private static String ansiWrap(String ansiStr, String text) { return ansiStr; }

    /** Length of an ANSI escape sequence (for printf padding correction). */
    private static int ansiLen(String s) {
        // Each colour change adds invisible escape characters; we compensate.
        return s.length() - s.replaceAll("\u001B\\[[;\\d]*m", "").length();
    }

    private static String padRight(String s, int width) {
        if (s.length() >= width) return s;
        return s + " ".repeat(width - s.length());
    }
}
