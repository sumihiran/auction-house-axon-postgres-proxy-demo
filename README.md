# Auction house

An event-sourced auction application for [Axon Postgres Proxy](https://github.com/sumihiran/axon-postgres-proxy),
built with Java 25 and Axon Framework 5. It will carry its own performance test.

Participants deposit money, put items up for auction, and bid on them. A bid is decided on its
auction and its bidder's money together, and is stored only if neither has changed in the meantime.
That takes one DCB query, with no locks and no sagas.

It is being built. All commands and projections work, and a checker reads the whole store after a run
to make sure that no money was spent twice and no event was lost. The traffic and the measurements
come next.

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

## Layout

| Package | What it holds |
| --- | --- |
| `rules` | Commands, events, and the decisions, in plain Java except for the framework's annotations on commands and events |
| `commands` | Command handlers, the query behind each decision, and retries after a conflict |
| `projections` | Open auctions with their leading bids, and everyone's balance |
| `checker` | Check of the whole store and the projections against the rules and the commands sent |
| `server` | Connection to the proxy |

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
