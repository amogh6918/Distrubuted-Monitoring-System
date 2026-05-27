# Distributed Monitoring System — Viva Explanation

## 1. What is this project? (The Big Picture)

Imagine you have **multiple computers** (servers, laptops, etc.) and you want to **monitor their health** — how much CPU they're using, how full the RAM is, and how much disk space is left — all from **one central place**.

This project does exactly that. It has three parts:

| Part | Role | Analogy |
|------|------|---------|
| **Agent** | Runs on each machine you want to monitor | A *thermometer* that reads the patient's temperature |
| **Collector (Server)** | Receives data from all agents, stores it in a database | The *hospital desk* that collects all patient reports |
| **CLI Dashboard** | Shows a live table of all agents' health | The *TV screen* in the hospital lobby showing patient statuses |

---

## 2. Architecture Diagram

```mermaid
graph LR
    A1["Agent 1<br/>(Machine A)"] -->|TCP JSON| C["Central Collector<br/>(Server)"]
    A2["Agent 2<br/>(Machine B)"] -->|TCP JSON| C
    A3["Agent N<br/>(Machine N)"] -->|TCP JSON| C
    C -->|Writes to| DB["SQLite Database<br/>(monitor.db)"]
    D["CLI Dashboard"] -->|Reads from| DB
```

**Key insight:** The Agent and Collector communicate over **TCP sockets**. The Dashboard does NOT talk to the Collector directly — it reads the **database file** (`monitor.db`) instead.

---

## 3. Data Flow (Step by Step)

1. **Agent collects metrics** (CPU %, RAM, Disk) using the **OSHI library**
2. Agent wraps the data into a `MetricPacket` object
3. Agent **serialises** (converts) the packet to a **JSON string** using **Gson**
4. Agent sends the JSON string over a **TCP socket** to the Collector
5. Collector's `AgentHandler` **reads** the JSON line from the socket
6. Collector **deserialises** (parses) the JSON back into a `MetricPacket`
7. Collector **stores** the packet in SQLite (`monitor.db`)
8. Dashboard **polls** (reads) the database every 2 seconds and prints a table

---

## 4. File-by-File Explanation

### 4.1 Common Package (Shared by Agent + Collector)

---

#### `AgentConfig.java` — The Settings File

**Purpose:** Stores all the tuneable constants used by the Agent.

| Constant | Default | Meaning |
|----------|---------|---------|
| `COLLECTOR_HOST` | `"localhost"` | IP address of the Collector server |
| `COLLECTOR_PORT` | `9090` | TCP port the Collector listens on |
| `METRICS_INTERVAL_MS` | `5000` (5 sec) | How often the agent sends CPU/RAM/Disk data |
| `HEARTBEAT_INTERVAL_MS` | `30000` (30 sec) | How often a "I'm alive" ping is sent |
| `RECONNECT_DELAY_MS` | `5000` (5 sec) | Wait time before retrying a lost connection |
| `CPU_SAMPLE_WINDOW_MS` | `500` (0.5 sec) | How long OSHI measures CPU to get an accurate reading |

**In simple terms:** Think of this as a "settings panel" where you can adjust how frequently the agent reports and where it sends data.

**Key concept:** The constructor is `private` — this is a **utility class** (you never create an instance; you just use `AgentConfig.COLLECTOR_PORT` directly).

---

#### `MetricPacket.java` — The Data Envelope

**Purpose:** This is the **data model** — the "envelope" that carries information from Agent → Collector.

**Fields it carries:**
- `agentId` — Which machine sent this? (e.g., `"agent-MyLaptop"`)
- `type` — Is this a `"METRICS"` packet or a `"HEARTBEAT"` packet?
- `timestamp` — When was this collected? (Unix epoch in milliseconds)
- `cpuPercent` — CPU usage (0–100%)
- `ramUsedMb` / `ramTotalMb` — RAM usage
- `diskUsedGb` / `diskTotalGb` — Disk usage

