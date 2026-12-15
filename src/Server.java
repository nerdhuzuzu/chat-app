import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Terminal-based multi-client TCP chat server.
 * Listens for incoming client connections, spawns a dedicated ClientHandler thread
 * per client, and accepts live server console commands for broadcasting, private
 * messaging, listing clients, and shutting down cleanly.
 */
public class Server {

    public static final int DEFAULT_PORT = 5000;
    private static final int MAX_USERNAME_LENGTH = 24;

    private final int port;
    private final ConcurrentHashMap<String, ClientHandler> clients = new ConcurrentHashMap<>();
    private final AtomicBoolean shuttingDown = new AtomicBoolean(false);

    private volatile boolean running = true;
    private volatile ServerSocket serverSocket;

    public Server(int port) {
        this.port = port;
    }

    public static void main(String[] args) {
        int port = resolvePort(args);
        Server server = new Server(port);

        // Ensure Ctrl+C or external termination triggers graceful cleanup
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            if (!server.shuttingDown.get()) {
                server.shutdown(false);
            }
        }, "Server-Shutdown-Hook"));

        server.start();
    }

    /**
     * Resolves the server port from CLI arguments or interactive terminal input.
     */
    private static int resolvePort(String[] args) {
        if (args.length > 0) {
            try {
                int parsed = Integer.parseInt(args[0].trim());
                if (isValidPort(parsed)) {
                    return parsed;
                }
                System.err.println("[Error] Port must be between 1 and 65535. Using default port " + DEFAULT_PORT + ".");
                return DEFAULT_PORT;
            } catch (NumberFormatException e) {
                System.err.println("[Error] Invalid port argument '" + args[0] + "'. Using default port " + DEFAULT_PORT + ".");
                return DEFAULT_PORT;
            }
        }

        BufferedReader console = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        while (true) {
            System.out.print("Enter server port (press Enter for default " + DEFAULT_PORT + "): ");
            System.out.flush();
            try {
                String line = console.readLine();
                if (line == null || line.trim().isEmpty()) {
                    return DEFAULT_PORT;
                }
                int parsed = Integer.parseInt(line.trim());
                if (isValidPort(parsed)) {
                    return parsed;
                }
                System.out.println("[Error] Port must be between 1 and 65535.");
            } catch (NumberFormatException e) {
                System.out.println("[Error] Invalid port number. Please enter digits between 1 and 65535.");
            } catch (IOException e) {
                System.out.println("[Error] Failed to read input. Using default port " + DEFAULT_PORT + ".");
                return DEFAULT_PORT;
            }
        }
    }

    private static boolean isValidPort(int port) {
        return port >= 1 && port <= 65535;
    }

    /**
     * Starts the ServerSocket, connection-acceptor thread, and server console loop.
     */
    public void start() {
        try {
            serverSocket = new ServerSocket(port);
        } catch (IOException e) {
            System.err.println("[Error] Could not start server on port " + port + ": " + e.getMessage());
            return;
        }

        printConsole("==============================================");
        printConsole("  Java CLI Chat Server started on port " + port);
        printConsole("  Type /help for available server commands.");
        printConsole("==============================================");

        Thread acceptThread = new Thread(this::acceptClients, "Server-Accept-Thread");
        acceptThread.start();

        handleServerConsole();
    }

    /**
     * Continuously accepts incoming client sockets until the server shuts down.
     */
    private void acceptClients() {
        while (running) {
            try {
                Socket clientSocket = serverSocket.accept();
                if (!running) {
                    closeQuietly(clientSocket);
                    break;
                }
                ClientHandler handler = new ClientHandler(clientSocket, this);
                Thread clientThread = new Thread(handler, "ClientHandler-" + clientSocket.getPort());
                clientThread.start();
            } catch (SocketException e) {
                // Expected when serverSocket is closed during shutdown
                if (running) {
                    printConsole("[Error] Socket error while accepting connection: " + e.getMessage());
                }
            } catch (IOException e) {
                if (running) {
                    printConsole("[Error] Failed to accept client connection: " + e.getMessage());
                }
            }
        }
    }

    /**
     * Reads commands and messages from the server terminal so the server operator
     * can communicate in real time alongside connected clients.
     */
    private void handleServerConsole() {
        BufferedReader console = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        try {
            while (running) {
                String input = console.readLine();
                if (input == null) {
                    // EOF on stdin (e.g., closed input stream)
                    break;
                }
                String trimmed = input.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }

                if (trimmed.startsWith("/")) {
                    processServerCommand(trimmed);
                } else {
                    clearLastInputLine();
                    broadcastFromServer(trimmed);
                }
            }
        } catch (IOException e) {
            if (running) {
                printConsole("[Error] Console input error: " + e.getMessage());
            }
        }
    }

    /**
     * Parses and executes server-side slash commands.
     */
    private void processServerCommand(String commandLine) {
        String[] parts = commandLine.split("\\s+", 3);
        String cmd = parts[0].toLowerCase(Locale.ROOT);

        switch (cmd) {
            case "/help":
                printServerHelp();
                break;

            case "/clients":
                listConnectedClients();
                break;

            case "/broadcast":
                String broadcastMsg = commandLine.length() > "/broadcast".length()
                        ? commandLine.substring("/broadcast".length()).trim()
                        : "";
                if (broadcastMsg.isEmpty()) {
                    printConsole("[Usage] /broadcast <message>");
                } else {
                    broadcastFromServer(broadcastMsg);
                }
                break;

            case "/msg":
                if (parts.length < 3 || parts[2].trim().isEmpty()) {
                    printConsole("[Usage] /msg <username> <message>");
                } else {
                    sendPrivateMessage("Server", null, parts[1].trim(), parts[2].trim());
                }
                break;

            case "/shutdown":
                shutdown(true);
                break;

            default:
                printConsole("[Error] Unknown command '" + parts[0] + "'. Type /help for available commands.");
                break;
        }
    }

    private void printServerHelp() {
        printConsole("Available Server Commands:");
        printConsole("  /clients                - Display all connected clients");
        printConsole("  /broadcast <message>    - Send a message to all clients (or type text directly)");
        printConsole("  /msg <user> <message>   - Send a private message to a specific client");
        printConsole("  /help                   - Display this help message");
        printConsole("  /shutdown               - Shut down the server safely");
    }

    private void listConnectedClients() {
        if (clients.isEmpty()) {
            printConsole("[Server] No clients currently connected.");
            return;
        }
        List<String> names = new ArrayList<>();
        for (ClientHandler handler : clients.values()) {
            names.add(handler.getUsername() + " (" + handler.getRemoteAddress() + ")");
        }
        Collections.sort(names, String.CASE_INSENSITIVE_ORDER);
        printConsole("[Server] Connected clients (" + names.size() + "):");
        for (String entry : names) {
            printConsole("  - " + entry);
        }
    }

    /**
     * Validates a proposed username for syntax and reserved names.
     *
     * @return null if valid, or a human-readable error message if invalid
     */
    public String validateUsernameFormat(String rawUsername) {
        if (rawUsername == null || rawUsername.trim().isEmpty()) {
            return "Username cannot be empty.";
        }
        String trimmed = rawUsername.trim();
        if (trimmed.length() > MAX_USERNAME_LENGTH) {
            return "Username cannot exceed " + MAX_USERNAME_LENGTH + " characters.";
        }
        if (trimmed.contains(" ") || trimmed.contains("\t")) {
            return "Username cannot contain spaces.";
        }
        if (trimmed.startsWith("/")) {
            return "Username cannot start with '/'.";
        }
        if ("server".equalsIgnoreCase(trimmed)) {
            return "Username 'Server' is reserved.";
        }
        return null;
    }

    /**
     * Atomically registers a new client username in the active clients map.
     *
     * @return null if registration succeeds, or an error reason if invalid/duplicate
     */
    public String registerClient(String rawUsername, ClientHandler handler) {
        String formatError = validateUsernameFormat(rawUsername);
        if (formatError != null) {
            return formatError;
        }
        String username = rawUsername.trim();
        String key = username.toLowerCase(Locale.ROOT);
        ClientHandler existing = clients.putIfAbsent(key, handler);
        if (existing != null) {
            return "Username '" + username + "' is already taken. Please choose another.";
        }
        return null;
    }

    /**
     * Atomically renames an existing connected client.
     *
     * @return null if rename succeeds, or an error reason if invalid/duplicate
     */
    public String renameClient(ClientHandler handler, String oldUsername, String rawNewUsername) {
        String formatError = validateUsernameFormat(rawNewUsername);
        if (formatError != null) {
            return formatError;
        }
        String newUsername = rawNewUsername.trim();
        String oldKey = oldUsername.toLowerCase(Locale.ROOT);
        String newKey = newUsername.toLowerCase(Locale.ROOT);

        if (oldKey.equals(newKey)) {
            if (oldUsername.equals(newUsername)) {
                return "Your username is already '" + newUsername + "'.";
            }
            // Allow case-only updates (e.g., alice -> Alice)
            handler.setUsername(newUsername);
            broadcastSystemNotice(oldUsername + " is now known as " + newUsername + ".", null);
            printConsole("[Server] " + oldUsername + " changed username to " + newUsername + ".");
            return null;
        }

        ClientHandler existing = clients.putIfAbsent(newKey, handler);
        if (existing != null) {
            return "Username '" + newUsername + "' is already taken.";
        }

        handler.setUsername(newUsername);
        clients.remove(oldKey, handler);

        broadcastSystemNotice(oldUsername + " is now known as " + newUsername + ".", handler);
        handler.sendMessage("[Server] Your username has been changed to '" + newUsername + "'.");
        printConsole("[Server] " + oldUsername + " changed username to " + newUsername + ".");
        return null;
    }

    /**
     * Unregisters a client upon disconnection and notifies remaining clients.
     */
    public void removeClient(ClientHandler handler) {
        String username = handler.getUsername();
        if (username == null) {
            return;
        }
        boolean removed = clients.remove(username.toLowerCase(Locale.ROOT), handler);
        if (removed && !shuttingDown.get()) {
            printConsole("[Server] " + username + " disconnected (" + handler.getRemoteAddress() + ").");
            broadcastSystemNotice(username + " has left the chat.", null);
        }
    }

    /**
     * Formats a chat message with a padded [sender] label so messages align cleanly.
     */
    public static String formatChatMessage(String sender, String message) {
        return String.format("%-12s: %s", "[" + sender + "]", message);
    }

    /**
     * Erases the raw line just typed in an interactive terminal so the formatted
     * message replaces it cleanly without duplicate output.
     */
    private static void clearLastInputLine() {
        if (System.console() != null) {
            synchronized (System.out) {
                System.out.print("\033[1A\033[2K\r");
                System.out.flush();
            }
        }
    }

    /**
     * Broadcasts a chat message from a client to all other connected clients
     * and logs it to the server console.
     */
    public void broadcastClientMessage(String senderUsername, String message, ClientHandler senderHandler) {
        String formatted = formatChatMessage(senderUsername, message);
        printConsole(formatted);
        for (ClientHandler client : clients.values()) {
            if (client != senderHandler) {
                client.sendMessage(formatted);
            }
        }
    }

    /**
     * Broadcasts a message from the server operator to all connected clients.
     */
    public void broadcastFromServer(String message) {
        String formatted = formatChatMessage("Server", message);
        printConsole(formatted);
        if (clients.isEmpty()) {
            printConsole("[Info] Message not delivered to anyone (no clients connected).");
            return;
        }
        for (ClientHandler client : clients.values()) {
            client.sendMessage(formatted);
        }
    }

    /**
     * Sends a system notification to all clients except an optional excluded handler.
     */
    public void broadcastSystemNotice(String notice, ClientHandler exclude) {
        String formatted = "[Server] " + notice;
        for (ClientHandler client : clients.values()) {
            if (client != exclude) {
                client.sendMessage(formatted);
            }
        }
    }

    /**
     * Delivers a private message from a client or the server to a target client.
     */
    public void sendPrivateMessage(String senderName, ClientHandler senderHandler, String targetUsername, String message) {
        if (targetUsername == null || targetUsername.trim().isEmpty()) {
            sendBack(senderHandler, "[Error] Target username cannot be empty.");
            return;
        }
        if (message == null || message.trim().isEmpty()) {
            sendBack(senderHandler, "[Error] Private message cannot be empty.");
            return;
        }

        String normalizedTarget = targetUsername.trim().toLowerCase(Locale.ROOT);
        if (senderHandler != null && senderName.equalsIgnoreCase(targetUsername.trim())) {
            sendBack(senderHandler, "[Error] You cannot send a private message to yourself.");
            return;
        }

        ClientHandler targetHandler = clients.get(normalizedTarget);
        if (targetHandler == null) {
            sendBack(senderHandler, "[Error] User '" + targetUsername.trim() + "' is not online.");
            return;
        }

        targetHandler.sendMessage("[Private from " + senderName + "]: " + message);

        if (senderHandler != null) {
            senderHandler.sendMessage("[Private to " + targetHandler.getUsername() + "]: " + message);
            printConsole("[PM] " + senderName + " -> " + targetHandler.getUsername() + ": " + message);
        } else {
            printConsole("[PM] Server -> " + targetHandler.getUsername() + ": " + message);
        }
    }

    private void sendBack(ClientHandler handler, String message) {
        if (handler != null) {
            handler.sendMessage(message);
        } else {
            printConsole(message);
        }
    }

    public boolean isRunning() {
        return running;
    }

    public void printConsole(String message) {
        synchronized (System.out) {
            System.out.println(message);
        }
    }

    /**
     * Safely notifies all clients, closes sockets, and stops the server.
     */
    public void shutdown(boolean exitProcess) {
        if (!shuttingDown.compareAndSet(false, true)) {
            return;
        }
        running = false;
        printConsole("[Server] Shutting down...");

        for (ClientHandler client : clients.values()) {
            client.sendMessage("[Server] Server is shutting down. Goodbye!");
            client.closeConnection();
        }
        clients.clear();

        if (serverSocket != null && !serverSocket.isClosed()) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
                // Safe to ignore during shutdown
            }
        }

        printConsole("[Server] Shutdown complete.");
        if (exitProcess) {
            System.exit(0);
        }
    }

    private void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }
}
