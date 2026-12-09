package chat.store;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// Saves users, groups and messages in three text files and keeps a copy in memory.
// Files are append-only: one record per line, fields separated by tabs.
public class Store {
    private final Path usersFile;
    private final Path groupsFile;
    private final Path messagesFile;

    private final Map<String, String[]> users = new LinkedHashMap<>();
    private final List<Group> groups = new ArrayList<>();
    private final List<Message> messages = new ArrayList<>();
    // "sender|cid" -> message, used to catch duplicates quickly
    private final Map<String, Message> messagesByCid = new HashMap<>();

    public Store(Path folder) throws IOException {
        Files.createDirectories(folder);
        usersFile = folder.resolve("users.txt");
        groupsFile = folder.resolve("groups.txt");
        messagesFile = folder.resolve("messages.txt");

        // load everything back at start-up, so a restart loses nothing
        for (String[] f : readFile(usersFile)) {
            users.put(f[0], new String[]{f[1], f[2]});
        }
        for (String[] f : readFile(groupsFile)) {
            groups.add(new Group(Integer.parseInt(f[0]), f[1], List.of(f[2].split(","))));
        }
        for (String[] f : readFile(messagesFile)) {
            Message m = new Message(Long.parseLong(f[0]), f[1], f[2], Long.parseLong(f[3]), f[4], f[5]);
            messages.add(m);
            messagesByCid.put(m.from() + "|" + m.cid(), m);
        }
        System.out.println("Loaded " + users.size() + " users, " + groups.size() + " groups and "
                + messages.size() + " messages from " + folder.toAbsolutePath());
    }

    public boolean userExists(String name) {
        return users.containsKey(name);
    }

    public List<String> allUsers() {
        return new ArrayList<>(users.keySet());
    }

    // we never store the password, only a random salt and SHA-256(salt + password)
    public void addUser(String name, String password) throws IOException {
        String salt = randomHex();
        String hash = sha256(salt + password);
        appendLine(usersFile, name, salt, hash);
        users.put(name, new String[]{salt, hash});
    }

    public boolean checkPassword(String name, String password) {
        String[] saltAndHash = users.get(name);
        return saltAndHash != null && sha256(saltAndHash[0] + password).equals(saltAndHash[1]);
    }

    public Group createGroup(String name, List<String> members) throws IOException {
        Group group = new Group(groups.size() + 1, name, List.copyOf(members));
        appendLine(groupsFile, String.valueOf(group.id()), group.name(), String.join(",", group.members()));
        groups.add(group);
        return group;
    }

    public List<Group> groupsOf(String user) {
        List<Group> result = new ArrayList<>();
        for (Group group : groups) {
            if (group.members().contains(user)) result.add(group);
        }
        return result;
    }

    // "d:alice:bob" = direct chat (names sorted), "g:3" = group 3; unknown chats have no members
    public List<String> membersOf(String chat) {
        String[] parts = chat.split(":");
        if (parts.length == 3 && parts[0].equals("d") && parts[1].compareTo(parts[2]) < 0
                && userExists(parts[1]) && userExists(parts[2])) {
            return List.of(parts[1], parts[2]);
        }
        if (parts.length == 2 && parts[0].equals("g") && parts[1].matches("\\d{1,9}")) {
            int id = Integer.parseInt(parts[1]);
            if (id >= 1 && id <= groups.size()) return groups.get(id - 1).members();
        }
        return List.of();
    }

    // ids count up 1, 2, 3, ... phones use the last id they have for SYNC
    public Message saveMessage(String chat, String from, String cid, String text) throws IOException {
        Message m = new Message(messages.size() + 1, chat, from, System.currentTimeMillis(), cid, text);
        appendLine(messagesFile, String.valueOf(m.id()), m.chat(), m.from(), String.valueOf(m.time()), m.cid(), m.text());
        messages.add(m);
        messagesByCid.put(from + "|" + cid, m);
        return m;
    }

    public Message findMessage(String from, String cid) {
        return messagesByCid.get(from + "|" + cid);
    }

    // ids start at 1, so message id n is at index n - 1
    public List<Message> messagesAfter(long afterId) {
        int start = (int) Math.max(0, Math.min(afterId, messages.size()));
        return new ArrayList<>(messages.subList(start, messages.size()));
    }

    // escape tabs and new lines so one record always stays on one line
    private static void appendLine(Path file, String... fields) throws IOException {
        StringBuilder line = new StringBuilder();
        for (String field : fields) {
            if (line.length() > 0) line.append('\t');
            line.append(field.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r"));
        }
        Files.writeString(file, line + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    private static List<String[]> readFile(Path file) throws IOException {
        List<String[]> records = new ArrayList<>();
        if (!Files.exists(file)) return records;
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (line.isEmpty()) continue;
            String[] fields = line.split("\t", -1);
            for (int i = 0; i < fields.length; i++) fields[i] = unescape(fields[i]);
            records.add(fields);
        }
        return records;
    }

    private static String unescape(String text) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\' && i + 1 < text.length()) {
                char next = text.charAt(++i);
                out.append(next == 't' ? '\t' : next == 'n' ? '\n' : next == 'r' ? '\r' : next);
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    private static String sha256(String text) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static String randomHex() {
        byte[] bytes = new byte[16];
        new SecureRandom().nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
