package io.github.amandev101.httpserver;

import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.atomic.LongAdder;

/** Thread-safe counters plus latency percentiles over the most recent requests. */
final class Metrics {

    private static final int WINDOW = 10_000;

    private final LongAdder requests = new LongAdder();
    private final LongAdder rejected = new LongAdder();
    private final AtomicLongArray latencies = new AtomicLongArray(WINDOW); // ring buffer, nanos
    private final AtomicLong next = new AtomicLong();

    void recordRequest(long nanos) {
        requests.increment();
        latencies.set((int) (next.getAndIncrement() % WINDOW), nanos);
    }

    void recordRejected() {
        rejected.increment();
    }

    String toJson(int activeConnections, int queueDepth) {
        int size = (int) Math.min(next.get(), WINDOW);
        long[] sorted = new long[size];
        for (int i = 0; i < size; i++) {
            sorted[i] = latencies.get(i);
        }
        Arrays.sort(sorted);
        return String.format(Locale.ROOT,
                "{\"activeConnections\":%d,\"queueDepth\":%d,\"requestsTotal\":%d,"
                        + "\"rejected503\":%d,\"latencyMsP50\":%.3f,\"latencyMsP99\":%.3f}",
                activeConnections, queueDepth, requests.sum(), rejected.sum(),
                percentile(sorted, 50) / 1e6, percentile(sorted, 99) / 1e6);
    }

    /** Nearest-rank percentile of a sorted array; 0 when there are no samples. */
    static long percentile(long[] sorted, int p) {
        if (sorted.length == 0) {
            return 0;
        }
        int rank = (int) Math.ceil(p / 100.0 * sorted.length);
        return sorted[Math.max(0, rank - 1)];
    }
}