package chat.store;

import chat.protocol.Packet;

import java.util.List;

/** A group chat. Its chat id is "g:" + id, for example "g:3". */
public record Group(int id, String name, List<String> members) {

    /** GROUP packet: tells a phone about a group it belongs to. Members are sent comma-separated. */
    public Packet toPacket() {
        return new Packet("GROUP")
                .put("id", id)
                .put("name", name)
                .put("members", String.join(",", members));
    }
}