**Two types of packets:**
1. **METRICS** — Full data (CPU, RAM, Disk values filled in). Gets stored in the database.
2. **HEARTBEAT** — Lightweight "I'm alive" signal. All metric fields are zero. NOT stored in DB, only used to update last-seen time.

**Helper methods:**
- `ramUsedPercent()` — calculates `(used / total) × 100`
- `diskUsedPercent()` — same formula for disk

**In simple terms:** If the monitoring system is a postal service, `MetricPacket` is the **letter format** that everyone agrees on.

---

### 4.2 Agent Package (Runs on Monitored Machines)

---

#### `MetricsCollector.java` — Reading Hardware Stats

**Purpose:** Uses the **OSHI library** to read *real* CPU, RAM, and Disk stats from the operating system.

**How it works:**
1. On creation, it initialises OSHI's `SystemInfo` object, which gives access to:
   - `CentralProcessor` → CPU stats
   - `GlobalMemory` → RAM stats
   - `OperatingSystem` → Disk/file-system stats
2. `collect()` → reads all metrics, builds and returns a `MetricPacket` of type `METRICS`
3. `heartbeat()` → builds a `MetricPacket` of type `HEARTBEAT` (all metric fields = 0)

**CPU measurement detail:**
- CPU % is measured by comparing two **"tick snapshots"** taken at different moments
- The class stores `prevTicks` (previous snapshot) so it can compare with the current snapshot
- This is why the first reading needs an initial snapshot in the constructor

**Disk measurement detail:**
- It picks the **largest file store** (usually your C:\ drive or main partition) using `getPrimaryFileStore()`
- Bytes are converted to GB by dividing by `1,073,741,824` (= 1024³)

**In simple terms:** This class is the **sensor** — it uses OSHI to "look at the motherboard" and read real numbers.

---

#### `AgentSender.java` — The TCP Client

**Purpose:** Manages the **TCP socket connection** to the Collector and sends data over it.

**Key methods:**
1. `connect()` — Opens a TCP socket to the Collector (`new Socket(host, port)`)
2. `send(MetricPacket)` — Converts the packet to JSON using `Gson`, then writes it as one line using `PrintWriter.println()`
3. `isConnected()` — Checks if the socket is still alive
4. `close()` — Closes the socket cleanly

**Important design decisions:**
- Uses a **persistent connection** (socket stays open) — avoids the overhead of reconnecting every 5 seconds
- Each JSON packet is sent as a **single line** (ending with `\n`) — so the server can use `readLine()` to know where one packet ends and the next begins
- `autoFlush = true` on the `PrintWriter` — data is sent **immediately**, not buffered

**In simple terms:** This is the **postman** — it opens a channel to the server and keeps dropping letters (JSON packets) into it.

---

#### `AgentMain.java` — The Agent Entry Point

**Purpose:** The `main()` method of the Agent. Ties everything together.

**What happens step by step:**

1. **Resolve agent ID** — Uses hostname by default (e.g., `"agent-MyLaptop"`), or you can pass a custom name as a command-line argument
2. **Create components** — Instantiates `MetricsCollector` (sensor) and `AgentSender` (network client)
3. **Register shutdown hook** — When you press Ctrl+C, it cleanly closes the socket
4. **Connect with retry** — Tries to connect to the Collector. If it fails, it waits 5 seconds and tries again (infinite loop until success)
5. **Schedule recurring tasks** using a `ScheduledExecutorService`:
   - Every **5 seconds** → collect metrics and send them
   - Every **30 seconds** → send a heartbeat ping
6. **Keep main thread alive** — `Thread.currentThread().join()` makes the main thread wait forever (the scheduler threads are daemon threads and would die otherwise)

**Threading model:**
- Uses a **single-threaded scheduler** — both the metrics task and heartbeat task run on the same thread, so they never write to the socket at the same time (no concurrency issues)

**In simple terms:** This is the **brain** of the agent. It wakes up every 5 seconds, reads the sensors, and mails the data to the server.

---

### 4.3 Collector Package (The Central Server)

