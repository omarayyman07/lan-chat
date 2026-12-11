# LAN Chat

CSEN 503 networks project. A laptop runs the server and our phones connect to it over the same Wi-Fi to chat.

## 1. Running it

1. Install Java 17 or newer.
2. Download the repo (Code > Download ZIP) and unzip it.
3. Double-click `run.bat` on Windows, or run `sh run.sh` on Mac/Linux.
4. The server prints an address like `http://192.168.1.9:8080`. Open it on the phones and create an account.
5. The dashboard is at the same address + `/dashboard`.

Benchmark: run `run.bat 8081 bench-data` in one terminal, then `java -cp out chat.bench.Benchmark` in another.

## 2. Architecture

The server code is in `server/src/chat` and the phone page is in `web`. The server listens on port 8080. A phone opens the page in its browser and then keeps a WebSocket connection open to the server.

### Network and transport
- All devices are on the same Wi-Fi, so the phones reach the laptop by its local IP. The server prints this IP when it starts.
- We use TCP because chat messages must not get lost or arrive out of order.
- Each phone gets its own thread on the server, so one slow phone doesn't hold up the others.
- A browser can't open a plain TCP socket, so we use WebSocket. We wrote the handshake and the frame reading ourselves in `WebSocket.java`.
- Phones send a PING every 3 seconds. If the server hears nothing from a phone for 20 seconds it closes that connection. If a phone gets no PONG for 9 seconds it reconnects.

### Application layer protocols
Every message is a packet with a type and some fields. A phone picks JSON or CHTP when it connects (`/ws?proto=json` or `/ws?proto=chtp`). The server reads with the sender's protocol and replies in the receiver's, so a JSON phone and a CHTP phone can still chat.

JSON:
```
{"type":"SEND","chat":"d:alice:bob","cid":"a1b2","text":"hi"}
```

CHTP, our own protocol:
```
CHTP/1 SEND
chat:11:d:alice:bob
cid:4:a1b2
text:2:hi
```

In CHTP every field is `name:length:value`. Because the length is given, a value can contain `:` or a new line without escaping.

Phone to server: AUTH, SYNC, SEND, CREATE_GROUP, PING.
Server to phone: AUTH_OK, USERS, GROUP, MSG, ACK, SYNC_DONE, PONG, ERROR.

### Phone client
- `app.js` keeps the WebSocket open, reconnects by itself and shows the chats.
- A message that wasn't confirmed yet stays in an outbox (saved in localStorage) and is sent again after reconnecting.
- On a phone it shows either the chat list or the open chat. On a bigger screen it shows both.

### Reliability
- No loss: the server saves a message to a file before it sends the ACK, and the phone keeps the message until it gets that ACK.
- No duplicates: every message has a `cid`. If the same `cid` comes again, the server only sends the ACK again and doesn't save it twice. The phone also stores messages by their id.
- Offline sync: the phone remembers the last message id it got. After reconnecting it sends SYNC with that id and the server sends everything newer.

## 3. Additional features 
1. Accounts and saved history. Users register with a password (stored as a salted SHA-256 hash). Users, groups and messages are saved in text files in `data/`, so nothing is lost when the server restarts, and logging in from another device brings back the whole history.
2. Group chat. You can make a group from the page. Group messages go to every member, and members who were offline get them through SYNC.

Storage details: data is kept in plain text files (`users.txt`, `groups.txt`, `messages.txt`), one record per line, only added at the end, and read back into memory at startup. Passwords are never saved in plain text: each user gets a random salt and the file stores SHA-256(salt + password).

## 4. Server metrics
Open `/dashboard`. It shows the active connections, packets and bytes per second, number of messages, duplicates dropped, bad packets, the totals for each protocol, and the round-trip time of each phone. It updates every second.

## 5. Performance
Measured with `Benchmark.java` on the laptop, 200 messages per sender:

| Test | JSON | CHTP |
|---|---|---|
| Latency, 1 sender (average) | 1.97 ms | 1.60 ms |
| Packet size | 177 B | 165 B |
| Encode / decode time | 917 / 1193 ns | 196 / 361 ns |
| 16 clients (average) | 2.96 ms | 2.44 ms |
| 32 clients (average) | 123 ms | 63 ms |
| Group of 16 (average) | 1.33 ms | 1.25 ms |

No message was lost or duplicated in any run. Latency goes up a lot at 32 clients because the server handles one message at a time and writes each one to a file.

## 6. Code map
- `server/src/chat/net`: TCP server, WebSocket, one session per phone
- `server/src/chat/protocol`: Packet, JSON and CHTP
- `server/src/chat/service`: the chat logic
- `server/src/chat/store`: saving to files
- `server/src/chat/metrics`: numbers for the dashboard
- `server/src/chat/bench`: the benchmark
- `web`: the phone page and the dashboard
- `design-document.pdf`: our design document
