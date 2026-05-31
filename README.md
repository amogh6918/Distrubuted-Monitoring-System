# Distributed Monitoring System — Java

A full end-to-end distributed system project for 2nd-year engineering students.
Covers TCP/IP sockets, multi-threading, JSON serialisation, SQLite persistence,
and a live CLI dashboard.

---

## Project Structure

```
distributed-monitor/
├── pom.xml                          ← Maven build file (dependencies)
└── src/main/java/com/monitor/
    ├── common/
    │   ├── MetricPacket.java        ← Shared data model (agent ↔ collector)
    │   └── AgentConfig.java         ← Tunable constants (host, port, intervals)
    ├── agent/
    │   ├── AgentMain.java           ← Agent entry point (run on each machine)
    │   ├── MetricsCollector.java    ← OSHI wrapper: reads CPU / RAM / Disk
    │   └── AgentSender.java         ← TCP socket: serialises + sends packets
    ├── collector/
    │   ├── CentralCollector.java    ← Server entry point (ServerSocket + pool)
    │   ├── AgentHandler.java        ← Runnable: handles one agent connection
    │   ├── AgentRegistry.java       ← ConcurrentHashMap: ONLINE/OFFLINE status
    │   └── Database.java            ← SQLite: init, insert, query helpers
    └── dashboard/
        └── CLIDashboard.java        ← Terminal dashboard: polls DB every 2 s
```

---

## Prerequisites

| Tool        | Version  | Why                            |
|-------------|----------|--------------------------------|
| Java JDK    | 17+      | Text blocks, records           |
| Apache Maven| 3.8+     | Dependency management, fat JARs|

---

## Build

```bash
# Clone / unzip the project, then:
cd distributed-monitor
mvn clean package -q

# Two fat JARs are produced in target/:
#   target/collector.jar   ← the server
#   target/agent.jar       ← the agent (copy to each machine you want to monitor)
```

---

## Run

### Step 1 — Start the Collector (server)

```bash
java -jar target/collector.jar
# Optional: pass a custom port
java -jar target/collector.jar 9090
```

You should see:
```
=== Distributed Monitor — Central Collector ===
Listening on port 9090  (max 50 concurrent agents)
[Database] Initialised → monitor.db
```

### Step 2 — Start one or more Agents