---

#### `CentralCollector.java` — The Server Entry Point

**Purpose:** The `main()` method of the server. Listens for incoming agent connections.

**What happens step by step:**

1. **Resolve port** — Default is `9090`, or pass a custom port as a command-line argument
2. **Initialise database** — Calls `Database.init()` to create the `metrics` table in SQLite
3. **Create shared state** — `AgentRegistry` (tracks which agents are online)
4. **Create thread pool** — `Executors.newFixedThreadPool(50)` — allows up to 50 agents to connect simultaneously
5. **Register shutdown hook** — On Ctrl+C, gracefully drains the thread pool (waits up to 10 seconds for running tasks to finish)
6. **Accept loop** — `serverSocket.accept()` blocks and waits for an agent to connect. When one does:
   - Creates an `AgentHandler` for that connection
   - Submits it to the thread pool (so the main thread goes back to waiting for the next connection)

**Key concept — Thread Pool:**
- `newFixedThreadPool(50)` creates a pool of 50 threads
- Each agent connection gets one thread from the pool
- If all 50 are busy, new connections wait in a queue
- This is better than creating unlimited threads (which could crash the server under heavy load)

**In simple terms:** This is the **receptionist** — it sits at the door, and every time an agent walks in, it assigns an "assistant" (handler thread) to take care of that agent.

---

#### `AgentHandler.java` — Handling One Agent's Connection

**Purpose:** Each instance handles **one** agent's TCP connection for its **entire lifetime**. Runs on a pool thread.

**What it does (in the `run()` method):**

1. Opens a `BufferedReader` on the socket's input stream
2. Enters a `while` loop — keeps calling `readLine()` to read one JSON line at a time
3. For each line:
   - Parses the JSON into a `MetricPacket` using Gson
   - On the **first packet**, records the agent's ID
   - Calls `registry.touch(agentId)` — updates last-seen time
   - If it's a **METRICS** packet → calls `Database.insert(packet)` to save it
   - If it's a **HEARTBEAT** packet → just logs it (no DB write)
   - If the JSON is malformed → logs an error and skips it
4. When the agent disconnects (`readLine()` returns `null`):
   - Calls `registry.remove(agentId)` — marks agent as gone
   - Closes the socket

**In simple terms:** This is the **assistant** assigned to one patient. It keeps receiving reports from that patient, files them in the database, and marks the patient as "gone" when they leave.

---

#### `AgentRegistry.java` — Tracking Who's Online

**Purpose:** An **in-memory map** that tracks which agents are currently connected and when they were last heard from.

**Data structure:** `ConcurrentHashMap<String, Long>` — maps `agentId → last-seen timestamp`

**Key methods:**
- `touch(agentId)` — Updates the timestamp to "now" (called on every packet received)
- `remove(agentId)` — Removes the agent (called when the TCP connection closes)
- `isOnline(agentId)` — Returns `true` if the agent was heard from in the **last 60 seconds**
- `getStatusMap()` — Returns a map of `{agentId → "ONLINE"/"OFFLINE"}` for display
- `onlineCount()` — How many agents are currently online

**Why ConcurrentHashMap?**
- Multiple `AgentHandler` threads call `touch()` at the same time (one per agent connection)
- `ConcurrentHashMap` is **thread-safe** — handles simultaneous reads/writes without explicit `synchronized` blocks

**In simple terms:** This is the **attendance register** — it knows who's present and who's absent.

---

#### `Database.java` — SQLite Storage

**Purpose:** Manages all **database operations** — creating the table, inserting data, and querying data.

**Database used:** **SQLite** — a file-based, zero-install database. All data lives in one file: `monitor.db`.

**Table schema:**
```sql
metrics (
    id            INTEGER PRIMARY KEY AUTOINCREMENT,
    agent_id      TEXT,
    timestamp     INTEGER,
    cpu_percent   REAL,
    ram_used_mb   REAL,
    ram_total_mb  REAL,
    disk_used_gb  REAL,
    disk_total_gb REAL
)
```

