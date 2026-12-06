package chat.store;

import chat.protocol.Packet;

/**
 * One chat message.
 *
 * id   - given by the server, counts up 1, 2, 3, ...  Phones remember the highest id they have,
 *        and after being offline they ask for "every message after that id".
 * chat - which conversation: "d:alice:bob" for a direct chat, "g:3" for group 3
 * from - the sender's username
 * time - when the server received it (milliseconds since 1970)
 * cid  - a random id made by the sender's phone, used to spot a message sent twice
 * text - the message itself
 */
public record Message(long id, String chat, String from, long time, String cid, String text) {

    /** Turns the message into a packet: type "MSG" (a message for you) or "ACK" (your message was saved). */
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
