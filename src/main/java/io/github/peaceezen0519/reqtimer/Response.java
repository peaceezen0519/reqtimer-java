package io.github.peaceezen0519.reqtimer;

import java.net.URI;

/**
 * What came back from one request.
 *
 * @param address the IP address that answered
 * @param tls the version of TLS, or an empty string without encryption
 * @param location where a redirect leads, or null
 * @param bytes the size of the body as it was sent
 */
record Response(
        URI uri, String address, String tls, int status, String location, long bytes, Timing timing) {
    boolean isRedirect() {
        return location != null
                && (status == 301 || status == 302 || status == 303 || status == 307 || status == 308);
    }
}