**Key methods:**

| Method | What it does |
|--------|-------------|
| `init()` | Creates the table if it doesn't exist. Enables **WAL mode** (Write-Ahead Logging) so readers don't block writers |
| `insert(MetricPacket)` | Inserts one row. Called for every METRICS packet received |
| `getLatest(agentId, limit)` | Returns the N most recent rows for a specific agent |
| `getActiveAgents(windowMs)` | Returns agent IDs that sent data in the last X milliseconds |
| `getLatestPerAgent()` | Returns the single most recent row for every agent (used by the dashboard) |

**Thread safety approach:**
- Each method opens its own `Connection` in a `try-with-resources` block and closes it immediately after
- This means multiple threads can call `insert()` at the same time safely
- SQLite's **WAL mode** handles the file-level locking

**In simple terms:** This is the **filing cabinet** — it stores every reading ever received so you can look at history later.

---

### 4.4 Dashboard Package

---

#### `CLIDashboard.java` — The Live Terminal Display

**Purpose:** A terminal-based dashboard that shows a **live-updating table** of all agents' status.

**How it works:**

1. Starts a **background poller thread** that:
   - Every 2 seconds, calls `Database.getLatestPerAgent()`
   - Clears the screen and reprints a formatted table
2. The **main thread** listens for keyboard input:
   - `q` → quit
   - `h` → ask for an agent ID, then show last 10 readings for that agent

**Visual features:**
- Uses **ANSI escape codes** for coloured output in the terminal:
  - 🟢 **Green** = CPU < 60% (healthy)
  - 🟡 **Yellow** = CPU 60–85% (moderate)
  - 🔴 **Red** = CPU > 85% (high load)
- Uses Unicode box-drawing characters (`╔══╗`) for a nice header

**In simple terms:** This is the **TV monitor on the wall** — it refreshes every 2 seconds and shows you a live status board.

---

## 5. Key Technologies & Concepts Used

| Concept | Where it's used | Simple explanation |
|---------|----------------|-------------------|
| **TCP Sockets** | `AgentSender`, `CentralCollector`, `AgentHandler` | A reliable, ordered communication channel between two machines (like a phone call — stays connected) |
| **JSON Serialization** | `AgentSender.send()`, `AgentHandler.run()` | Converting a Java object → text string (JSON) so it can be sent over the network, then converting it back |
| **Gson Library** | `gson.toJson()`, `gson.fromJson()` | Google's library for Java ↔ JSON conversion |
| **OSHI Library** | `MetricsCollector` | A pure-Java library to read real hardware stats (CPU, RAM, Disk) without native code |
| **SQLite + JDBC** | `Database.java` | A lightweight, file-based database. JDBC is Java's standard API for talking to databases |
| **Thread Pool** (`ExecutorService`) | `CentralCollector` | Pre-creates a fixed number of threads. Avoids creating/destroying threads repeatedly (expensive) |
| **ScheduledExecutorService** | `AgentMain` | Runs tasks at fixed time intervals (like a timer). Used to collect metrics every 5 seconds |
| **ConcurrentHashMap** | `AgentRegistry` | A thread-safe version of `HashMap` — multiple threads can read/write simultaneously |
| **Shutdown Hook** | `AgentMain`, `CentralCollector` | Code that runs when you press Ctrl+C — used for cleanup (closing sockets, draining threads) |
| **try-with-resources** | `Database`, `AgentHandler` | Automatically closes resources (connections, readers) when the block ends — prevents resource leaks |
| **PreparedStatement** | `Database.insert()`, `Database.getLatest()` | Prevents **SQL injection** and improves performance by pre-compiling SQL |
| **Daemon Thread** | `CLIDashboard` poller | A background thread that dies automatically when the main thread exits |
| **ANSI Escape Codes** | `CLIDashboard` | Special character sequences that tell the terminal to change text color |

---

## 6. Likely Viva Questions & Answers

