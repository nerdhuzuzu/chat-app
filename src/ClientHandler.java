import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Handles communication with a single connected client on its own thread.
 * Manages username registration, incoming messages, private messages,
 * username changes, and clean disconnection.
 */
public class ClientHandler implements Runnable {

    private final Socket socket;
    private final Server server;
    private final Object sendLock = new Object();

    private BufferedReader in;
    private PrintWriter out;
    private volatile String username;
    private volatile boolean connected = true;

    public ClientHandler(Socket socket, Server server) {
        this.socket = socket;
        this.server = server;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getRemoteAddress() {
        return socket.getInetAddress().getHostAddress() + ":" + socket.getPort();
    }

    @Override
    public void run() {
        try {
            in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            out = new PrintWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), true);

            if (!performUsernameHandshake()) {
                return;
            }

            sendMessage("[Server] Welcome to the chat, " + username + "! Type /help for available commands.");
            server.printConsole("[Server] " + username + " connected from " + getRemoteAddress() + ".");
            server.broadcastSystemNotice(username + " has joined the chat.", this);

            listenForMessages();
        } catch (SocketException e) {
            if (connected && server.isRunning()) {
                server.printConsole("[Info] Connection reset for " + displayIdentity() + ": " + e.getMessage());
            }
        } catch (IOException e) {
            if (connected && server.isRunning()) {
                server.printConsole("[Error] I/O error for " + displayIdentity() + ": " + e.getMessage());
            }
        } finally {
            connected = false;
            server.removeClient(this);
            closeConnection();
        }
    }

    /**
     * Prompts the client for a unique, valid username before allowing chat access.
     *
     * @return true if registration succeeded, false if the client disconnected early
     */
    private boolean performUsernameHandshake() throws IOException {
        sendMessage("PROMPT_USERNAME");
        while (connected && server.isRunning()) {
            String candidate = in.readLine();
            if (candidate == null) {
                return false;
            }

            String error = server.registerClient(candidate, this);
            if (error == null) {
                this.username = candidate.trim();
                sendMessage("USERNAME_ACCEPTED " + this.username);
                return true;
            }
            sendMessage("USERNAME_ERROR " + error);
        }
        return false;
    }

    /**
     * Continuously reads lines from the client socket until /quit or disconnect.
     */
    private void listenForMessages() throws IOException {
        String line;
        while (connected && server.isRunning() && (line = in.readLine()) != null) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }

            if (trimmed.startsWith("/")) {
                if (!handleClientCommand(trimmed)) {
                    break;
                }
            } else {
                server.broadcastClientMessage(username, trimmed, this);
            }
        }
    }

    /**
     * Processes slash commands sent by this client.
     *
     * @return false if the client requested to quit, true to continue listening
     */
    private boolean handleClientCommand(String commandLine) {
        String[] parts = commandLine.split("\\s+", 3);
        String cmd = parts[0].toLowerCase(Locale.ROOT);

        switch (cmd) {
            case "/quit":
                sendMessage("[Server] Disconnecting. Goodbye, " + username + "!");
                connected = false;
                return false;

            case "/help":
                sendClientHelp();
                return true;

            case "/name":
                if (parts.length < 2 || parts[1].trim().isEmpty() || parts.length > 2) {
                    sendMessage("[Usage] /name <new_username> (no spaces allowed)");
                } else {
                    String error = server.renameClient(this, username, parts[1].trim());
                    if (error != null) {
                        sendMessage("[Error] " + error);
                    }
                }
                return true;

            case "/msg":
                if (parts.length < 3 || parts[2].trim().isEmpty()) {
                    sendMessage("[Usage] /msg <username> <message>");
                } else {
                    server.sendPrivateMessage(username, this, parts[1].trim(), parts[2].trim());
                }
                return true;

            default:
                sendMessage("[Error] Unknown command '" + parts[0] + "'. Type /help for available commands.");
                return true;
        }
    }

    private void sendClientHelp() {
        sendMessage("Available Client Commands:");
        sendMessage("  /help                  - Display available commands");
        sendMessage("  /name <username>       - Change your username");
        sendMessage("  /msg <user> <message>  - Send a private message");
        sendMessage("  /quit                  - Disconnect from the server");
    }

    /**
     * Sends a single line to the client in a thread-safe manner.
     */
    public void sendMessage(String message) {
        synchronized (sendLock) {
            if (out != null && !socket.isClosed()) {
                out.println(message);
            }
        }
    }

    /**
     * Closes the underlying socket cleanly so any blocked reader unblocks immediately.
     */
    public void closeConnection() {
        connected = false;
        try {
            if (socket != null && !socket.isClosed()) {
                socket.close();
            }
        } catch (IOException ignored) {
        }
    }

    private String displayIdentity() {
        return username != null ? username : getRemoteAddress();
    }
}
