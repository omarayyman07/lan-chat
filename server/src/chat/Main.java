package chat;

import chat.metrics.Metrics;
import chat.net.ChatServer;
import chat.service.ChatService;
import chat.store.Store;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.file.Path;
import java.util.Collections;

public class Main {
    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8080;
        Path dataFolder = Path.of(args.length > 1 ? args[1] : "data");

        Metrics metrics = new Metrics();
        Store store = new Store(dataFolder);
        ChatService service = new ChatService(store, metrics);
        metrics.startTimer();

        System.out.println("Chat server is running. Open one of these on the phones:");
        for (NetworkInterface network : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            for (InetAddress address : Collections.list(network.getInetAddresses())) {
                if (address instanceof Inet4Address && !address.isLoopbackAddress()) {
                    System.out.println("  http://" + address.getHostAddress() + ":" + port
                            + "   (dashboard: /dashboard)   [" + network.getDisplayName() + "]");
                }
            }
        }

        new ChatServer(port, Path.of("web"), service).start();
    }
}
