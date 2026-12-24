package io.github.peaceezen0519.reqtimer;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.regex.Pattern;

/** An http or https address that can be requested. */
record WebAddress(URI uri) {
    /** Only at the start, as there can be another address in the query. */
    private static final Pattern SCHEME = Pattern.compile("[A-Za-z][A-Za-z0-9+.-]*://");

    private static final Pattern UNSAFE = Pattern.compile("[ \"<>^`{|}]");

    /**
     * Reads an address as a person would type it, so {@code https://} can be left out.
     *
     * @throws URISyntaxException with a reason that does not contain the address, as there could be
     *     a password in it
     */
    static WebAddress parse(String text) throws URISyntaxException {
        return of(new URI(encode(SCHEME.matcher(text).lookingAt() ? text : "https://" + text)));
    }

    /** Finds out where a redirect from this address leads. */
    WebAddress resolve(String location) throws URISyntaxException {
        if (location.startsWith("?")) {
            // Java would drop the last part of the path, by an older version of the standard
            return of(new URI(withoutQuery() + encode(location)));
        }
        return of(uri.resolve(new URI(encode(location))));
    }

    private String withoutQuery() {
        return uri.getScheme() + "://" + uri.getRawAuthority() + uri.getRawPath();
    }

    /** Encodes characters that addresses should not contain, but that browsers accept. */
    private static String encode(String text) {
        return UNSAFE.matcher(text)
                .replaceAll(match -> String.format("%%%02X", (int) match.group().charAt(0)));
    }

    /** Makes sure that the address can be requested, and encodes characters outside ASCII. */
    private static WebAddress of(URI uri) throws URISyntaxException {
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
        return new WebAddress(new URI(uri.toASCIIString()));
    }

    boolean secure() {
        return uri.getScheme().equalsIgnoreCase("https");
    }

    /** The host without the brackets that IPv6 addresses have in a URI. */
    String host() {
        return uri.getHost().replaceAll("[\\[\\]]", "");
    }

    int port() {
        return uri.getPort() >= 0 ? uri.getPort() : secure() ? 443 : 80;
    }
}
