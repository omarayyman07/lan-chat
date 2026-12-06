package chat.net;

import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;


public class WebSocket {
    private static final String MAGIC = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";   

    private final Socket socket;
    private final DataInputStream in;
    private final DataOutputStream out;

    private WebSocket(Socket socket, DataInputStream in) throws IOException {
        this.socket = socket;
        this.in = in;
        this.out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
    }

    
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

    
    public String receive() throws IOException {
        while (true) {
            int byte0 = in.readUnsignedByte();
            int byte1 = in.readUnsignedByte();
            int opcode = byte0 & 0x0F;                  
            boolean masked = (byte1 & 0x80) != 0;       
            long length = byte1 & 0x7F;                
            if (length == 126) length = in.readUnsignedShort();
            else if (length == 127) length = in.readLong();
            if (length < 0 || length > 1_000_000) throw new IOException("message too large");

            byte[] mask = new byte[4];
            if (masked) in.readFully(mask);
            byte[] payload = new byte[(int) length];
            in.readFully(payload);
            for (int i = 0; i < payload.length; i++) {
                payload[i] ^= mask[i % 4];              
            }

            if (opcode == 1) return new String(payload, StandardCharsets.UTF_8);   
            if (opcode == 8) return null;                                           
            if (opcode == 9) sendFrame(10, payload);                              
        }
    }

    
    public void send(String text) throws IOException {
        sendFrame(1, text.getBytes(StandardCharsets.UTF_8));
    }

    
    private synchronized void sendFrame(int opcode, byte[] payload) throws IOException {
        out.writeByte(0x80 | opcode);           
        if (payload.length < 126) {
            out.writeByte(payload.length);
        } else if (payload.length < 65536) {
            out.writeByte(126);
            out.writeShort(payload.length);
        } else {
            out.writeByte(127);
            out.writeLong(payload.length);
        }
        out.write(payload);                    
        out.flush();
    }

    public void close() {
        try {
            socket.close();
        } catch (IOException ignored) {
           
        }
    }
}
