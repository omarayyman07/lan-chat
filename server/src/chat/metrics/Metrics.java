package chat.metrics;

import chat.net.ClientSession;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Live server statistics: shown on /dashboard (as JSON from /api/metrics) and printed every 10 s.
 *
 * Counters only ever go up. Once a second a timer compares them with one second earlier,
 * which gives the rates (packets per second, bytes per second).
 * Many connection threads update these numbers at once, so the methods are synchronized.
 */
public class Metrics {
    private final long startTime = System.currentTimeMillis();

    // totals since the server started
    private long connections, chatMessages, duplicatesDropped, badPackets;
    private long packetsIn, packetsOut, bytesIn, bytesOut;
    // per protocol: {packets in, packets out, bytes in, bytes out}
    private final Map<String, long[]> perProtocol = new LinkedHashMap<>();

    // rates over the last second, and the totals one second ago (to compute them)
    private long packetsInPerSec, packetsOutPerSec, bytesInPerSec, bytesOutPerSec;
    private long lastPacketsIn, lastPacketsOut, lastBytesIn, lastBytesOut;

    public Metrics() {
        perProtocol.put("json", new long[4]);
        perProtocol.put("chtp", new long[4]);
    }

    public synchronized void countReceived(String protocol, String text) {
        int bytes = text.getBytes(StandardCharsets.UTF_8).length;
        packetsIn++;
        bytesIn += bytes;
        perProtocol.get(protocol)[0]++;
        perProtocol.get(protocol)[2] += bytes;
    }

    public synchronized void countSent(String protocol, String text) {
        int bytes = text.getBytes(StandardCharsets.UTF_8).length;
        packetsOut++;
        bytesOut += bytes;
        perProtocol.get(protocol)[1]++;
        perProtocol.get(protocol)[3] += bytes;
    }

    public synchronized void countConnection() { connections++; }

    public synchronized void countMessage() { chatMessages++; }

    public synchronized void countDuplicate() { duplicatesDropped++; }

    public synchronized void countBadPacket() { badPackets++; }

    /** Starts a background thread that updates the rates every second and prints a summary every 10 s. */
    public void startTimer() {
        Thread timer = new Thread(() -> {
            for (int second = 1; ; second++) {
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException e) {
                    return;
                }
                synchronized (this) {
                    packetsInPerSec = packetsIn - lastPacketsIn;
                    packetsOutPerSec = packetsOut - lastPacketsOut;
                    bytesInPerSec = bytesIn - lastBytesIn;
                    bytesOutPerSec = bytesOut - lastBytesOut;
                    lastPacketsIn = packetsIn;
                    lastPacketsOut = packetsOut;
                    lastBytesIn = bytesIn;
                    lastBytesOut = bytesOut;
                    if (second % 10 == 0) {
                        System.out.println("[metrics] in: " + packetsInPerSec + " packets/s, out: " + packetsOutPerSec
                                + " packets/s, chat messages: " + chatMessages + ", duplicates dropped: " + duplicatesDropped);
                    }
                }
            }
        });
        timer.setDaemon(true);   // this thread should not keep the program running on its own
        timer.start();
    }

    /** All the numbers as JSON, for the dashboard. */
    public synchronized String toJson(List<ClientSession> sessions) {
        StringBuilder protocols = new StringBuilder();
        for (Map.Entry<String, long[]> p : perProtocol.entrySet()) {
            long[] n = p.getValue();
            if (protocols.length() > 0) protocols.append(',');
            protocols.append("\"" + p.getKey() + "\":{\"packetsIn\":" + n[0] + ",\"packetsOut\":" + n[1]
                    + ",\"bytesIn\":" + n[2] + ",\"bytesOut\":" + n[3] + "}");
        }

        StringBuilder clients = new StringBuilder();
        for (ClientSession s : sessions) {
            if (clients.length() > 0) clients.append(',');
            clients.append("{\"user\":" + (s.user == null ? "null" : "\"" + s.user + "\"")
                    + ",\"protocol\":\"" + s.codec.name() + "\""
                    + ",\"address\":\"" + s.address + "\""
                    + ",\"rttMs\":" + s.rttMillis
                    + ",\"connectedSec\":" + (System.currentTimeMillis() - s.connectedAt) / 1000 + "}");
        }

        return "{\"uptimeSec\":" + (System.currentTimeMillis() - startTime) / 1000
                + ",\"activeConnections\":" + sessions.size()
                + ",\"connectionsTotal\":" + connections
                + ",\"chatMessages\":" + chatMessages
                + ",\"duplicatesDropped\":" + duplicatesDropped
                + ",\"badPackets\":" + badPackets
                + ",\"packetsInPerSec\":" + packetsInPerSec
                + ",\"packetsOutPerSec\":" + packetsOutPerSec
                + ",\"bytesInPerSec\":" + bytesInPerSec
                + ",\"bytesOutPerSec\":" + bytesOutPerSec
                + ",\"protocols\":{" + protocols + "}"
                + ",\"clients\":[" + clients + "]}";
    }
}
