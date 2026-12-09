package chat.bench;

import chat.protocol.ChtpCodec;
import chat.protocol.Codec;
import chat.protocol.JsonCodec;
import chat.protocol.Packet;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

// Performance tests for the report. Run against a separate server: run.bat 8081 bench-data
// Measures protocol speed/size, latency, scalability and group fan-out, and counts lost/duplicate messages.
public class Benchmark {
    static final int MESSAGES = 200;
    static String serverUrl;

    public static void main(String[] args) throws Exception {
        serverUrl = args.length > 0 ? args[0] : "ws://localhost:8081/ws";
        compareProtocols();

        System.out.println("\nDirect chats: every sender sends " + MESSAGES + " messages to its own receiver");
        printHeader();
        for (int pairs : new int[]{1, 2, 4, 8, 16}) {
            for (String protocol : new String[]{"json", "chtp"}) {
                printRow(protocol, pairs * 2, runDirectChats(protocol, pairs));
            }
        }

        System.out.println("\nGroup chat: one sender sends " + MESSAGES + " messages to a group");
        printHeader();
        for (int members : new int[]{2, 4, 8, 16}) {
            for (String protocol : new String[]{"json", "chtp"}) {
                printRow(protocol, members + 1, runGroupChat(protocol, members));
            }
        }
        System.exit(0);
    }

    // encode and decode the same packet many times with each protocol
    static void compareProtocols() {
        Packet sample = new Packet("MSG").put("id", 1234).put("chat", "d:alice:bob").put("from", "alice")
                .put("time", System.currentTimeMillis()).put("cid", "3f9a1c2e7b4d4e8f")
                .put("text", "Are we still meeting in the lab at 3?\nBring the charger.");
        int rounds = 200_000;
        System.out.println("Protocol comparison (same MSG packet, " + rounds + " rounds)");
        for (Codec codec : List.of(new JsonCodec(), new ChtpCodec())) {
            String text = codec.encode(sample);
            // warm-up first, so Java has compiled the code before we time it
            for (int i = 0; i < rounds; i++) codec.decode(codec.encode(sample));

            long start = System.nanoTime();
            for (int i = 0; i < rounds; i++) codec.encode(sample);
            long encodeNs = (System.nanoTime() - start) / rounds;

            start = System.nanoTime();
            for (int i = 0; i < rounds; i++) codec.decode(text);
            long decodeNs = (System.nanoTime() - start) / rounds;

            System.out.printf("  %-5s %4d bytes   encode %5d ns   decode %5d ns%n",
                    codec.name(), text.getBytes(StandardCharsets.UTF_8).length, encodeNs, decodeNs);
        }
    }

