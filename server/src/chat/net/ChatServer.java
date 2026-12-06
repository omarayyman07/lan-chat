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


 
public class ChatServer {
   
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
                Socket socket = listener.accept();               
                new Thread(() -> handleConnection(socket)).start();
            }
        }
    }

    private void handleConnection(Socket socket) {
        try (socket) {
            socket.setTcpNoDelay(true);           
            socket.setSoTimeout(IDLE_TIMEOUT_MS); 
            DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));

           
            String[] requestLine = readLine(in).split(" ");
            if (requestLine.length < 2) return;
            String path = requestLine[1];
            Map<String, String> headers = new HashMap<>();
            for (String line = readLine(in); !line.isEmpty(); line = readLine(in)) {
                int colon = line.indexOf(':');
                if (colon > 0) headers.put(line.substring(0, colon).trim().toLowerCase(), line.substring(colon + 1).trim());
            }

            String key = headers.get("sec-websocket-key");
            if (path.startsWith("/ws") && key != null) {
                runChat(socket, in, key, path);
            } else {
                serveHttp(socket.getOutputStream(), path);
            }
        } catch (Exception e) {
            
        }
    }

    
    private void runChat(Socket socket, DataInputStream in, String key, String path) throws Exception {
        WebSocket ws = WebSocket.accept(socket, in, key);
        Codec codec = Codec.forName(path.contains("proto=chtp") ? "chtp" : "json");
        String address = socket.getInetAddress().getHostAddress() + ":" + socket.getPort();
        ClientSession session = new ClientSession(ws, codec, address);

        service.onConnect(session);
        try {
            String text;
            while ((text = ws.receive()) != null) {
                service.onMessage(session, text);
            }
        } catch (IOException e) {
           
        } finally {
            service.onDisconnect(session);   
            ws.close();
        }
    }

   
    private void serveHttp(OutputStream out, String path) throws IOException {
        path = path.split("\\?")[0];          
        byte[] body;
        String type;
        if (path.equals("/api/metrics")) {
            body = service.metricsJson().getBytes(StandardCharsets.UTF_8);
            type = "application/json";
        } else {
            String fileName = path.equals("/") ? "index.html" : path.equals("/dashboard") ? "dashboard.html" : path.substring(1);
            Path file = webFolder.resolve(fileName).normalize();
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
