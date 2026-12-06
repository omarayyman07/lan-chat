
package chat.protocol;

public interface Codec {
    String name();

    String encode(Packet packet);

    Packet decode(String text);

    static Codec forName(String name) {
        return "chtp".equals(name) ? new ChtpCodec() : new JsonCodec();
    }
}
