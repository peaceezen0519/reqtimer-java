package io.github.peaceezen0519.reqtimer;

import java.util.Arrays;
import java.util.List;
import java.util.function.ToLongFunction;

/**
 * How long each phase of a request took, in nanoseconds.
 *
 * @param dns finding the address of the host
 * @param connect opening the connection
 * @param tls agreeing on the encryption, or 0 without it
 * @param waiting from sending the request to the first byte of the response
 * @param transfer from the first to the last byte of the response
 */
record Timing(long dns, long connect, long tls, long waiting, long transfer) {
    long total() {
        return dns + connect + tls + waiting + transfer;
    }

    Timing plus(Timing other) {
        return new Timing(
                dns + other.dns,
                connect + other.connect,
                tls + other.tls,
                waiting + other.waiting,
                transfer + other.transfer);
    }

    /** The middle value of one phase, or the mean of the two in the middle. */
    static long median(List<Timing> timings, ToLongFunction<Timing> phase) {
        long[] sorted = timings.stream().mapToLong(phase).sorted().toArray();
        int middle = sorted.length / 2;
        return sorted.length % 2 == 1
                ? sorted[middle]
                : Arrays.stream(sorted, middle - 1, middle + 1).sum() / 2;
    }
}
