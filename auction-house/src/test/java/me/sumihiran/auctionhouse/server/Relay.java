package me.sumihiran.auctionhouse.server;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Relay that passes connections on to a server until they are cut, so that a test can lose its
 * connection.
 */
public final class Relay implements AutoCloseable {

    private final ServerSocket listener;
    private final List<Socket> sockets = new CopyOnWriteArrayList<>();

    /**
     * Create a new {@code Relay} on a free local port, and start to accept connections.
     *
     * @param target the host name and port of the server
     * @throws IOException if no port can be opened
     */
    public Relay(String target) throws IOException {
        listener = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        int colon = target.lastIndexOf(':');
        String host = target.substring(0, colon);
        int port = Integer.parseInt(target.substring(colon + 1));
        Thread.ofVirtual().start(() -> {
            while (!listener.isClosed()) {
                try {
                    Socket client = listener.accept();
                    Socket server = new Socket(host, port);
                    sockets.addAll(List.of(client, server));
                    Thread.ofVirtual().start(() -> copy(client, server));
                    Thread.ofVirtual().start(() -> copy(server, client));
                } catch (IOException closed) {
                    return;
                }
            }
        });
    }

    /**
     * Return the host name and port to connect to instead of the server's own.
     */
    public String address() {
        return "localhost:" + listener.getLocalPort();
    }

    private static void copy(Socket from, Socket to) {
        try (from; to) {
            from.getInputStream().transferTo(to.getOutputStream());
        } catch (IOException closed) {
            // Either side may go first.
        }
    }

    @Override
    public void close() {
        cut();
    }

    /**
     * End every connection, and accept no more.
     */
    public void cut() {
        try {
            listener.close();
            for (Socket socket : sockets) {
                socket.close();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
