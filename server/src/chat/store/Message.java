package chat.store;

import chat.protocol.Packet;

// One saved chat message. cid is the random id made by the sender's phone.
public record Message(long id, String chat, String from, long time, String cid, String text) {
    // type is "MSG" (a message for you) or "ACK" (your message was saved)
    public Packet toPacket(String type) {
        return new Packet(type)
                .put("id", id)
                .put("chat", chat)
                .put("from", from)
                .put("time", time)
                .put("cid", cid)
                .put("text", text);
    }
}
