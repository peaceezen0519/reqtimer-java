package io.github.peaceezen0519.reqtimer;

import java.io.IOException;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.security.NoSuchAlgorithmException;
import java.security.Security;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import javax.net.ssl.SSLContext;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

/** The command line. */
@Command(
        name = "reqtimer",
        version = "reqtimer 0.1.0",
        mixinStandardHelpOptions = true,
        sortOptions = false,
        description = "Shows where the time goes in a web request.",
        exitCodeListHeading = "%nExit codes:%n",
        exitCodeList = {
            "0:there was a complete answer, whatever its status",
            "1:there was no complete answer",
            "2:wrong usage",
            "3:it took longer than --max-total"
        })
final class Reqtimer implements Callable<Integer> {
    private static final int OK = 0;
    private static final int FAILED = 1;
    private static final int TOO_SLOW = 3;
    private static final int MAX_REDIRECTS = 10;

    @Parameters(paramLabel = "URL", description = "address to request. https:// can be left out")
    private String url;

    @Option(
            names = {"-n", "--repeat"},
            paramLabel = "N",
            description =
                    "send the request 1 to 100 times, one after the other, and compare. More exact"
                            + " than a single request")
    private int repeat = 1;

    @Option(
            names = {"-L", "--follow"},
            description = "follow redirects")
    private boolean follow;

    @Option(
            names = "--timeout",
            paramLabel = "SECONDS",
            description = "how long a request may take (default: ${DEFAULT-VALUE})")
    private int timeout = 30;

    @Option(
            names = "--max-total",
            paramLabel = "MS",
            description =
                    "exit with code 3 if the total takes longer than this many milliseconds. With"
                            + " --repeat, the median counts")
    private Integer maxTotal;

    @Spec private CommandSpec spec;

    private final SSLContext tls;
    private final PrintStream out;
    private final PrintStream err;

    private Reqtimer(SSLContext tls, PrintStream out, PrintStream err) {
        this.tls = tls;
        this.out = out;
        this.err = err;
    }

    public static void main(String[] args) throws NoSuchAlgorithmException {
        // Otherwise only the first of several requests would look up the host
        Security.setProperty("networkaddress.cache.ttl", "0");
        System.exit(run(args, SSLContext.getDefault(), System.out, System.err));
    }

    static int run(String[] args, SSLContext tls, PrintStream out, PrintStream err) {
        return new CommandLine(new Reqtimer(tls, out, err))
                .setOut(new PrintWriter(out, true))
                .setErr(new PrintWriter(err, true))
                .execute(args);
    }

    @Override
    public Integer call() {
        if (repeat < 1 || repeat > 100) {
            throw wrongUsage("--repeat must be between 1 and 100");
        }
        if (timeout < 1) {
            throw wrongUsage("--timeout must be at least 1");
        }
        if (maxTotal != null && maxTotal < 1) {
            throw wrongUsage("--max-total must be at least 1");
        }
        URI start;
        try {
            start = check(new URI(url.contains("://") ? url : "https://" + url));
        } catch (URISyntaxException e) {
            // Without the address itself, as there could be a password in it
            throw wrongUsage("URL is not a web address: " + e.getReason());
        }

        HttpTimer timer = new HttpTimer(tls, Duration.ofSeconds(timeout));
        List<Timing> runs = new ArrayList<>();
        URI current = start;
        try {
            for (int i = 0; i < repeat; i++) {
                Timing sum = new Timing(0, 0, 0, 0, 0);
                current = start;
                for (int redirects = 0; current != null; redirects++) {
                    if (redirects > MAX_REDIRECTS) {
                        throw new IOException("more than " + MAX_REDIRECTS + " redirects");
                    }
                    Response response = timer.get(current);
                    sum = sum.plus(response.timing());
                    if (i == 0) {
                        out.println(Report.of(response));
                    }
                    current =
                            follow && response.isRedirect()
                                    ? next(current, response.location())
                                    : null;
                }
                runs.add(sum);
            }
        } catch (IOException e) {
            err.println("reqtimer: " + (current == null ? start : current) + ": " + explain(e));
            return FAILED;
        }

        if (repeat > 1) {
            out.println("All " + repeat + " runs");
            out.println();
            out.print(Report.of(runs));
        }
        long total = Timing.median(runs, Timing::total);
        if (maxTotal != null && total > maxTotal * 1_000_000L) {
            err.println("reqtimer: took longer than " + maxTotal + " ms");
            return TOO_SLOW;
        }
        return OK;
    }

    private static URI next(URI from, String location) throws IOException {
        try {
            return check(from.resolve(new URI(location)));
        } catch (URISyntaxException e) {
            throw new IOException("redirects to something that is not a web address", e);
        }
    }

    /** Makes sure that the address can be requested, and encodes characters outside ASCII. */
    private static URI check(URI uri) throws URISyntaxException {
        String scheme = uri.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
            throw new URISyntaxException(uri.toString(), "expected http or https");
        }
        if (uri.getHost() == null || uri.getPort() > 65_535) {
            throw new URISyntaxException(uri.toString(), "expected a host");
        }
        if (uri.getRawUserInfo() != null) {
            throw new URISyntaxException(uri.getHost(), "user names are not supported");
        }
        return new URI(uri.toASCIIString());
    }

    private String explain(IOException e) {
        if (e instanceof SocketTimeoutException) {
            return "no complete answer within " + timeout + " s";
        }
        if (e instanceof UnknownHostException) {
            return "cannot find this host";
        }
        return e.getMessage();
    }

    private ParameterException wrongUsage(String message) {
        return new ParameterException(spec.commandLine(), message);
    }
}
