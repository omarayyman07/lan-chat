package chat.service;

import chat.metrics.Metrics;
import chat.net.ClientSession;
import chat.protocol.Packet;
import chat.store.Group;
import chat.store.Message;
import chat.store.Store;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

// The chat logic: login, sending messages, offline sync and groups.
// Every public method is synchronized, so the server handles one packet at a time.
// That keeps message ids in order, which is what makes SYNC work.
public class ChatService {
    private final Store store;
    private final Metrics metrics;
    private final List<ClientSession> sessions = new ArrayList<>();
    // login token -> username, so a phone can reconnect without the password
    private final Map<String, String> tokens = new HashMap<>();

    public ChatService(Store store, Metrics metrics) {
        this.store = store;
        this.metrics = metrics;
    }

    public synchronized void onConnect(ClientSession s) {
        sessions.add(s);
        metrics.countConnection();
        System.out.println("+ " + s.address + " connected using " + s.codec.name() + "  (" + sessions.size() + " connected)");
    }

    public synchronized void onDisconnect(ClientSession s) {
        sessions.remove(s);
        System.out.println("- " + s.address + " (" + s.user + ") disconnected  (" + sessions.size() + " connected)");
        if (s.user != null) sendToEveryone(usersPacket());
    }

    // called for every packet a phone sends
    public synchronized void onMessage(ClientSession s, String text) {
        Packet p;
        try {
            // decode with this phone's own protocol (JSON or CHTP)
            p = s.codec.decode(text);
        } catch (RuntimeException e) {
            // broken packet: answer with an error but keep the connection open
            metrics.countBadPacket();
            sendError(s, "bad_packet", e.getMessage());
            return;
        }
        metrics.countReceived(s.codec.name(), text);

        try {
            if (p.type.equals("PING")) {
                s.rttMillis = Long.parseLong(p.get("rtt", "-1"));
                send(s, new Packet("PONG").put("t", p.get("t", "")));
            } else if (p.type.equals("AUTH")) {
                handleAuth(s, p);
            // everything below needs a logged-in user
            } else if (s.user == null) {
                sendError(s, "not_logged_in", "Log in first");
            } else if (p.type.equals("SYNC")) {
                handleSync(s, p);
            } else if (p.type.equals("SEND")) {
                handleSend(s, p);
            } else if (p.type.equals("CREATE_GROUP")) {
                handleCreateGroup(s, p);
            } else {
                sendError(s, "unknown_type", "Unknown packet type " + p.type);
            }
        } catch (IllegalArgumentException e) {
            sendError(s, "bad_packet", e.getMessage());
        } catch (IOException e) {
            sendError(s, "server_error", "Could not save. Please try again.");
        }
    }

    // mode is "register", "login" or "token" (automatic re-login after a reconnect)
    private void handleAuth(ClientSession s, Packet p) throws IOException {
        String mode = p.get("mode");
        String user;
        if (mode.equals("token")) {
            user = tokens.get(p.get("token"));
            if (user == null) {
                sendError(s, "auth_failed", "Please log in again");
                return;
            }
        } else {
            user = p.get("user").trim().toLowerCase();
            String password = p.get("pass");
            if (mode.equals("register")) {
                if (!user.matches("[a-z0-9_]{3,16}")) {
                    sendError(s, "auth_failed", "Username: 3-16 letters, digits or _");
                    return;
                }
                if (password.length() < 4) {
                    sendError(s, "auth_failed", "Password: at least 4 characters");
                    return;
                }
                if (store.userExists(user)) {
                    sendError(s, "auth_failed", "That username is taken");
                    return;
                }
                store.addUser(user, password);
            } else if (!store.checkPassword(user, password)) {
                sendError(s, "auth_failed", "Wrong username or password");
                return;
            }
        }

        s.user = user;
        String token = mode.equals("token") ? p.get("token") : newToken(user);
        send(s, new Packet("AUTH_OK").put("user", user).put("token", token));
        sendToEveryone(usersPacket());
        for (Group group : store.groupsOf(user)) {
            send(s, group.toPacket());
        }
    }

