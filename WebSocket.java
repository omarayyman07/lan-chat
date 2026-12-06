package chat.net;

import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

/**
 * The WebSocket protocol (RFC 6455), server side, written directly on top of a TCP socket.
 *
 * Why we need it: a browser cannot open a plain TCP socket, but it can open a WebSocket.
 * A WebSocket starts as an HTTP request and then "upgrades" the same TCP connection into
 * a two-way channel. TCP only gives a stream of bytes; WebSocket cuts that stream into
 * separate MESSAGES called frames.
 *
 * Frame format:
 *   byte 0   FIN bit + opcode   (opcode 1 = text, 8 = close, 9 = ping, 10 = pong)
 *   byte 1   MASK bit + length  (126 = real length in the next 2 bytes, 127 = in the next 8 bytes)
 *   4 bytes  masking key        (every frame from a browser is masked)
 *   payload  the message, XOR-ed with the masking key
 */
public class WebSocket {
    private static final String MAGIC = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";   // fixed by the standard

    private final Socket socket;
    private final DataInputStream in;
    private final DataOutputStream out;

    private WebSocket(Socket socket, DataInputStream in) throws IOException {
        this.socket = socket;
        this.in = in;
        this.out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
    }

    /**
     * The opening handshake. The browser sent a random key; we prove we speak WebSocket by
     * replying with Base64(SHA-1(key + MAGIC)) and status "101 Switching Protocols".
     */
    public static WebSocket accept(Socket socket, DataInputStream in, String key) throws Exception {
        WebSocket ws = new WebSocket(socket, in);
        byte[] sha1 = MessageDigest.getInstance("SHA-1").digest((key + MAGIC).getBytes(StandardCharsets.US_ASCII));
        ws.out.writeBytes("HTTP/1.1 101 Switching Protocols\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Accept: " + Base64.getEncoder().encodeToString(sha1) + "\r\n\r\n");
        ws.out.flush();
        return ws;
    }

    /** Waits for the next text message. Returns null when the browser closes the connection. */
    public String receive() throws IOException {
        while (true) {
            int byte0 = in.readUnsignedByte();
            int byte1 = in.readUnsignedByte();
            int opcode = byte0 & 0x0F;                  // last 4 bits of byte 0
            boolean masked = (byte1 & 0x80) != 0;       // first bit of byte 1
            long length = byte1 & 0x7F;                 // last 7 bits of byte 1
            if (length == 126) length = in.readUnsignedShort();
            else if (length == 127) length = in.readLong();
            if (length < 0 || length > 1_000_000) throw new IOException("message too large");

            byte[] mask = new byte[4];
            if (masked) in.readFully(mask);
            byte[] payload = new byte[(int) length];
            in.readFully(payload);
            for (int i = 0; i < payload.length; i++) {
                payload[i] ^= mask[i % 4];              // undo the mask
            }

            if (opcode == 1) return new String(payload, StandardCharsets.UTF_8);   // a text message
            if (opcode == 8) return null;                                           // the browser closed
            if (opcode == 9) sendFrame(10, payload);                                // ping -> answer pong
        }
    }

    /** Sends one text message. */
    public void send(String text) throws IOException {
        sendFrame(1, text.getBytes(StandardCharsets.UTF_8));
    }

    /** synchronized: two threads must never write frames into the same socket at the same time. */
    private synchronized void sendFrame(int opcode, byte[] payload) throws IOException {
        out.writeByte(0x80 | opcode);           // FIN = 1 (the whole message is in this frame) + opcode
        if (payload.length < 126) {
            out.writeByte(payload.length);
        } else if (payload.length < 65536) {
            out.writeByte(126);
            out.writeShort(payload.length);
        } else {
            out.writeByte(127);
            out.writeLong(payload.length);
        }
        out.write(payload);                     // servers never mask
        out.flush();
    }

    public void close() {
        try {
            socket.close();
        } catch (IOException ignored) {
            // already closed
        }
    }
}
