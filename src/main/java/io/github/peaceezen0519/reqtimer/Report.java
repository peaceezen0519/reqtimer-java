package io.github.peaceezen0519.reqtimer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.ToLongFunction;

/** Writes timings as text. */
final class Report {
    private static final int WIDTH = 40;

    private record Phase(String name, ToLongFunction<Timing> time) {}

    private static final Phase TLS = new Phase("TLS", Timing::tls);
    private static final List<Phase> PHASES =
            List.of(
                    new Phase("DNS lookup", Timing::dns),
                    new Phase("Connect", Timing::connect),
                    TLS,
                    new Phase("Wait", Timing::waiting),
                    new Phase("Transfer", Timing::transfer));

    private Report() {}

    /** One request, with a bar for each phase that shows when it began and ended. */
    static String of(Response response) {
        Timing timing = response.timing();
        StringBuilder text = new StringBuilder();
        text.append(
                String.format(
                        Locale.ROOT,
                        "%s%n  %d, %,d %s from %s%s%n%n",
                        response.uri(),
                        response.status(),
                        response.bytes(),
                        response.bytes() == 1 ? "byte" : "bytes",
                        response.address(),
                        response.tls().isEmpty() ? "" : " with " + response.tls()));
        long offset = 0;
        for (Phase phase : PHASES) {
            if (phase == TLS && response.tls().isEmpty()) {
                continue;
            }
            long time = phase.time().applyAsLong(timing);
            text.append(
                    String.format(
                            Locale.ROOT,
                            "  %-10s %9.1f ms  |%s|%n",
                            phase.name(),
                            millis(time),
                            bar(offset, time, timing.total())));
            offset += time;
        }
        text.append(
                String.format(Locale.ROOT, "  %-10s %9.1f ms%n", "Total", millis(timing.total())));
        return text.toString();
    }

    private static String bar(long offset, long time, long total) {
        double scale = total == 0 ? 0 : (double) WIDTH / total;
        // At least one mark, so that even the shortest phase can be seen
        int start = Math.min((int) Math.round(offset * scale), WIDTH - 1);
        int end = Math.clamp(Math.round((offset + time) * scale), start + 1, WIDTH);
        return " ".repeat(start) + "#".repeat(end - start) + " ".repeat(WIDTH - end);
    }

    /** Several runs of the same request. */
    static String of(List<Timing> runs) {
        List<Phase> rows = new ArrayList<>(PHASES);
        if (runs.stream().allMatch(run -> run.tls() == 0)) {
            rows.remove(TLS);
        }
        rows.add(new Phase("Total", Timing::total));
        StringBuilder text = new StringBuilder();
        text.append(
                String.format(
                        Locale.ROOT, "  %-10s %12s %12s %12s%n", "", "Fastest", "Median", "Slowest"));
        for (Phase row : rows) {
            var times = runs.stream().mapToLong(row.time()).summaryStatistics();
            text.append(
                    String.format(
                            Locale.ROOT,
                            "  %-10s %9.1f ms %9.1f ms %9.1f ms%n",
                            row.name(),
                            millis(times.getMin()),
                            millis(Timing.median(runs, row.time())),
                            millis(times.getMax())));
        }
        return text.toString();
    }

    private static double millis(long nanos) {
        return nanos / 1e6;
    }
}
