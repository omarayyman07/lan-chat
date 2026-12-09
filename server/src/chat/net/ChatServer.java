package chat.net;

import chat.protocol.Codec;
import chat.service.ChatService;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

// TCP server on one port. Each connection is either a normal HTTP request (web page,
// dashboard, metrics) or a WebSocket upgrade for chatting.
public class ChatServer {
    // close a connection if we hear nothing for 20 s (phones ping every 3 s)
    private static final int IDLE_TIMEOUT_MS = 20_000;

    private final int port;
    private final Path webFolder;
    private final ChatService service;

    public ChatServer(int port, Path webFolder, ChatService service) {
        this.port = port;
        this.webFolder = webFolder.toAbsolutePath().normalize();
        this.service = service;
    }

    public void start() throws IOException {
        try (ServerSocket listener = new ServerSocket(port)) {
            while (true) {
                // accept() returns after the TCP 3-way handshake
                Socket socket = listener.accept();
                // one thread per phone so a slow phone never blocks the others
                new Thread(() -> handleConnection(socket)).start();
            }
        }
    }

    private void handleConnection(Socket socket) {
        try (socket) {
            // send small packets right away instead of waiting (turns off Nagle)
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(IDLE_TIMEOUT_MS);
            DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));

            // read the HTTP request line and headers, e.g. "GET /ws?proto=chtp HTTP/1.1"
            String[] requestLine = readLine(in).split(" ");
            if (requestLine.length < 2) return;
            String path = requestLine[1];
            Map<String, String> headers = new HashMap<>();
            for (String line = readLine(in); !line.isEmpty(); line = readLine(in)) {
                int colon = line.indexOf(':');
                if (colon > 0) headers.put(line.substring(0, colon).trim().toLowerCase(), line.substring(colon + 1).trim());
            }

            String key = headers.get("sec-websocket-key");
            // a Sec-WebSocket-Key header means the browser wants to upgrade to WebSocket
            if (path.startsWith("/ws") && key != null) {
                runChat(socket, in, key, path);
            } else {
                serveHttp(socket.getOutputStream(), path);
            }
        // connection problems only affect this one phone, so we just let the thread end
        } catch (Exception e) {
        }
    }

    private void runChat(Socket socket, DataInputStream in, String key, String path) throws Exception {
        WebSocket ws = WebSocket.accept(socket, in, key);
        // the phone picks its protocol in the address: /ws?proto=json or /ws?proto=chtp
        Codec codec = Codec.forName(path.contains("proto=chtp") ? "chtp" : "json");
        String address = socket.getInetAddress().getHostAddress() + ":" + socket.getPort();
        ClientSession session = new ClientSession(ws, codec, address);

        service.onConnect(session);
        try {
            String text;
            // one WebSocket text frame = one packet
            while ((text = ws.receive()) != null) {
                service.onMessage(session, text);
            }
        } catch (IOException e) {
        // always runs, even if the phone crashed, so the other phones are not affected
        } finally {
            service.onDisconnect(session);
            ws.close();
        }
    }

    private void serveHttp(OutputStream out, String path) throws IOException {
        path = path.split("\\?")[0];
        byte[] body;
        String type;
        // the dashboard asks for this JSON every second
        if (path.equals("/api/metrics")) {
            body = service.metricsJson().getBytes(StandardCharsets.UTF_8);
            type = "application/json";
        } else {
            String fileName = path.equals("/") ? "index.html" : path.equals("/dashboard") ? "dashboard.html" : path.substring(1);
            Path file = webFolder.resolve(fileName).normalize();
            // block paths like /../secret.txt from leaving the web folder
            if (!file.startsWith(webFolder) || !Files.isRegularFile(file)) {
                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                return;
            }
            body = Files.readAllBytes(file);
            type = fileName.endsWith(".js") ? "text/javascript" : fileName.endsWith(".css") ? "text/css" : "text/html";
        }
        String head = "HTTP/1.1 200 OK\r\n"
                + "Content-Type: " + type + "; charset=utf-8\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.US_ASCII));
        out.write(body);
    }

    // reads one line of the HTTP request, without the \r\n
    private static String readLine(DataInputStream in) throws IOException {
        StringBuilder line = new StringBuilder();
        int c = in.read();
        while (c != -1 && c != '\n') {
            if (c != '\r') line.append((char) c);
            c = in.read();
        }
        if (c == -1 && line.length() == 0) throw new IOException("connection closed");
        return line.toString();
    }
}