    // send every message newer than the phone's last id, but only from chats it belongs to
    private void handleSync(ClientSession s, Packet p) {
        long after = Long.parseLong(p.get("after"));
        for (Message m : store.messagesAfter(after)) {
            if (store.membersOf(m.chat()).contains(s.user)) {
                send(s, m.toPacket("MSG"));
            }
        }
        send(s, new Packet("SYNC_DONE"));
        // only now start pushing new messages, so old ones never arrive after new ones
        s.live = true;
    }

    private void handleSend(ClientSession s, Packet p) throws IOException {
        String chat = p.get("chat");
        String cid = p.get("cid");
        String text = p.get("text");
        List<String> members = store.membersOf(chat);
        if (!s.live) {
            sendError(s, "not_synced", "Send SYNC first");
            return;
        }
        if (!members.contains(s.user)) {
            sendError(s, "bad_chat", "You are not in this chat");
            return;
        }
        if (text.isBlank() || text.length() > 4000) {
            sendError(s, "bad_packet", "A message must be 1-4000 characters");
            return;
        }

        // same sender + same cid = the phone re-sent after a reconnect:
        // just send the ACK again, do not save or deliver it twice
        Message existing = store.findMessage(s.user, cid);
        if (existing != null) {
            metrics.countDuplicate();
            send(s, existing.toPacket("ACK"));
            return;
        }

        // saved to disk BEFORE the ACK, so an acknowledged message is never lost
        Message m = store.saveMessage(chat, s.user, cid, text);
        metrics.countMessage();
        send(s, m.toPacket("ACK"));
        // deliver live to the other members, each in their own protocol
        for (ClientSession other : sessions) {
            if (other != s && other.live && members.contains(other.user)) {
                send(other, m.toPacket("MSG"));
            }
        }
    }

    // the creator is always a member, the rest come from a comma-separated list
    private void handleCreateGroup(ClientSession s, Packet p) throws IOException {
        String name = p.get("name").trim();
        List<String> members = new ArrayList<>(List.of(s.user));
        for (String member : p.get("members").split(",")) {
            member = member.trim().toLowerCase();
            if (member.isEmpty() || members.contains(member)) continue;
            if (!store.userExists(member)) {
                sendError(s, "bad_group", "No such user: " + member);
                return;
            }
            members.add(member);
        }
        if (name.isEmpty() || members.size() < 2) {
            sendError(s, "bad_group", "A group needs a name and at least one other member");
            return;
        }
        Group group = store.createGroup(name, members);
        for (ClientSession other : sessions) {
            if (members.contains(other.user)) send(other, group.toPacket());
        }
    }

    private Packet usersPacket() {
        List<String> online = new ArrayList<>();
        for (ClientSession s : sessions) {
            if (s.user != null && !online.contains(s.user)) online.add(s.user);
        }
        return new Packet("USERS")
                .put("all", String.join(",", store.allUsers()))
                .put("online", String.join(",", online));
    }

    private void sendToEveryone(Packet p) {
        for (ClientSession s : sessions) {
            if (s.user != null) send(s, p);
        }
    }

    // encode in the receiver's protocol, so JSON and CHTP phones can chat with each other
    private void send(ClientSession s, Packet p) {
        String text = s.codec.encode(p);
        metrics.countSent(s.codec.name(), text);
        s.sendText(text);
    }

    private void sendError(ClientSession s, String code, String message) {
        send(s, new Packet("ERROR").put("code", code).put("msg", message));
    }

    // 16 random bytes as hex
    private String newToken(String user) {
        byte[] bytes = new byte[16];
        new SecureRandom().nextBytes(bytes);
        String token = HexFormat.of().formatHex(bytes);
        tokens.put(token, user);
        return token;
    }

    public synchronized String metricsJson() {
        return metrics.toJson(sessions);
    }
}
