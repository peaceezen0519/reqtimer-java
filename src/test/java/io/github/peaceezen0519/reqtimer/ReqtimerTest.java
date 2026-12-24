package io.github.peaceezen0519.reqtimer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Requests go to a small server in the test, which sends exactly the bytes it is told to. */
class ReqtimerTest {
    private record Result(int exitCode, String out, String err) {}

    private static Result run(SSLContext tls, String... args) {
        var out = new ByteArrayOutputStream();
        var err = new ByteArrayOutputStream();
        int exitCode =
                Reqtimer.run(
                        args,
                        tls,
                        new PrintStream(out, true, StandardCharsets.UTF_8),
                        new PrintStream(err, true, StandardCharsets.UTF_8));
        return new Result(
                exitCode,
                out.toString(StandardCharsets.UTF_8),
                err.toString(StandardCharsets.UTF_8).replace(System.lineSeparator(), "\n"));
    }

    private static Result run(String... args) throws Exception {
        return run(SSLContext.getDefault(), args);
    }

    /** Answers every request with the text, after a pause, and then closes the connection. */
    private static final class Server implements AutoCloseable {
        private final ServerSocket socket;
        private final AtomicReference<String> lastRequest = new AtomicReference<>();

        Server(ServerSocket socket, long pauseMillis, String... answers) throws IOException {
            this.socket = socket;
            socket.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
            Thread.ofVirtual()
                    .start(
                            () -> {
                                for (int i = 0; !socket.isClosed(); i++) {
                                    try (Socket client = socket.accept()) {
                                        lastRequest.set(readRequest(client.getInputStream()));
                                        Thread.sleep(pauseMillis);
                                        String answer = answers[Math.min(i, answers.length - 1)];
                                        client.getOutputStream()
                                                .write(
                                                        answer.replace("\n", "\r\n")
                                                                .getBytes(StandardCharsets.UTF_8));
                                    } catch (IOException | InterruptedException e) {
                                        // The test is over, or the client gave up
                                    }
                                }
                            });
        }

        Server(String... answers) throws IOException {
            this(new ServerSocket(), 0, answers);
        }

        private static String readRequest(InputStream in) throws IOException {
            StringBuilder request = new StringBuilder();
            while (request.indexOf("\r\n\r\n") < 0) {
                int b = in.read();
                if (b < 0) {
                    break;
                }
                request.append((char) b);
            }
            return request.toString();
        }

        String url(String path) {
            return "http://127.0.0.1:" + socket.getLocalPort() + path;
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            textBlock =
                    """
                    Content-Length: 5$$hello                                       | 200, 5 bytes
                    Content-Length: 0$$                                            | 200, 0 bytes
                    content-length:1$$x and more                                   | 200, 1 byte from
                    X: y$$until the end                                            | 200, 13 bytes
                    Transfer-Encoding: chunked$$5$hello$A;x=y$0123456789$0$T: x$$  | 200, 15 bytes
                    """)
    void readsTheWholeBody(String answer, String expected) throws Exception {
        try (Server server = new Server("HTTP/1.1 200 OK\n" + answer.replace("$", "\n"))) {
            Result result = run(server.url("/"));
            assertEquals("", result.err());
            assertEquals(0, result.exitCode());
            assertTrue(result.out().contains(expected), result.out());
            assertFalse(result.out().contains("TLS"));
        }
    }

    @Test
    void sendsTheRightRequest() throws Exception {
        try (Server server = new Server("HTTP/1.1 204\n\n")) {
            assertEquals(0, run(server.url("/caf\u00e9/a%20b?q=1&r=%2F#part")).exitCode());
            String host = "127.0.0.1:" + server.socket.getLocalPort();
            assertTrue(
                    server.lastRequest
                            .get()
                            .startsWith(
                                    "GET /caf%C3%A9/a%20b?q=1&r=%2F HTTP/1.1\r\nHost: " + host + "\r\n"),
                    server.lastRequest.get());
            run(server.url("?q"));
            assertTrue(server.lastRequest.get().startsWith("GET /?q HTTP/1.1\r\n"));
        }
    }

    @Test
    void skipsEarlyHints() throws Exception {
        String answer = "HTTP/1.1 103 Early Hints\nLink: x\n\nHTTP/1.1 404 Not Found\nContent-Length: 1\n\nx";
        try (Server server = new Server(answer)) {
            Result result = run(server.url("/"));
            assertEquals(0, result.exitCode());
            assertTrue(result.out().contains("404, 1 byte from 127.0.0.1"), result.out());
        }
    }

