# Auction House Axon Postgres Proxy Demo

A realistic workload for [Axon Postgres Proxy](https://github.com/sumihiran/axon-postgres-proxy):
an event-sourced auction application.

Participants deposit money, put items up for auction, and bid on them. A bid is decided on its
auction and its bidder's money together, and is stored only if neither has changed in the meantime.

Two services make it up:

| Service | What it does |
| --- | --- |
| `auction-house` | Decides commands, keeps the projections, and settles auctions, on Axon Framework |
| `load-generator` | Fills the store, sends commands over HTTP, and checks the whole store afterwards |

## Run it

You need Java 25 and Docker with Compose 5.3 or later, and about 12 GB of memory for the containers.

```bash
./mvnw package -DskipTests
docker compose up -d --wait grafana
docker compose up --build load-generator
```

The second command starts the proxy with monitoring, and can be left out. The third stores about a
million events of earlier auctions, starts the auction house, and sends it 500 commands a second: 30
seconds of warm-up, then 60 measured. It prints how the commands ended and whether the store is
right, and writes the results to `results/results.json`.

| Address | What it shows |
| --- | --- |
| <http://localhost:8080/auctions> | Auction house: open auctions with their leading bids |
| <http://localhost:3000> | Grafana dashboard: the proxy's calls, reads and appends, CPU and memory of every container, and PostgreSQL |
| <http://localhost:9024> | Proxy's web UI: stored events |
| <http://localhost:9090> | Prometheus |

Every run needs an empty store, and an auction house that isn't running yet.
`docker compose --profile '*' down --volumes` removes everything.

### Change the load

`STAGES` holds the commands a second and the seconds of each stage. This one is a burst:

```bash
STAGES=100:60,1000:30,100:60 docker compose up load-generator
```

| Variable | Default | What it sets |
| --- | --- | --- |
| `STAGES` | `500:60` | Commands a second, and seconds, of each stage |
| `WARM_UP_SECONDS` | `30` | Length of the warm-up, at the rate of the first stage |
| `APPEND_DURABILITY` | `flushed` | Confirmation of an append: `flushed` after its commit is on disk, `deferred` before |
| `PROXY_IMAGE` | `ghcr.io/sumihiran/axon-postgres-proxy:0.1.0-alpha.2` | Proxy under test |
| `AUCTION_HOUSE_JAVA` | `-Xms3g -Xmx3g -XX:+UseZGC` | Java options of the auction house |
| `LOAD_GENERATOR_JAVA` | `-Xms2g -Xmx2g -XX:+UseZGC` | Java options of the load generator |

A rate has to be at least 60. Everything but the bids goes on at the same pace whatever the rate, and
takes 59 commands a second. A command makes two requests to the proxy: a read and an append.

With monitoring on, `monitoring/export.sh` saves the requests, CPU and memory of the last run, second
by second, to `results/series.json`.

The containers share the machine's CPUs, so a run on a laptop shows that the workload works, and
roughly how it behaves. For figures to compare, give the proxy, PostgreSQL and both services cores
of their own, and leave monitoring off.

## Use the auction house

Without a load, the auction house starts on an empty store:

```bash
docker compose up --build -d --wait
curl http://localhost:8080/commands/RegisterParticipant \
  --data '{"participant": "7d3f1c9e-0f57-4a0b-9a53-0c1f6a3f1b11", "email": "ada@example.com", "openingDeposit": 500}'
```

| Request | Answer |
| --- | --- |
| `POST /commands/{name}` | Events the command stored, or the reason for its refusal |
| `GET /auctions`, `GET /auctions/{id}` | Open auctions with their leading bids |
| `GET /balances` | Everyone's balance |
| `GET /timings` | What the auction house has timed, as HdrHistograms |
| `GET /health` | 200 while it runs |

`Command` lists the commands and their fields.

## What is timed

In milliseconds, for each stage:

| Name | From | To |
| --- | --- | --- |
| `read` | A command's read request | Its last event |
| `read, first event` | A command's read request | Its first event, or the empty answer |
| `append` | Commit | Confirmation |
| `append, conflict` | Commit | Refusal for a conflict |
| `delivery` | An event's creation in a command | Its arrival at a projection |
| `attempt <command>` | Dispatch of one attempt | Its result |
| `handling <command>` | Arrival of its request | Its decision, retries included |
| `response <command>` | When it was due | Its outcome, HTTP and retries included |

The auction house times all but the last, which is the load generator's. The time to the last event
includes applying the events to the model while the rest arrive. Retries after a conflict are
attempts of their own. `handling` leaves HTTP out, so `response` minus `handling` is about what HTTP
adds. For a bid, that is two requests: it looks up the leading bid first. `events read` and
`events appended` count the events per read and per append.

Commands go out when they are due, however long the ones before them take. Once 2,000 are on their
way, further ones are not sent, and are counted as `not sent`.

The traffic is invented, and a fixed seed makes every run follow the same plan. `Profile` holds the
figures: 20,000 participants, of whom a tenth make half the bids, and 1,000 auctions open at any
time.

## Performance

Axon Postgres Proxy `0.1.0-alpha.2` at 300 commands a second, with 4 vCPUs and 4 GB shared by the
proxy and PostgreSQL. The store starts with 1,080,000 events, and a read returns 82 at the median.
Deferred confirms an append before its commit is on disk; flushed, the default, after.

| | Deferred, median | p99 | Flushed, median | p99 |
| --- | ---: | ---: | ---: | ---: |
| Append | 0.64 ms | 2.06 ms | 0.82 ms | 2.73 ms |
| Read, first event | 1.63 ms | 4.10 ms | 1.59 ms | 3.99 ms |
| Read, last event | 2.96 ms | 13.92 ms | 2.94 ms | 13.82 ms |
| Delivery to a projection | 1.37 ms | 2.87 ms | 1.55 ms | 3.50 ms |
| Bid, without HTTP | 8.55 ms | 15.68 ms | 8.81 ms | 15.98 ms |

Median of 3 runs of 10 minutes each, at commit `e586e7e`, when the load generator was still part of
the auction house.

## Test

```bash
./mvnw test
```

The tests start the proxy's development server in a container. To run them against the proxy on
PostgreSQL:

```bash
docker compose up -d --wait proxy
curl -X POST --retry 10 --retry-all-errors http://localhost:9024/v1/context/init
./mvnw test -Dauctionhouse.server=localhost:8124
```

## Code

`auction-house`:

| Package | What it holds |
| --- | --- |
| `rules` | Commands, events, and the decisions, in plain Java except for the framework's annotations on commands and events |
| `commands` | Command handlers, the query behind each decision, and retries after a conflict |
| `projections` | Open auctions with their leading bids, and everyone's balance |
| `server` | Connection to the proxy |
| `http` | HTTP interface |
| `measure` | Timings of reads, appends, deliveries and command attempts |

`load-generator`, which uses the commands and events of `auction-house`:

| Package | What it holds |
| --- | --- |
| `traffic` | Earlier auctions, simulated bidders, and the stages of a run |
| `client` | Client of the auction house |
| `checker` | Check of the whole store and the projections against the rules and the commands sent |
| `store` | Raw event log |

Start with `BiddingState`, which shows what a bid is decided on. `AuctionNightTest` runs both
services at once.

## Acknowledgements

The idea of a self-driving auction house comes from AxonIQ's
[Auction House Axon Observability Demo](https://github.com/AxonIQ/auction-house-axon-observability-demo).

## License

[Apache 2.0](LICENSE). [NOTICE](NOTICE) names the code adapted from Axon Framework. This is an
independent project, not affiliated with, sponsored by, or endorsed by AxonIQ B.V.
