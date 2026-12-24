package io.github.peaceezen0519.reqtimer;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.Test;

class ReportTest {
    private static final long MS = 1_000_000;

    private static void assertReport(String expected, String actual) {
        assertEquals(expected, actual.replace(System.lineSeparator(), "\n"));
    }

    @Test
    void oneRequest() {
        Timing timing = new Timing(10 * MS, 20 * MS, 30 * MS, 39 * MS, MS);
        assertReport(
                """
                https://example.com/
                  200, 1,256 bytes from 192.0.2.1 with TLSv1.3

                  DNS lookup      10.0 ms  |####                                    |
                  Connect         20.0 ms  |    ########                            |
                  TLS             30.0 ms  |            ############                |
                  Wait            39.0 ms  |                        ################|
                  Transfer         1.0 ms  |                                       #|
                  Total          100.0 ms
                """,
                Report.of(
                        new Response(
                                URI.create("https://example.com/"),
                                "192.0.2.1",
                                "TLSv1.3",
                                200,
                                null,
                                1256,
                                timing)));
    }

    @Test
    void leavesOutTlsIfThereIsNone() {
        assertReport(
                """
                http://example.com/
                  204, 0 bytes from 192.0.2.1

                  DNS lookup       0.0 ms  |#                                       |
                  Connect          0.0 ms  |#                                       |
                  Wait             0.0 ms  |#                                       |
                  Transfer         0.0 ms  |#                                       |
                  Total            0.0 ms
                """,
                Report.of(
                        new Response(
                                URI.create("http://example.com/"),
                                "192.0.2.1",
                                "",
                                204,
                                null,
                                0,
                                new Timing(0, 0, 0, 0, 0))));
    }

    @Test
    void severalRuns() {
        assertReport(
                """
                                  Fastest       Median      Slowest
                  DNS lookup       1.0 ms       2.0 ms       9.0 ms
                  Connect          1.0 ms       1.0 ms       1.0 ms
                  Wait             0.5 ms       2.0 ms       5.0 ms
                  Transfer         0.0 ms       0.0 ms       0.0 ms
                  Total            4.0 ms       8.0 ms      10.5 ms
                """,
                Report.of(
                        List.of(
                                new Timing(9 * MS, MS, 0, MS / 2, 0),
                                new Timing(MS, MS, 0, 2 * MS, 0),
                                new Timing(2 * MS, MS, 0, 5 * MS, 0))));
    }

    @Test
    void medianOfAnEvenNumberIsTheMeanOfTheMiddle() {
        List<Timing> runs =
                List.of(
                        new Timing(1, 0, 0, 0, 0),
                        new Timing(100, 0, 0, 0, 0),
                        new Timing(4, 0, 0, 0, 0),
                        new Timing(2, 0, 0, 0, 0));
        assertEquals(3, Timing.median(runs, Timing::dns));
    }
}
