# Auction house

An event-sourced auction application for [Axon Postgres Proxy](https://github.com/sumihiran/axon-postgres-proxy),
built with Java 25 and Axon Framework 5. It will carry its own performance test.

Participants deposit money, put items up for auction, and bid on them. A bid is decided on its
auction and its bidder's money together, and is stored only if neither has changed in the meantime.
That takes one DCB query, with no locks and no sagas.

It is being built. The application works, and its performance test sends traffic and checks the
whole store afterwards: no money was spent twice, and no event was lost. Measuring response times
comes next.

## Build and test

You need Java 25 and Docker.

```bash
./mvnw test
```

The tests start the proxy's development server in a container. To run them against the proxy on
PostgreSQL:

```bash
docker compose up -d --wait
curl -X POST --retry 10 --retry-all-errors http://localhost:9024/v1/context/init
./mvnw test -Dauctionhouse.server=localhost:8124
```

The proxy's web UI at <http://localhost:9024> shows the stored events. `docker compose down --volumes`
removes everything.

## Run the performance test

With the proxy running on PostgreSQL and nothing stored yet:

```bash
./mvnw package -DskipTests
java -jar target/auction-house.jar localhost:8124 500 60 30 timings.json
```

This stores about a million events of earlier auctions, then sends 500 commands a second: 30
seconds of warm-up, then 60 measured. It prints how the commands ended and whether the store is
right. Every run needs an empty store, so begin again with `docker compose down --volumes`.

The measured part is timed in milliseconds, printed and written to `timings.json`:

| Name | From | To |
| --- | --- | --- |
| `read` | A command's read request | Its last event |
| `read, first event` | A command's read request | Its first event, or the empty answer |
| `append` | Commit | Confirmation |
| `append, conflict` | Commit | Refusal for a conflict |
| `delivery` | An event's creation in a command | Its arrival at a projection |
| `attempt <command>` | Dispatch of one attempt | Its result |
| `response <command>` | When it was due | Its outcome, retries included |

The time to the last event includes applying the events to the model while the rest arrive. Retries
after a conflict are attempts of their own. `events read` and `events appended` count the events
per read and per append.

The traffic is invented, and the same for every server. `Profile` holds the figures: 20,000
participants, of whom a tenth make half the bids, and 1,000 auctions open at any time.

## Layout

| Package | What it holds |
| --- | --- |
| `rules` | Commands, events, and the decisions, in plain Java except for the framework's annotations on commands and events |
| `commands` | Command handlers, the query behind each decision, and retries after a conflict |
| `projections` | Open auctions with their leading bids, and everyone's balance |
| `checker` | Check of the whole store and the projections against the rules and the commands sent |
| `server` | Connection to the proxy, and the raw event log |
| `traffic` | Earlier auctions, simulated bidders, and the performance test |

`AuctionHouse` puts them together, and `AuctionCloser` settles auctions when their time comes. Start
with `BiddingState`, which shows what a bid is decided on. `AuctionNightTest` runs everything at once.

## Axon libraries

Axon Framework stays at 5.0.5 and the Axon Server connector at 2026.1.0, the last versions that are
both under Apache 2.0 and able to reach the server. The build fails if a commercial AxonIQ library
gets in.

`ConflictAwareStorageEngine` corrects one thing in the framework: 5.0.5 reports every failed commit
as a conflict, a lost connection included.

## License

[Apache 2.0](LICENSE). [NOTICE](NOTICE) names the code adapted from Axon Framework.
