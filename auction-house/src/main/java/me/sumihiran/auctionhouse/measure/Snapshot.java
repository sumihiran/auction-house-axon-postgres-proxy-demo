package me.sumihiran.auctionhouse.measure;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.DataFormatException;
import org.HdrHistogram.AbstractHistogram;
import org.HdrHistogram.Histogram;

/**
 * Copy of the {@link Timings} at one moment.
 */
public final class Snapshot {

    private final Map<String, Histogram> times;
    private final Map<String, Histogram> counts;

    private Snapshot(Map<String, Histogram> times, Map<String, Histogram> counts) {
        this.times = times;
        this.counts = counts;
    }

    static Snapshot of(
            Map<String, ? extends AbstractHistogram> times, Map<String, ? extends AbstractHistogram> counts) {
        return new Snapshot(copy(times), copy(counts));
    }

    private static Map<String, Histogram> copy(Map<String, ? extends AbstractHistogram> histograms) {
        var out = new TreeMap<String, Histogram>();
        histograms.forEach((name, histogram) -> {
            var copy = new Histogram(3);
            copy.add(histogram.copy());
            out.put(name, copy);
        });
        return out;
    }

    /**
     * Return what was kept after an earlier snapshot of the same timings.
     *
     * @param earlier the earlier snapshot
     * @return the difference, without the names that nothing was kept under in between
     */
    public Snapshot minus(Snapshot earlier) {
        return new Snapshot(minus(times, earlier.times), minus(counts, earlier.counts));
    }

    private static Map<String, Histogram> minus(Map<String, Histogram> later, Map<String, Histogram> earlier) {
        var out = copy(later);
        earlier.forEach((name, histogram) -> out.get(name).subtract(histogram));
        out.values().removeIf(histogram -> histogram.getTotalCount() == 0);
        return out;
    }

    /**
     * Return the times in milliseconds.
     *
     * @return a summary for each name, sorted by name
     */
    public Map<String, Summary> times() {
        return summaries(times, 1_000);
    }

    /**
     * Return the numbers that were counted.
     *
     * @return a summary for each name, sorted by name
     */
    public Map<String, Summary> counts() {
        return summaries(counts, 1);
    }

    private static Map<String, Summary> summaries(Map<String, Histogram> histograms, double unit) {
        var out = new TreeMap<String, Summary>();
        histograms.forEach((name, histogram) -> out.put(name, Summary.of(histogram, unit)));
        return out;
    }

    /**
     * Return this snapshot in a form that can be sent.
     */
    public Encoded encoded() {
        return new Encoded(encoded(times), encoded(counts));
    }

    private static Map<String, byte[]> encoded(Map<String, Histogram> histograms) {
        var out = new TreeMap<String, byte[]>();
        histograms.forEach((name, histogram) -> {
            var buffer = ByteBuffer.allocate(histogram.getNeededByteBufferCapacity());
            int length = histogram.encodeIntoCompressedByteBuffer(buffer);
            out.put(name, Arrays.copyOf(buffer.array(), length));
        });
        return out;
    }

    /**
     * A snapshot as it is sent, with every histogram in HdrHistogram's compressed format.
     *
     * @param times the times in microseconds, by name
     * @param counts the numbers that were counted, by name
     */
    public record Encoded(Map<String, byte[]> times, Map<String, byte[]> counts) {

        /**
         * Return the snapshot that was sent.
         *
         * @throws IllegalArgumentException if a histogram can't be read
         */
        public Snapshot decoded() {
            return new Snapshot(decoded(times), decoded(counts));
        }

        private static Map<String, Histogram> decoded(Map<String, byte[]> histograms) {
            var out = new TreeMap<String, Histogram>();
            histograms.forEach((name, bytes) -> {
                try {
                    out.put(name, Histogram.decodeFromCompressedByteBuffer(ByteBuffer.wrap(bytes), 0));
                } catch (DataFormatException e) {
                    throw new IllegalArgumentException("cannot read the histogram of " + name, e);
                }
            });
            return out;
        }
    }

    /**
     * Summary of the values kept under one name.
     *
     * @param count the number of values
     * @param mean the average value
     * @param p50 the median
     * @param p90 the 90th percentile
     * @param p99 the 99th percentile
     * @param p999 the 99.9th percentile
     * @param max the highest value
     */
    public record Summary(long count, double mean, double p50, double p90, double p99, double p999, double max) {

        private static Summary of(Histogram histogram, double unit) {
            return new Summary(histogram.getTotalCount(), histogram.getMean() / unit,
                    histogram.getValueAtPercentile(50) / unit, histogram.getValueAtPercentile(90) / unit,
                    histogram.getValueAtPercentile(99) / unit, histogram.getValueAtPercentile(99.9) / unit,
                    histogram.getMaxValue() / unit);
        }
    }
}
