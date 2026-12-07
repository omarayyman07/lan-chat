@echo off
cd /d "%~dp0"
javac -encoding UTF-8 -d out -sourcepath server\src server\src\chat\Main.java server\src\chat\bench\Benchmark.java || (pause & exit /b 1)
java -cp out chat.Main %*
pause
