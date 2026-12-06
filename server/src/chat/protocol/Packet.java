
package chat.protocol;

import java.util.LinkedHashMap;
import java.util.Map;

public class Packet {
    public final String type;
    public final Map<String, String> fields = new LinkedHashMap<>();

    public Packet(String type) {
        this.type = type;
    }

    public Packet put(String name, Object value) {
        fields.put(name, String.valueOf(value));
        return this;
    }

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