    @Test
    void measuresTheWait() throws Exception {
        try (Server server = new Server(new ServerSocket(), 300, "HTTP/1.1 204\n\n")) {
            Timing timing =
                    new HttpTimer(SSLContext.getDefault(), Duration.ofSeconds(10))
                            .get(WebAddress.parse(server.url("/")))
                            .timing();
            assertTrue(timing.waiting() >= 299_000_000, timing::toString);
            assertTrue(timing.transfer() < 299_000_000, timing::toString);
            assertEquals(0, timing.tls());
        }
    }

    @Test
    void followsRedirectsOnlyIfAsked() throws Exception {
        try (Server server =
                new Server(
                        "HTTP/1.1 302 Found\nLocation: /next?x\nContent-Length: 0\n\n",
                        "HTTP/1.1 200 OK\nContent-Length: 2\n\nok")) {
            Result result = run("--follow", server.url("/a/b"));
            assertEquals(0, result.exitCode());
            assertTrue(result.out().contains("302, 0 bytes"), result.out());
            assertTrue(result.out().contains(server.url("/next?x")), result.out());
            assertTrue(result.out().contains("200, 2 bytes"), result.out());
        }
        try (Server server =
                new Server("HTTP/1.1 302 Found\nLocation: /next\nContent-Length: 0\n\n")) {
            assertFalse(run(server.url("/")).out().contains("/next"));
            Result loop = run("-L", server.url("/"));
            assertEquals(1, loop.exitCode());
            assertTrue(loop.err().endsWith("/next: more than 10 redirects\n"), loop.err());
        }
        try (Server server =
                new Server("HTTP/1.1 302 Found\nLocation: file:///etc/passwd\nContent-Length: 0\n\n")) {
            Result result = run("-L", server.url("/"));
            assertEquals(1, result.exitCode());
            assertTrue(result.err().contains("not a web address"), result.err());
        }
    }

    @Test
    void followsRedirectsWithCharactersThatShouldBeEncoded() throws Exception {
        try (Server server =
                new Server(
                        "HTTP/1.1 302 Found\nLocation: /my caf\u00e9\nContent-Length: 0\n\n",
                        "HTTP/1.1 204\n\n")) {
            assertEquals(0, run("-L", server.url("/")).exitCode());
            String request = server.lastRequest.get();
            assertTrue(request.startsWith("GET /my%20caf%C3%A9 HTTP/1.1\r\n"), request);
        }
    }

    @Test
    void repeats() throws Exception {
        try (Server server = new Server("HTTP/1.1 204\n\n")) {
            Result result = run("-n", "5", server.url("/"));
            assertEquals(0, result.exitCode());
            assertTrue(result.out().contains("All 5 runs"), result.out());
            assertTrue(result.out().contains("Median"), result.out());
        }
    }

    @Test
    void signalsSlowAnswers() throws Exception {
        try (Server server = new Server(new ServerSocket(), 100, "HTTP/1.1 204\n\n")) {
            Result result = run("--max-total", "50", server.url("/"));
            assertEquals(new Result(3, result.out(), "reqtimer: took longer than 50 ms\n"), result);
            assertEquals(0, run("--max-total", "20000", server.url("/")).exitCode());
        }
    }

