package com.monitor.agent;

import com.google.gson.Gson;
import com.monitor.common.AgentConfig;
import com.monitor.common.MetricPacket;

import java.io.IOException;
import java.io.PrintWriter;
import java.net.Socket;

/**
 * AgentSender — owns the TCP socket to the Collector and sends packets.
 *
 * Design notes for students:
 *  - One sender per agent process.
 *  - The socket is kept open (persistent connection) so we avoid the overhead
 *    of a new TCP handshake every 5 seconds.
 *  - Each packet is written as a single JSON line followed by '\n' so the
 *    server's BufferedReader.readLine() can delimit packets cleanly.
 *  - If the connection drops, send() returns false and AgentMain reconnects.
 */
public class AgentSender implements AutoCloseable {

    private final String host;
    private final int port;
    private final Gson gson = new Gson();

    private Socket socket;
    private PrintWriter writer;

    public AgentSender(String host, int port) {
        this.host = host;
        this.port = port;
    }

    /**
     * Opens a TCP connection to the Collector.
     *
     * @throws IOException if the server is not reachable.
     */
    public void connect() throws IOException {
        socket = new Socket(host, port);
        // autoFlush = true so every println() pushes bytes onto the wire immediately.
        writer = new PrintWriter(socket.getOutputStream(), true);
        System.out.printf("[AgentSender] Connected to %s:%d%n", host, port);
    }

    /**
     * Serializes the packet to JSON and sends it as one line.
     *
     * @param packet the MetricPacket to transmit.
     * @return true if sent successfully, false if the connection is broken.
     */
    public boolean send(MetricPacket packet) {
        if (writer == null || writer.checkError()) {
            return false;
        }
        String json = gson.toJson(packet); // e.g. {"agentId":"agent-web-01",...}
        writer.println(json);              // println appends '\n' — the delimiter
        return !writer.checkError();
    }

    /** Returns true if the socket appears to be connected. */
    public boolean isConnected() {
        return socket != null && socket.isConnected() && !socket.isClosed();
    }

    /** Cleanly closes the socket. Called when the agent shuts down. */
    @Override
    public void close() {
        try {
            if (socket != null && !socket.isClosed()) {
                socket.close();
                System.out.println("[AgentSender] Disconnected.");
            }
        } catch (IOException e) {
            // best-effort close
        }
    }
}