Open a new terminal for each agent (or run on a different machine — change
`COLLECTOR_HOST` in `AgentConfig.java` to the server's IP first).

```bash
# Default agent ID = hostname
java -jar target/agent.jar

# Custom agent ID
java -jar target/agent.jar my-laptop
```

You should see:
```
=== Distributed Monitor — Agent ===
Agent ID : agent-MacBook-Pro
Collector: localhost:9090
[AgentSender] Connected to localhost:9090
[agent-MacBook-Pro] METRICS  cpu=12.3%  ram=7204MB/16384MB  disk=45.2GB/500.0GB  sent=true
```

### Step 3 — View the CLI Dashboard

```bash
java -cp target/collector.jar com.monitor.dashboard.CLIDashboard
```

```
╔══════════════════════════════════════════════════════════════════════╗
║         DISTRIBUTED MONITOR  —  14:32:05                            ║
╚══════════════════════════════════════════════════════════════════════╝

  AGENT                  CPU %     RAM (used/total)  DISK (used/total)  LAST SEEN
  ────────────────────────────────────────────────────────────────────────────────
  agent-MacBook-Pro      12.3%     7204MB/16384MB    45.2GB/500.0GB     14:32:04
  agent-web-server       45.7%     3812MB/8192MB     12.1GB/80.0GB      14:32:03

  2 agent(s) reporting.  Commands: [h]istory  [q]uit
```

---

## How it Works — Key Concepts

### 1. TCP Socket Communication

```
Agent                           Collector
  │                                │
  │──── new Socket(host, port) ───►│  serverSocket.accept()
  │                                │
  │──── println(json + "\n") ─────►│  readLine()  [AgentHandler thread]
  │──── println(json + "\n") ─────►│  readLine()
  │         every 5 seconds        │
  │──── println(heartbeat) ───────►│  readLine()  (every 30 s)
  │                                │
  │  (socket closes on exit)  ─── EOF ───► handler exits
```

### 2. Thread Pool Pattern

```java
ExecutorService pool = Executors.newFixedThreadPool(50);

while (true) {
    Socket s = serverSocket.accept();   // main thread blocks here
    pool.submit(new AgentHandler(s));   // hand off immediately
}
// Main thread returns to accept() in microseconds.
// AgentHandler runs on a pool thread for as long as the agent is connected.
```

### 3. JSON Packet (one line = one packet)

```json
{"agentId":"agent-web-01","type":"METRICS","timestamp":1712580000000,
 "cpuPercent":34.2,"ramUsedMb":3812.5,"ramTotalMb":8192.0,
 "diskUsedGb":12.1,"diskTotalGb":80.0}
```

`PrintWriter.println(json)` appends `\n` on the sender.  
`BufferedReader.readLine()` reads until `\n` on the receiver.  
→ Clean, zero-overhead packet framing.

### 4. Heartbeat & ONLINE/OFFLINE Detection

```
AgentHandler.touch(agentId)   ← called for every packet received
AgentRegistry.lastSeen        ← ConcurrentHashMap<agentId, epochMillis>
isOnline(agentId)             ← true if lastSeen < 60 seconds ago
```

If an agent crashes, it stops sending. The registry entry ages past 60 s
and `isOnline()` flips to false — without any special disconnect message.

### 5. SQLite Schema

```sql
CREATE TABLE metrics (
    id            INTEGER PRIMARY KEY AUTOINCREMENT,
    agent_id      TEXT    NOT NULL,
    timestamp     INTEGER NOT NULL,   -- epoch millis
    cpu_percent   REAL    NOT NULL,
    ram_used_mb   REAL    NOT NULL,
    ram_total_mb  REAL    NOT NULL,
    disk_used_gb  REAL    NOT NULL,
    disk_total_gb REAL    NOT NULL
);
CREATE INDEX idx_agent_time ON metrics (agent_id, timestamp DESC);
```

---

## Tuning

Edit `AgentConfig.java` to change:

| Constant               | Default | Effect                              |
|------------------------|---------|-------------------------------------|
| `COLLECTOR_HOST`       | localhost| IP of the server machine           |
| `COLLECTOR_PORT`       | 9090    | Must match CentralCollector port    |
| `METRICS_INTERVAL_MS`  | 5000    | How often metrics are sent (ms)     |
| `HEARTBEAT_INTERVAL_MS`| 30000   | How often heartbeats are sent (ms)  |
| `RECONNECT_DELAY_MS`   | 5000    | Retry wait if connection drops (ms) |

Edit `AgentRegistry.TIMEOUT_MS` (default 60 000) to change how long before
an agent is marked OFFLINE.

Edit `CentralCollector.THREAD_POOL_SIZE` (default 50) to set max concurrent
agents.

---

## Extension Ideas (for your portfolio)

1. **JavaFX Dashboard** — replace CLIDashboard with a LineChart that live-updates
   via an AnimationTimer polling the DB.
2. **Alert System** — email/Slack notification when CPU > 90% for 3 consecutive readings.
3. **REST API** — add a tiny HTTP server (e.g. Sun HttpServer) so a browser can
   query metrics as JSON.
4. **TLS Encryption** — wrap the Socket in SSLSocket so metric data is encrypted
   in transit.
5. **Config File** — load AgentConfig from a `.properties` file so you can deploy
   the same JAR to different machines without recompiling.
6. **Docker** — write a Dockerfile for both collector and agent; orchestrate with
   docker-compose.

---

## Libraries Used

| Library     | Version | Purpose                           |
|-------------|---------|-----------------------------------|
| OSHI        | 6.4.0   | Read real CPU / RAM / Disk stats  |
| Gson        | 2.10.1  | Java ↔ JSON serialisation         |
| SQLite JDBC | 3.45.1  | Embedded database (no install)    |
| SLF4J Simple| 2.0.9   | Logging (required by OSHI)        |
#   D i s t r u b u t e d - M o n i t o r i n g - S y s t e m  
 