import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Terminal-based TCP chat client.
 * Connects to a chat Server over TCP, registers a username, and spawns separate
 * threads for simultaneous sending and receiving of messages.
 */
public class Client {

    private static final String DEFAULT_HOST = "127.0.0.1";
    private static final int DEFAULT_PORT = 5000;
    private static final int CONNECT_TIMEOUT_MS = 5000;

    private final String host;
    private final int port;

    private Socket socket;
    private BufferedReader in;
    private PrintWriter out;
    private BufferedReader console;

    private volatile boolean running = true;
    private volatile boolean intentionalQuit = false;
    private volatile String username;

    public Client(String host, int port, BufferedReader console) {
        this.host = host;
        this.port = port;
        this.console = console;
    }

    public static void main(String[] args) {
        BufferedReader console = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));

        String host;
        int port;

        if (args.length >= 2) {
            host = args[0].trim();
            Integer parsedPort = parsePort(args[1].trim());
            if (!isValidHostInput(host)) {
                System.err.println("[Error] Invalid server IP/hostname: '" + args[0] + "'.");
                return;
            }
            if (parsedPort == null) {
                System.err.println("[Error] Invalid port number '" + args[1] + "'. Must be 1-65535.");
                return;
            }
            port = parsedPort;
        } else {
            host = promptHost(console);
            if (host == null) {
                return;
            }
            port = promptPort(console);
            if (port == -1) {
                return;
            }
        }

        Client client = new Client(host, port, console);
        client.start();
    }

    private static String promptHost(BufferedReader console) {
        while (true) {
            System.out.print("Enter server IP address (press Enter for default " + DEFAULT_HOST + "): ");
            System.out.flush();
            try {
                String line = console.readLine();
                if (line == null) {
                    return null;
                }
                String trimmed = line.trim();
                if (trimmed.isEmpty()) {
                    return DEFAULT_HOST;
                }
                if (!isValidHostInput(trimmed)) {
                    System.out.println("[Error] Invalid IP address or hostname. Spaces are not allowed.");
                    continue;
                }
                // Validate host resolution immediately so malformed IPs are caught early
                InetAddress.getByName(trimmed);
                return trimmed;
            } catch (UnknownHostException e) {
                System.out.println("[Error] Unknown or invalid IP/hostname: " + e.getMessage());
            } catch (IOException e) {
                System.out.println("[Error] Unable to read IP address: " + e.getMessage());
                return null;
            }
        }
    }

    private static int promptPort(BufferedReader console) {
        while (true) {
            System.out.print("Enter server port (press Enter for default " + DEFAULT_PORT + "): ");
            System.out.flush();
            try {
                String line = console.readLine();
                if (line == null) {
                    return -1;
                }
                String trimmed = line.trim();
                if (trimmed.isEmpty()) {
                    return DEFAULT_PORT;
                }
                Integer parsed = parsePort(trimmed);
                if (parsed != null) {
                    return parsed;
                }
                System.out.println("[Error] Invalid port number. Please enter a value between 1 and 65535.");
            } catch (IOException e) {
                System.out.println("[Error] Unable to read port: " + e.getMessage());
                return -1;
            }
        }
    }

    private static boolean isValidHostInput(String host) {
        return host != null && !host.isEmpty() && !host.contains(" ") && !host.contains("\t");
    }

    private static Integer parsePort(String text) {
        try {
            int port = Integer.parseInt(text);
            return (port >= 1 && port <= 65535) ? port : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Connects to the server, completes username registration, and starts
     * independent sender and receiver threads.
     */
    public void start() {
        try {
            InetAddress address = InetAddress.getByName(host);
            System.out.println("Connecting to " + host + ":" + port + "...");
            socket = new Socket();
            socket.connect(new InetSocketAddress(address, port), CONNECT_TIMEOUT_MS);

            in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            out = new PrintWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), true);

            if (!registerUsername()) {
                closeResources();
                return;
            }

            System.out.println("==============================================");
            System.out.println("  Connected as '" + username + "'");
            System.out.println("  Type a message to chat, or /help for commands.");
            System.out.println("==============================================");

            Thread receiverThread = new Thread(this::receiveMessages, "Client-Receiver-Thread");
            Thread senderThread = new Thread(this::sendMessages, "Client-Sender-Thread");
            senderThread.setDaemon(true);

            receiverThread.start();
            senderThread.start();

            receiverThread.join();
            running = false;
            closeResources();
        } catch (UnknownHostException e) {
            System.err.println("[Error] Invalid or unreachable host '" + host + "': " + e.getMessage());
        } catch (ConnectException e) {
            System.err.println("[Error] Connection refused at " + host + ":" + port + ". Is the server running?");
        } catch (SocketTimeoutException e) {
            System.err.println("[Error] Connection timed out. Server at " + host + ":" + port + " is unavailable.");
        } catch (IOException e) {
            System.err.println("[Error] Failed to connect to server: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            closeResources();
        }
    }

    /**
     * Handles interactive username registration with duplicate/validation checks.
     */
    private boolean registerUsername() throws IOException {
        String serverLine = in.readLine();
        if (serverLine == null) {
            System.out.println("[Error] Server closed the connection before registration.");
            return false;
        }
        if (!"PROMPT_USERNAME".equals(serverLine)) {
            System.out.println("[Error] Unexpected server handshake response: " + serverLine);
            return false;
        }

        while (true) {
            System.out.print("Enter your username: ");
            System.out.flush();
            String candidate = console.readLine();
            if (candidate == null) {
                intentionalQuit = true;
                return false;
            }
            String trimmed = candidate.trim();
            if (trimmed.isEmpty()) {
                System.out.println("[Error] Username cannot be empty.");
                continue;
            }
            if (trimmed.contains(" ") || trimmed.contains("\t")) {
                System.out.println("[Error] Username cannot contain spaces.");
                continue;
            }

            out.println(trimmed);
            String response = in.readLine();
            if (response == null) {
                System.out.println("[Error] Server disconnected during username registration.");
                return false;
            }
            if (response.startsWith("USERNAME_ACCEPTED ")) {
                this.username = response.substring("USERNAME_ACCEPTED ".length()).trim();
                return true;
            }
            if (response.startsWith("USERNAME_ERROR ")) {
                System.out.println("[Error] " + response.substring("USERNAME_ERROR ".length()));
            } else {
                System.out.println("[Server] " + response);
            }
        }
    }

    /**
     * Receiver thread: reads incoming lines from the server and prints them immediately.
     */
    private void receiveMessages() {
        try {
            String message;
            while (running && (message = in.readLine()) != null) {
                if (message.startsWith("[Server] Your username has been changed to '") && message.endsWith("'.")) {
                    String prefix = "[Server] Your username has been changed to '";
                    this.username = message.substring(prefix.length(), message.length() - 2);
                }
                synchronized (System.out) {
                    System.out.println(message);
                }
            }
            if (!intentionalQuit && running) {
                synchronized (System.out) {
                    System.out.println("[System] Disconnected: Server closed the connection.");
                }
            }
        } catch (IOException e) {
            if (!intentionalQuit && running) {
                synchronized (System.out) {
                    System.out.println("[System] Connection lost: " + e.getMessage());
                }
            }
        } finally {
            running = false;
        }
    }

    /**
     * Sender thread: reads user input from terminal and forwards valid messages/commands.
     */
    private void sendMessages() {
        try {
            while (running) {
                String input = console.readLine();
                if (input == null) {
                    // Terminal EOF (e.g., Ctrl+Z/Ctrl+D) triggers clean quit
                    if (running) {
                        intentionalQuit = true;
                        out.println("/quit");
                        running = false;
                    }
                    break;
                }
                if (!running) {
                    break;
                }

                String trimmed = input.trim();
                if (trimmed.isEmpty()) {
                    System.out.println("[Info] Empty messages cannot be sent.");
                    continue;
                }

                if (trimmed.startsWith("/")) {
                    handleOutgoingCommand(trimmed);
                } else {
                    clearLastInputLine();
                    synchronized (System.out) {
                        System.out.println(formatChatMessage(username, trimmed));
                    }
                    out.println(trimmed);
                }
            }
        } catch (IOException e) {
            if (running && !intentionalQuit) {
                System.err.println("[Error] Failed reading terminal input: " + e.getMessage());
            }
        } finally {
            closeResources();
        }
    }

    private void handleOutgoingCommand(String commandLine) {
        String[] parts = commandLine.split("\\s+", 3);
        String cmd = parts[0].toLowerCase(Locale.ROOT);

        switch (cmd) {
            case "/quit":
                intentionalQuit = true;
                out.println("/quit");
                running = false;
                closeResources();
                break;

            case "/help":
                printHelp();
                break;

            case "/name":
                if (parts.length != 2 || parts[1].trim().isEmpty()) {
                    System.out.println("[Usage] /name <new_username> (no spaces allowed)");
                } else {
                    out.println("/name " + parts[1].trim());
                }
                break;

            case "/msg":
                if (parts.length < 3 || parts[2].trim().isEmpty()) {
                    System.out.println("[Usage] /msg <username> <message>");
                } else {
                    out.println("/msg " + parts[1].trim() + " " + parts[2].trim());
                }
                break;

            default:
                System.out.println("[Error] Unknown command '" + parts[0] + "'. Type /help for available commands.");
                break;
        }
    }

    private void printHelp() {
        synchronized (System.out) {
            System.out.println("Available Client Commands:");
            System.out.println("  /help                  - Display available commands");
            System.out.println("  /name <username>       - Change your username");
            System.out.println("  /msg <user> <message>  - Send a private message");
            System.out.println("  /quit                  - Disconnect from the server");
        }
    }

    private static String formatChatMessage(String sender, String message) {
        return String.format("%-12s: %s", "[" + sender + "]", message);
    }

    private static void clearLastInputLine() {
        if (System.console() != null) {
            synchronized (System.out) {
                System.out.print("\033[1A\033[2K\r");
                System.out.flush();
            }
        }
    }

    private void closeResources() {
        try {
            if (socket != null && !socket.isClosed()) {
                socket.close();
            }
        } catch (IOException ignored) {
        }
    }
}
