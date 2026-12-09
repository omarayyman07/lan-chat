package chat.store;

import chat.protocol.Packet;

import java.util.List;

// A group chat. Its chat id is "g:" + id.
public record Group(int id, String name, List<String> members) {
    public Packet toPacket() {
        return new Packet("GROUP")
                .put("id", id)
                .put("name", name)
                .put("members", String.join(",", members));
    }
}
