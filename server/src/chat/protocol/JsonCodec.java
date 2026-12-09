package chat.protocol;

import java.util.LinkedHashMap;
import java.util.Map;

// Protocol 1: JSON. One flat object, every value is a string:
// {"type":"SEND","chat":"d:alice:bob","cid":"a1b2","text":"hi"}
public class JsonCodec implements Codec {
    public String name() {
        return "json";
    }

    public String encode(Packet packet) {
        StringBuilder json = new StringBuilder("{\"type\":" + quote(packet.type));
        for (Map.Entry<String, String> field : packet.fields.entrySet()) {
            json.append(',').append(quote(field.getKey())).append(':').append(quote(field.getValue()));
        }
        return json.append('}').toString();
    }

    // special characters must be escaped, e.g. a quote becomes \" and a new line becomes \n
    private static String quote(String text) {
        StringBuilder out = new StringBuilder("\"");
        for (char c : text.toCharArray()) {
            if (c == '"') out.append("\\\"");
            else if (c == '\\') out.append("\\\\");
            else if (c == '\n') out.append("\\n");
            else if (c == '\r') out.append("\\r");
            else if (c == '\t') out.append("\\t");
            else if (c < 32) out.append(String.format("\\u%04x", (int) c));
            else out.append(c);
        }
        return out.append('"').toString();
    }

    // any mistake in the text throws IllegalArgumentException, which becomes ERROR bad_packet
    public Packet decode(String text) {
        Reader reader = new Reader(text);
        Map<String, String> fields = new LinkedHashMap<>();
        reader.expect('{');
        while (!reader.tryRead('}')) {
            if (!fields.isEmpty()) reader.expect(',');
            String name = reader.readString();
            reader.expect(':');
            fields.put(name, reader.readString());
        }
        reader.expectEnd();

        String type = fields.remove("type");
        if (type == null) throw new IllegalArgumentException("JSON packet has no \"type\"");
        Packet packet = new Packet(type);
        fields.forEach(packet::put);
        return packet;
    }

    // small hand-written reader that walks through the text one character at a time
    private static class Reader {
        private final String text;
        private int pos = 0;

        Reader(String text) {
            this.text = text;
        }

        private void skipSpaces() {
            while (pos < text.length() && Character.isWhitespace(text.charAt(pos))) pos++;
        }

        private char next() {
            if (pos >= text.length()) throw new IllegalArgumentException("JSON ended too early");
            return text.charAt(pos++);
        }

        void expect(char c) {
            skipSpaces();
            if (next() != c) throw new IllegalArgumentException("JSON: expected '" + c + "' at position " + (pos - 1));
        }

        boolean tryRead(char c) {
            skipSpaces();
            if (pos < text.length() && text.charAt(pos) == c) {
                pos++;
                return true;
            }
            return false;
        }

        void expectEnd() {
            skipSpaces();
            if (pos != text.length()) throw new IllegalArgumentException("JSON: unexpected text after '}'");
        }

        // reads "..." and undoes the escaping
        String readString() {
            expect('"');
            StringBuilder out = new StringBuilder();
            while (true) {
                char c = next();
                if (c == '"') return out.toString();
                if (c != '\\') {
                    out.append(c);
                    continue;
                }
                char escaped = next();
                if (escaped == 'n') out.append('\n');
                else if (escaped == 'r') out.append('\r');
                else if (escaped == 't') out.append('\t');
                else if (escaped == 'b') out.append('\b');
                else if (escaped == 'f') out.append('\f');
                else if (escaped == 'u') {
                    out.append((char) Integer.parseInt(text.substring(pos, pos + 4), 16));
                    pos += 4;
                } else out.append(escaped);
            }
        }
    }
}
