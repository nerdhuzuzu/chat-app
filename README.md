# Java Terminal-Based Real-Time Client–Server Chat Application

[![Install / Download ZIP](https://img.shields.io/badge/Install-Download_ZIP-2ea44f?style=for-the-badge&logo=github)](https://github.com/nerdhuzuzu/chat-app/archive/refs/heads/main.zip)

A multi-client, real-time, two-way command-line chat application built with pure Java TCP Socket Programming (`ServerSocket`, `Socket`, multithreading, `BufferedReader`, `PrintWriter`, `ConcurrentHashMap`).

> **Quick Install:** Click **Install / Download ZIP** above to download `chat-app-main.zip`, extract it, open a terminal in the extracted folder, and follow the [Compilation](#compilation) & [Running the Application](#running-the-application) steps below.

## Project Structure

```text
.
├── src/
│   ├── Server.java         # Accepts connections, handles server commands & broadcasts
│   ├── ClientHandler.java  # Per-client thread handling registration, routing & commands
│   └── Client.java         # Terminal client with separate sender and receiver threads
├── README.md
└── .gitignore
```

## Prerequisites

- **Java Development Kit (JDK) 17 or later** (tested on JDK 21)
- No external libraries or frameworks required.

## Compilation

From the project root directory, compile all Java source files into the `out/` directory:

```bash
javac -d out src/*.java
```

## Running the Application

Run the server and each client in separate terminal windows.

### Terminal 1 – Start the Server

Interactive mode (prompts for port, press `Enter` for default `5000`):

```bash
java -cp out Server
```

Or specify the port directly as a command-line argument:

```bash
java -cp out Server 5000
```

### Terminal 2 & 3 – Start Clients

Interactive mode (prompts for server IP, port, and username; press `Enter` for default `127.0.0.1` and `5000`):

```bash
java -cp out Client
```

Or pass host and port directly as command-line arguments:

```bash
java -cp out Client 127.0.0.1 5000
```

## Available Commands

### Client Commands

| Command | Description |
| :--- | :--- |
| `/help` | Display available client commands |
| `/name <username>` | Change your username (validated for uniqueness) |
| `/msg <username> <message>` | Send a private message to a connected user |
| `/quit` | Disconnect gracefully from the server |

Any regular non-empty text sent by a client is broadcast to all other connected clients with the sender's username.

### Server Commands

| Command | Description |
| :--- | :--- |
| `/clients` | List all currently connected clients and their addresses |
| `/broadcast <message>` | Send a message from `[Server]` to all connected clients |
| `/msg <username> <message>` | Send a private message from `[Server]` to a specific client |
| `/help` | Display available server commands |
| `/shutdown` | Notify all clients, close connections, and shut down safely |

Typing plain text (without a leading `/`) in the server terminal also broadcasts a `[Server]: <message>` reply to all connected clients.

## Features & Error Handling

- **Concurrent Multi-Client Support:** Dedicated `ClientHandler` thread per client and `ConcurrentHashMap` for thread-safe client tracking.
- **Simultaneous Two-Way Communication:** `Client` uses separate receiver and sender threads so incoming messages appear immediately without waiting for user input.
- **Validation & Recovery:** Handles invalid IP addresses, invalid port numbers (`1–65535`), connection refused/timeouts, duplicate usernames, empty messages, unknown commands, unexpected client disconnections, and safe server shutdown.
