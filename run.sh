#!/bin/sh
cd "$(dirname "$0")"
javac -encoding UTF-8 -d out -sourcepath server/src server/src/chat/Main.java server/src/chat/bench/Benchmark.java && java -cp out chat.Main "$@"
