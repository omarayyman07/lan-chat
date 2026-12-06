package chat.net;

import chat.protocol.Codec;

import java.io.IOException;

/** Everything the server knows about one connected phone. */
public class ClientSession {
    private final WebSocket ws;
    public final Codec codec;            // the protocol this phone chose: JSON or CHTP
    public final String address;         // the phone's IP address and port
    public final long connectedAt = System.currentTimeMillis();

    public String user;                  // null until the phone logs in
    public boolean live;                 // true after SYNC: new messages are pushed to it instantly
    public long rttMillis = -1;          // round-trip time the phone measured (-1 = not known yet)

    public ClientSession(WebSocket ws, Codec codec, String address) {
        this.ws = ws;
        this.codec = codec;
        this.address = address;
    }

    /** Sends text to the phone. If that fails the phone is gone, so its connection is closed. */
    public void sendText(String text) {
        try {
            ws.send(text);
        } catch (IOException e) {
            ws.close();
        }
    }
}
