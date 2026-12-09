package chat.protocol;

import java.util.LinkedHashMap;
import java.util.Map;

// One message between phone and server: a type (SEND, MSG, ACK, ...) plus text fields.
// Both protocols (JSON and CHTP) are just different ways of writing a Packet as text.
public class Packet {
    public final String type;
    public final Map<String, String> fields = new LinkedHashMap<>();

    public Packet(String type) {
        this.type = type;
    }

    // returns this so we can chain: new Packet("PONG").put("t", ...)
    public Packet put(String name, Object value) {
        fields.put(name, String.valueOf(value));
        return this;
    }

    // a missing field means a bad packet, so throw and let the server answer ERROR
    public String get(String name) {
        String value = fields.get(name);
        if (value == null) {
            throw new IllegalArgumentException(type + " packet is missing the field '" + name + "'");
        }
        return value;
    }

    public String get(String name, String defaultValue) {
        return fields.getOrDefault(name, defaultValue);
    }
}
