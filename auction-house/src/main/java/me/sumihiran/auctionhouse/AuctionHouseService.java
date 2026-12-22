package me.sumihiran.auctionhouse;

import java.io.IOException;
import java.time.InstantSource;
import me.sumihiran.auctionhouse.http.HttpApi;
import me.sumihiran.auctionhouse.measure.Timings;

/**
 * The auction house as a service: decides commands that arrive over HTTP, and settles auctions
 * when their time comes.
 */
public final class AuctionHouseService implements AutoCloseable {

    private final AuctionHouse house;
    private final AuctionCloser closer;
    private final HttpApi api;

    /**
     * Create a new {@code AuctionHouseService} and start it.
     *
     * @param server the host name and gRPC port of the server that keeps the events
     * @param port the port for HTTP, or 0 for any free one
     * @param clock tells when an auction is over
     * @throws IOException if the port can't be opened
     */
    public AuctionHouseService(String server, int port, InstantSource clock) throws IOException {
        var timings = new Timings();
        house = new AuctionHouse(server, clock, timings::observe);
        closer = new AuctionCloser(house, clock);
        api = new HttpApi(house, timings, port);
    }

    /**
     * Return the port for HTTP.
     */
    public int port() {
        return api.port();
    }

    /**
     * Stop answering requests, then stop the application.
     */
    @Override
    public void close() {
        api.close();
        closer.close();
        house.close();
    }

    /**
     * Run the service until the process is told to stop.
     *
     * @param args the host name and gRPC port of the server that keeps the events, and the port
     * for HTTP (8080)
     * @throws IOException if the port can't be opened
     */
    public static void main(String[] args) throws IOException {
        if (args.length == 0 || args.length > 2) {
            System.err.println("usage: <host:port> [http port]");
            System.exit(2);
        }
        var service = new AuctionHouseService(
                args[0], args.length > 1 ? Integer.parseInt(args[1]) : 8080, InstantSource.system());
        Runtime.getRuntime().addShutdownHook(new Thread(service::close, "shutdown"));
        System.out.println("the auction house is open on port " + service.port());
    }
}