### Q1. What is the purpose of this project?
**A:** To build a real-time distributed monitoring system where multiple agent programs collect CPU, RAM, and Disk metrics from their machines and send them over TCP to a central server, which stores them in SQLite. A CLI dashboard displays the live status.

### Q2. Why TCP and not UDP?
**A:** TCP provides **reliable, ordered delivery** — we need every metric packet to arrive and in order. UDP is faster but "fire-and-forget" (packets can be lost or arrive out of order), which is unacceptable for monitoring data.

### Q3. Why use JSON for communication?
**A:** JSON is **human-readable**, easy to debug, and both sides (Agent + Collector) can use the Gson library to convert between Java objects and JSON strings easily. Alternative: Protocol Buffers (faster but harder to read).

### Q4. Why SQLite instead of MySQL/PostgreSQL?
**A:** SQLite is **zero-install** — it's just a single file (`monitor.db`). No database server to start or configure. Perfect for a learning project. For production with thousands of agents, you'd switch to PostgreSQL.

### Q5. What is the role of the heartbeat?
**A:** Heartbeats are lightweight "I'm alive" pings. Even if there are no metric changes, the server knows the agent hasn't crashed. If no heartbeat is received within 60 seconds, the agent is marked OFFLINE.

### Q6. How does the Collector handle multiple agents at once?
**A:** Using a **fixed-size thread pool** (`newFixedThreadPool(50)`). Each agent connection gets its own thread. The main thread only accepts new connections — it never processes data itself. This is the **"one-thread-per-client"** model.

### Q7. What is ConcurrentHashMap and why is it used?
**A:** It's a thread-safe `HashMap`. Multiple `AgentHandler` threads update the `AgentRegistry` simultaneously — `ConcurrentHashMap` ensures no data corruption without needing `synchronized` blocks.

### Q8. What happens if the Collector goes down?
**A:** The Agent's `send()` method returns `false`. The scheduler detects `!sender.isConnected()` and calls `connectWithRetry()`, which keeps retrying every 5 seconds until the Collector comes back online.

### Q9. What is WAL mode in SQLite?
**A:** WAL (Write-Ahead Logging) allows **readers and writers to operate concurrently**. Without it, a thread writing data would block other threads trying to read — causing the dashboard to freeze while data is being inserted.

### Q10. Why is the Dashboard a separate component and not part of the Collector?
**A:** **Separation of concerns.** The Collector's job is to receive and store data. The Dashboard's job is to display it. They communicate through the database (loose coupling). You could also build a web dashboard without touching the Collector code.

### Q11. What design pattern does `AgentHandler` implement?
**A:** It implements `Runnable`, which is a standard Java interface for tasks that can be run by a thread. This allows it to be submitted to the `ExecutorService` thread pool.

### Q12. What is a shutdown hook?
**A:** Code registered with `Runtime.getRuntime().addShutdownHook()` that runs when the JVM is about to exit (e.g., Ctrl+C). Used here to close sockets gracefully and drain the thread pool instead of killing threads abruptly.

### Q13. What libraries are used and why?

| Library | Why |
|---------|-----|
| **OSHI** | To read real hardware metrics (CPU, RAM, Disk) in pure Java |
| **Gson** | To convert Java objects ↔ JSON for network transmission |
| **SQLite JDBC** | To store metrics in a lightweight file-based database |
| **SLF4J** | Logging framework required by OSHI internally |

### Q14. How does the CLI Dashboard get the data?
**A:** It **polls the SQLite database** every 2 seconds by calling `Database.getLatestPerAgent()`. It does NOT connect to the Collector over the network — it reads the `monitor.db` file directly. This means it must run on the **same machine** as the Collector.

### Q15. What is `ScheduledExecutorService` and why use it?
**A:** It's a Java utility that runs tasks at fixed intervals (like `setInterval()` in JavaScript). We use it to run the metrics-collection task every 5 seconds and the heartbeat task every 30 seconds. Using a single-threaded version ensures both tasks never overlap, avoiding concurrent writes to the socket.
