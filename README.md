# LAN Chat

CSEN 503 networks project. A laptop runs the server and our phones connect to it over the same Wi-Fi to chat.

## 1. Running it

1. Install Java 17 or newer.
2. Download the repo (Code > Download ZIP) and unzip it.
3. Double-click `run.bat` on Windows, or run `sh run.sh` on Mac/Linux.
4. The server prints an address like `http://192.168.1.9:8080`. Open it on the phones and create an account.
5. The dashboard is at the same address + `/dashboard`.

Benchmark: run `run.bat 8081 bench-data` in one terminal, then `java -cp out chat.bench.Benchmark` in another.
