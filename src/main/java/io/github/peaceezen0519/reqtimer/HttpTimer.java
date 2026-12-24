package io.github.peaceezen0519.reqtimer;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSessionContext;
import javax.net.ssl.SSLSocket;

/**
 * Sends GET requests over a plain socket, because Java's HTTP clients don't tell when each phase
 * ends. Every request uses a new connection and HTTP/1.1.
 */
final class HttpTimer {
    private static final int MAX_HEADER_BYTES = 256 * 1024;

    private final SSLContext tls;
    private final Duration timeout;

    HttpTimer(SSLContext tls, Duration timeout) {
        this.tls = tls;
        this.timeout = timeout;
        warmUp();
    }

    /**
     * Loads many of Java's TLS classes by preparing a greeting that is never sent. Otherwise they
     * would count as part of the first handshake.
     */
    private void warmUp() {
        try {
            SSLEngine engine = tls.createSSLEngine("localhost", 443);
            engine.setUseClientMode(true);
            engine.beginHandshake();
            engine.wrap(
                    ByteBuffer.allocate(0),
                    ByteBuffer.allocate(engine.getSession().getPacketBufferSize()));
        } catch (IOException e) {
            // It is only a preparation. A real problem will show up in the request
        }
    }

    /** Makes the next handshake a complete one. Java would shorten it for a host it knows. */
    private void forgetSessions() {
        SSLSessionContext sessions = tls.getClientSessionContext();
        for (byte[] id : Collections.list(sessions.getIds())) {
            SSLSession session = sessions.getSession(id);
            if (session != null) {
                session.invalidate();
            }
        }
    }

    Response get(WebAddress address) throws IOException {
        boolean secure = address.secure();
        int port = address.port();
        String host = address.host();

        forgetSessions();
        long start = System.nanoTime();
        long deadline = start + timeout.toNanos();
        InetAddress[] addresses = InetAddress.getAllByName(host);
        long resolved = System.nanoTime();
        try (Socket plain = connect(addresses, port, deadline)) {
            long connected = System.nanoTime();
            Socket socket = plain;
            String version = "";
            if (secure) {
                SSLSocket encrypted =
                        (SSLSocket) tls.getSocketFactory().createSocket(plain, host, port, true);
                SSLParameters parameters = encrypted.getSSLParameters();
                // Without this, a valid certificate of any other site would be accepted
                parameters.setEndpointIdentificationAlgorithm("HTTPS");
                encrypted.setSSLParameters(parameters);
                encrypted.setSoTimeout(remainingMillis(deadline));
                encrypted.startHandshake();
                version = encrypted.getSession().getProtocol();
                socket = encrypted;
            }
            long secured = secure ? System.nanoTime() : connected;

            socket.getOutputStream().write(request(address.uri()));
            Reader in = new Reader(socket, deadline);
            in.awaitFirstByte();
            long answered = System.nanoTime();
            int status = in.status();
            Map<String, String> headers = in.headers();
            while (status >= 100 && status < 200) {
                // Such as 103 Early Hints. The real response follows
                status = in.status();
                headers = in.headers();
            }
            long bytes = in.skipBody(status, headers);
            long finished = System.nanoTime();

            return new Response(
                    address.uri(),
                    plain.getInetAddress().getHostAddress(),
                    version,
                    status,
                    utf8(headers.get("location")),
                    bytes,
                    new Timing(
                            resolved - start,
                            connected - resolved,
                            secured - connected,
                            answered - secured,
                            finished - answered));
        }
    }

    /** Headers are read as ISO 8859-1, but browsers expect UTF-8 in this one, so servers send it. */
    private static String utf8(String header) {
        return header == null
                ? null
                : new String(
                        header.getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8);
    }

    /** Tries one address after the other, as a host can have several that don't all work. */
    private Socket connect(InetAddress[] addresses, int port, long deadline) throws IOException {
        IOException failure = null;
        for (int i = 0; i < addresses.length; i++) {
            Socket socket = new Socket();
            try {
                int share = Math.max(1, remainingMillis(deadline) / (addresses.length - i));
                // Otherwise the request can be held back until the server confirms the handshake
                socket.setTcpNoDelay(true);
                socket.connect(new InetSocketAddress(addresses[i], port), share);
                return socket;
            } catch (IOException e) {
                socket.close();
                failure = e;
            }
        }
        throw failure;
    }

