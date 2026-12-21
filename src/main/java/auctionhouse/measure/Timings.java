package auctionhouse.measure;

import java.time.Duration;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import org.HdrHistogram.ConcurrentHistogram;
import org.HdrHistogram.Histogram;

/**
 * Times and counts by name, from {@link #start()} on. Before that, during the warm-up, nothing is
 * kept. Times are kept to the microsecond, in HdrHistogram's buckets of three significant digits.
 */
public final class Timings {

    private final Map<String, Histogram> times = new ConcurrentHashMap<>();
    private final Map<String, Histogram> counts = new ConcurrentHashMap<>();
    private volatile boolean recording;

    /** Forgets what was kept and keeps everything from now on. */
    public void start() {
        times.clear();
        counts.clear();
        recording = true;
    }

    /** Keeps nothing more. */
    public void stop() {
        recording = false;
    }

    /** Keeps a time under a name. */
    public void time(String name, long nanos) {
        if (recording) {
            times.computeIfAbsent(name, _ -> new ConcurrentHistogram(3)).recordValue(Math.max(0, nanos / 1_000));
        }
    }

    /** Keeps a number under a name, such as the events a read returned. */
    public void count(String name, long value) {
        if (recording) {
            counts.computeIfAbsent(name, _ -> new ConcurrentHistogram(3)).recordValue(Math.max(0, value));
        }
    }

    /**
     * The times kept so far, in milliseconds.
     *
     * @return a summary per name, sorted by name
     */
    public Map<String, Summary> times() {
        var out = new TreeMap<String, Summary>();
        times.forEach((name, histogram) -> out.put(name, Summary.of(histogram.copy(), 1_000.0)));
        return out;
    }

    /** The numbers kept so far. */
    public Map<String, Summary> counts() {
        var out = new TreeMap<String, Summary>();
        counts.forEach((name, histogram) -> out.put(name, Summary.of(histogram.copy(), 1.0)));
        return out;
    }

    /** The median of the times under a name, or zero if there are none. */
    public Duration median(String name) {
        var histogram = times.get(name);
        return histogram == null ? Duration.ZERO : Duration.ofNanos(histogram.getValueAtPercentile(50) * 1_000);
    }

    /**
     * What was kept under one name.
     *
     * @param count how many values
     */
    public record Summary(long count, double mean, double p50, double p90, double p99, double p999, double max) {

        static Summary of(Histogram histogram, double unit) {
            return new Summary(histogram.getTotalCount(), histogram.getMean() / unit,
                    histogram.getValueAtPercentile(50) / unit, histogram.getValueAtPercentile(90) / unit,
                    histogram.getValueAtPercentile(99) / unit, histogram.getValueAtPercentile(99.9) / unit,
                    histogram.getMaxValue() / unit);
        }
    }
}
