package me.sumihiran.auctionhouse.http;

import me.sumihiran.auctionhouse.measure.Snapshot;

/**
 * What the auction house has timed and counted since its start.
 *
 * @param conflicts the attempts at commands that failed because of a conflict
 * @param timings reads, appends, deliveries, attempts at commands, and the handling of commands
 */
public record ServerTimings(long conflicts, Snapshot.Encoded timings) {}