    private static byte[] request(URI uri) {
        String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        String query = uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery();
        return ("GET " + path + query + " HTTP/1.1\r\n"
                        + "Host: " + uri.getRawAuthority() + "\r\n"
                        + "User-Agent: reqtimer/0.1.0\r\n"
                        + "Accept: */*\r\n"
                        + "Connection: close\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII);
    }

    private static int remainingMillis(long deadline) throws SocketTimeoutException {
        long millis = (deadline - System.nanoTime()) / 1_000_000;
        if (millis <= 0) {
            throw new SocketTimeoutException();
        }
        return (int) Math.min(millis, Integer.MAX_VALUE);
    }

    /** Reads a response. The deadline is for all of it, so a slow drip of bytes runs out too. */
    private static final class Reader {
        private final InputStream in;
        private int headerBytes;

        Reader(Socket socket, long deadline) throws IOException {
            InputStream stream = socket.getInputStream();
            in =
                    new BufferedInputStream(
                            new InputStream() {
                                @Override
                                public int read() throws IOException {
                                    byte[] one = new byte[1];
                                    return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
                                }

                                @Override
                                public int read(byte[] b, int offset, int length)
                                        throws IOException {
                                    socket.setSoTimeout(remainingMillis(deadline));
                                    return stream.read(b, offset, length);
                                }
                            },
                            64 * 1024);
        }

        void awaitFirstByte() throws IOException {
            in.mark(1);
            if (in.read() < 0) {
                throw new EOFException("the server closed the connection without an answer");
            }
            in.reset();
        }

        int status() throws IOException {
            String line = line();
            if (!line.matches("HTTP/1\\.[01] [1-9]\\d\\d( .*)?")) {
                throw new IOException("the answer is not HTTP/1.1");
            }
            return Integer.parseInt(line.substring(9, 12));
        }

        /** The names are in lower case. If one is repeated, the last counts. */
        Map<String, String> headers() throws IOException {
            Map<String, String> headers = new HashMap<>();
            for (String line = line(); !line.isEmpty(); line = line()) {
                int colon = line.indexOf(':');
                if (colon > 0) {
                    headers.put(
                            line.substring(0, colon).toLowerCase(Locale.ROOT),
                            line.substring(colon + 1).strip());
                }
            }
            return headers;
        }

        /** Reads the body and returns its size. */
        long skipBody(int status, Map<String, String> headers) throws IOException {
            if (status == 204 || status == 304) {
                return 0;
            }
            if (headers.getOrDefault("transfer-encoding", "")
                    .toLowerCase(Locale.ROOT)
                    .contains("chunked")) {
                return skipChunks();
            }
            String length = headers.get("content-length");
            if (length != null) {
                long bytes = number(length, 10);
                skip(bytes);
                return bytes;
            }
            // Without a length, the body ends when the connection does
            long bytes = 0;
            byte[] buffer = new byte[64 * 1024];
            for (int n = in.read(buffer); n >= 0; n = in.read(buffer)) {
                bytes += n;
            }
            return bytes;
        }

        private long skipChunks() throws IOException {
            long total = 0;
            while (true) {
                headerBytes = 0;
                long size = number(line().split(";", 2)[0].strip(), 16);
                if (size == 0) {
                    headers(); // Trailers, which end with an empty line as well
                    return total;
                }
                skip(size);
                total += size;
                if (!line().isEmpty()) {
                    throw new IOException("the answer has a damaged chunk");
                }
            }
        }

        private void skip(long bytes) throws IOException {
            byte[] buffer = new byte[64 * 1024];
            for (long left = bytes; left > 0; ) {
                int n = in.read(buffer, 0, (int) Math.min(buffer.length, left));
                if (n < 0) {
                    throw incomplete();
                }
                left -= n;
            }
        }

        private String line() throws IOException {
            ByteArrayOutputStream line = new ByteArrayOutputStream();
            for (int b = in.read(); b != '\n'; b = in.read()) {
                if (b < 0) {
                    throw incomplete();
                }
                if (++headerBytes > MAX_HEADER_BYTES) {
                    throw new IOException("the answer has too many headers");
                }
                line.write(b);
            }
            String text = line.toString(StandardCharsets.ISO_8859_1);
            return text.endsWith("\r") ? text.substring(0, text.length() - 1) : text;
        }

        private static long number(String text, int radix) throws IOException {
            try {
                long number = Long.parseLong(text, radix);
                if (number >= 0) {
                    return number;
                }
            } catch (NumberFormatException e) {
                // Reported below
            }
            throw new IOException("the answer has a wrong length");
        }

        private static EOFException incomplete() {
            return new EOFException("the connection was closed in the middle of the answer");
        }
    }
}
