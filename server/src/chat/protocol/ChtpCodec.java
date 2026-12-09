package chat.protocol;

import java.util.Map;

// Protocol 2: CHTP/1, designed by us. A header line, then one name:length:value line per field:
//   CHTP/1 SEND
//   chat:11:d:alice:bob
//   text:2:hi
// Because the length comes first, a value can contain ":" or new lines with no escaping.
public class ChtpCodec implements Codec {
    private static final String HEADER = "CHTP/1 ";

    public String name() {
        return "chtp";
    }

    public String encode(Packet packet) {
        StringBuilder text = new StringBuilder(HEADER + packet.type + "\n");
        for (Map.Entry<String, String> field : packet.fields.entrySet()) {
            String value = field.getValue();
            // length is counted in characters, same as JavaScript string.length on the phone
            text.append(field.getKey()).append(':').append(value.length()).append(':').append(value).append('\n');
        }
        return text.toString();
    }

    public Packet decode(String text) {
        if (!text.startsWith(HEADER)) throw new IllegalArgumentException("CHTP: message must start with 'CHTP/1 '");
        int headerEnd = text.indexOf('\n');
        if (headerEnd < 0) throw new IllegalArgumentException("CHTP: the header line must end with a newline");
        Packet packet = new Packet(text.substring(HEADER.length(), headerEnd));

        int pos = headerEnd + 1;
        while (pos < text.length()) {
            int colon1 = text.indexOf(':', pos);
            int colon2 = text.indexOf(':', colon1 + 1);
            if (colon1 < 0 || colon2 < 0) throw new IllegalArgumentException("CHTP: a field line must be name:length:value");

            String name = text.substring(pos, colon1);
            // jump exactly length characters, then the next character must be the new line
            int length = Integer.parseInt(text.substring(colon1 + 1, colon2));
            int valueStart = colon2 + 1;
            int valueEnd = valueStart + length;
            if (length < 0 || valueEnd >= text.length() || text.charAt(valueEnd) != '\n') {
                throw new IllegalArgumentException("CHTP: the length of '" + name + "' does not match its value");
            }
            packet.put(name, text.substring(valueStart, valueEnd));
            pos = valueEnd + 1;
        }
        return packet;
    }
}
