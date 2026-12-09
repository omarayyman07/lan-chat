package chat.protocol;

// An application-layer protocol: turns a Packet into text and back.
public interface Codec {
    String name();

    String encode(Packet packet);

    Packet decode(String text);

    // "chtp" gives our own protocol, anything else gives JSON
    static Codec forName(String name) {
        return "chtp".equals(name) ? new ChtpCodec() : new JsonCodec();
    }
}