    // each sender sends to its own receiver, all pairs at the same time
    static Result runDirectChats(String protocol, int pairs) throws Exception {
        List<Client> senders = new ArrayList<>();
        List<Client> receivers = new ArrayList<>();
        for (int i = 0; i < pairs; i++) {
            senders.add(new Client(protocol, "bench_s" + i));
            receivers.add(new Client(protocol, "bench_r" + i));
        }
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < pairs; i++) {
            Client sender = senders.get(i);
            String chat = "d:bench_r" + i + ":bench_s" + i;
            Thread thread = new Thread(() -> sender.sendMessages(chat));
            thread.start();
            threads.add(thread);
        }
        for (Thread thread : threads) thread.join();
        Result result = Result.collect(receivers);
        senders.forEach(Client::close);
        receivers.forEach(Client::close);
        return result;
    }

    static Result runGroupChat(String protocol, int members) throws Exception {
        Client sender = new Client(protocol, "bench_s0");
        List<Client> receivers = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (int i = 0; i < members; i++) {
            receivers.add(new Client(protocol, "bench_r" + i));
            names.add("bench_r" + i);
        }
        sender.send(new Packet("CREATE_GROUP").put("name", "bench").put("members", String.join(",", names)));
        String chat = "g:" + sender.waitFor("GROUP").get("id");
        sender.sendMessages(chat);
        Result result = Result.collect(receivers);
        sender.close();
        receivers.forEach(Client::close);
        return result;
    }

    static void printHeader() {
        System.out.printf("  %-5s %8s %9s %9s %9s %6s %6s%n", "proto", "clients", "avg ms", "p95 ms", "max ms", "lost", "dups");
    }

    static void printRow(String protocol, int clients, Result r) {
        System.out.printf("  %-5s %8d %9.2f %9.2f %9.2f %6d %6d%n", protocol, clients, r.avgMs, r.p95Ms, r.maxMs, r.lost, r.duplicates);
    }

    // latency = arrival time - send time written in the message (same laptop, same clock)
    record Result(double avgMs, double p95Ms, double maxMs, int lost, int duplicates) {
        static Result collect(List<Client> receivers) throws InterruptedException {
            List<Double> latencies = new ArrayList<>();
            int lost = 0;
            int duplicates = 0;
            for (Client receiver : receivers) {
                Set<String> seenIds = new HashSet<>();
                long deadline = System.currentTimeMillis() + 10_000;
                while (System.currentTimeMillis() < deadline) {
                    Packet p = receiver.inbox.poll(500, TimeUnit.MILLISECONDS);
                    if (p == null && seenIds.size() >= MESSAGES) break;
                    if (p == null || !p.type.equals("MSG")) continue;
                    // seen this id before = duplicate
                    if (!seenIds.add(p.get("id"))) {
                        duplicates++;
                        continue;
                    }
                    long sentAt = Long.parseLong(p.get("text").substring("sent at ".length()));
                    latencies.add((Long.parseLong(p.get("receivedAt")) - sentAt) / 1_000_000.0);
                }
                // every id we never received counts as lost
                lost += MESSAGES - seenIds.size();
            }
            Collections.sort(latencies);
            if (latencies.isEmpty()) return new Result(0, 0, 0, lost, duplicates);
            double sum = 0;
            for (double latency : latencies) sum += latency;
            double p95 = latencies.get((int) Math.ceil(latencies.size() * 0.95) - 1);
            return new Result(sum / latencies.size(), p95, latencies.get(latencies.size() - 1), lost, duplicates);
        }
    }

    // a fake phone using Java's built-in WebSocket client
    static class Client implements WebSocket.Listener {
        final Codec codec;
        final String user;
        final BlockingQueue<Packet> inbox = new LinkedBlockingQueue<>();
        final StringBuilder partial = new StringBuilder();
        final WebSocket ws;

        Client(String protocol, String user) throws Exception {
            this.codec = Codec.forName(protocol);
            this.user = user;
            this.ws = HttpClient.newHttpClient().newWebSocketBuilder()
                    .buildAsync(URI.create(serverUrl + "?proto=" + protocol), this).join();
            send(new Packet("AUTH").put("mode", "register").put("user", user).put("pass", "bench"));
            if (waitFor("AUTH_OK", "ERROR").type.equals("ERROR")) {
                send(new Packet("AUTH").put("mode", "login").put("user", user).put("pass", "bench"));
                waitFor("AUTH_OK");
            }
            send(new Packet("SYNC").put("after", Long.MAX_VALUE));
            waitFor("SYNC_DONE");
        }

        void sendMessages(String chat) {
            for (int i = 0; i < MESSAGES; i++) {
                send(new Packet("SEND").put("chat", chat).put("cid", UUID.randomUUID()).put("text", "sent at " + System.nanoTime()));
                try {
                    Thread.sleep(5);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }

        synchronized void send(Packet packet) {
            ws.sendText(codec.encode(packet), true).join();
        }

        Packet waitFor(String... types) throws InterruptedException {
            while (true) {
                Packet p = inbox.poll(10, TimeUnit.SECONDS);
                if (p == null) throw new RuntimeException(user + " waited too long for " + String.join("/", types));
                if (List.of(types).contains(p.type)) return p;
            }
        }

        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            partial.append(data);
            if (last) {
                Packet packet = codec.decode(partial.toString());
                packet.put("receivedAt", System.nanoTime());
                inbox.add(packet);
                partial.setLength(0);
            }
            ws.request(1);
            return null;
        }

        void close() {
            ws.abort();
        }
    }
}
