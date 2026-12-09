package chat.net;

import chat.protocol.Codec;

import java.io.IOException;

// Everything the server knows about one connected phone.
public class ClientSession {
    private final WebSocket ws;
    public final Codec codec;
    public final String address;
    public final long connectedAt = System.currentTimeMillis();

    // null until the phone logs in
    public String user;
    // true after SYNC_DONE, from then on the phone gets new messages live
    public boolean live;
    // round-trip time the phone measured with PING/PONG, shown on the dashboard
    public long rttMillis = -1;

    public ClientSession(WebSocket ws, Codec codec, String address) {
        this.ws = ws;
        this.codec = codec;
        this.address = address;
    }

    public void sendText(String text) {
        try {
            ws.send(text);
        // sending failed, so the phone is gone: close it and its thread cleans up
        } catch (IOException e) {
            ws.close();
        }
    }
}