    @Test
    void reportsAFailureToWriteTheResult() throws Exception {
        var full =
                new OutputStream() {
                    @Override
                    public void write(int b) throws IOException {
                        throw new IOException("No space left on device");
                    }
                };
        var err = new ByteArrayOutputStream();
        try (Server server = new Server("HTTP/1.1 204\n\n")) {
            int exitCode =
                    Reqtimer.run(
                            new String[] {server.url("/")},
                            SSLContext.getDefault(),
                            new PrintStream(full, false, StandardCharsets.UTF_8),
                            new PrintStream(err, true, StandardCharsets.UTF_8));
            assertEquals(1, exitCode);
            assertEquals(
                    "reqtimer: cannot write to standard output",
                    err.toString(StandardCharsets.UTF_8).strip());
        }
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            textBlock =
                    """
                    ''                                                 | without an answer
                    SSH-2.0$                                           | not HTTP/1.1
                    HTTP/1.1 200 OK$                                   | in the middle of the answer
                    HTTP/1.1 200 OK$Content-Length: 9$$x               | in the middle of the answer
                    HTTP/1.1 200 OK$Content-Length: -9$$x              | a wrong length
                    HTTP/1.1 200 OK$Transfer-Encoding: chunked$$z$     | a wrong length
                    HTTP/1.1 200 OK$Transfer-Encoding: chunked$$1$xy$  | a damaged chunk
                    HTTP/1.1 200 OK$Transfer-Encoding: chunked$$1$x$   | in the middle of the answer
                    """)
    void reportsBrokenAnswers(String answer, String message) throws Exception {
        try (Server server = new Server(answer.replace("$", "\n"))) {
            Result result = run(server.url("/"));
            assertEquals(1, result.exitCode());
            assertEquals("", result.out());
            assertTrue(result.err().endsWith(message + "\n"), result.err());
        }
    }

    @Test
    void limitsTheHeaders() throws Exception {
        try (Server server = new Server("HTTP/1.1 200 OK\nX: " + "x".repeat(300_000))) {
            assertTrue(run(server.url("/")).err().contains("too many headers"));
        }
    }

    @Test
    void givesUpAfterTheTimeout() throws Exception {
        try (Server server = new Server(new ServerSocket(), 5000, "HTTP/1.1 204\n\n")) {
            Result result = run("--timeout", "1", server.url("/"));
            assertEquals(1, result.exitCode());
            assertTrue(result.err().endsWith("no complete answer within 1 s\n"), result.err());
        }
    }

    @Test
    void explainsAWrongHost() throws Exception {
        assertEquals(
                new Result(1, "", "reqtimer: https://nowhere.invalid: cannot find this host\n"),
                run("nowhere.invalid"));
    }

    @Test
    void checksTheCertificate(@TempDir Path dir) throws Exception {
        SSLContext own = selfSigned(dir);
        try (Server server =
                new Server(own.getServerSocketFactory().createServerSocket(), 0, "HTTP/1.1 204\n\n")) {
            int port = server.socket.getLocalPort();
            Result trusted = run(own, "https://localhost:" + port);
            assertEquals("", trusted.err());
            assertTrue(trusted.out().contains("with TLSv1.3"), trusted.out());
            assertTrue(trusted.out().contains("  TLS  "), trusted.out());

            // The certificate is only for localhost
            assertEquals(1, run(own, "https://127.0.0.1:" + port).exitCode());
            // Nobody else trusts it
            assertEquals(1, run("https://localhost:" + port).exitCode());
        }
    }

    private static SSLContext selfSigned(Path dir) throws Exception {
        Path file = dir.resolve("keys.p12");
        char[] password = "password".toCharArray();
        Process keytool =
                new ProcessBuilder(
                                Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                                "-genkeypair", "-keyalg", "EC", "-alias", "test",
                                "-dname", "CN=localhost", "-ext", "SAN=dns:localhost",
                                "-storetype", "PKCS12", "-keystore", file.toString(),
                                "-storepass", "password")
                        .redirectErrorStream(true)
                        .start();
        String output = new String(keytool.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, keytool.waitFor(), output);

        KeyStore keys = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(file)) {
            keys.load(in, password);
        }
        var keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keyManagers.init(keys, password);
        KeyStore trusted = KeyStore.getInstance("PKCS12");
        trusted.load(null, null);
        trusted.setCertificateEntry("test", keys.getCertificate("test"));
        var trustManagers =
                TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trustManagers.init(trusted);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(keyManagers.getKeyManagers(), trustManagers.getTrustManagers(), null);
        return context;
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "ftp://example.com",
                "http://",
                "http://exa mple.com",
                "http://user:secret@example.com",
                "http://example.com:99999",
                "-n 0 example.com",
                "-n 101 example.com",
                "--timeout 0 example.com",
                "--max-total 0 example.com"
            })
    void rejectsWrongUsage(String args) throws Exception {
        String[] split = args.contains("exa mple") ? new String[] {args} : args.split(" ");
        Result result = run(args.isEmpty() ? new String[0] : split);
        assertEquals(2, result.exitCode(), result.err());
        assertTrue(result.err().contains("Usage: reqtimer"), result.err());
        assertFalse(result.err().contains("secret"));
    }
}
