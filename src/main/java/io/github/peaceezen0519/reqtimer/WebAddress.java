package io.github.peaceezen0519.reqtimer;

import java.net.IDN;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An http or https address that can be requested.
 *
 * @param uri the whole address, in ASCII
 * @param host the name or IP address to connect to
 */
record WebAddress(URI uri, String host, int port) {
    /** Only at the start, as there can be another address in the query. */
    private static final Pattern SCHEME = Pattern.compile("[A-Za-z][A-Za-z0-9+.-]*://");

    private static final Pattern AUTHORITY =
            Pattern.compile("(\\[[^\\]]+\\]|[^:]+)(?::(\\d{0,5}))?");

    /** An underscore is not allowed in domain names, but common in names of containers. */
    private static final Pattern HOST = Pattern.compile("\\[.+\\]|[A-Za-z0-9._-]+");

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
        // Not getHost() and getPort(), which know only host names by the strict rules
        String authority = Objects.requireNonNullElse(uri.getRawAuthority(), "");
        if (authority.contains("@")) {
            throw new URISyntaxException("", "user names are not supported");
        }
        Matcher parts = AUTHORITY.matcher(authority);
        if (!parts.matches()) {
            throw new URISyntaxException(uri.toString(), "expected a host");
        }
        String host = asciiHost(parts.group(1));
        String digits = Objects.requireNonNullElse(parts.group(2), "");
        int port =
                digits.isEmpty()
                        ? scheme.equalsIgnoreCase("https") ? 443 : 80
                        : Integer.parseInt(digits);
        if (port > 65_535) {
            throw new URISyntaxException(uri.toString(), "expected a port up to 65535");
        }
        String address =
                scheme + "://" + host + (digits.isEmpty() ? "" : ":" + port) + uri.getRawPath();
        if (uri.getRawQuery() != null) {
            address += "?" + uri.getRawQuery();
        }
        if (uri.getRawFragment() != null) {
            address += "#" + uri.getRawFragment();
        }
        // IPv6 addresses have brackets in a URI
        return new WebAddress(
                new URI(new URI(address).toASCIIString()), host.replaceAll("[\\[\\]]", ""), port);
    }

    /** Turns a host such as bücher.example into the form that name servers know. */
    private static String asciiHost(String host) throws URISyntaxException {
        try {
            String ascii = host.startsWith("[") ? host : IDN.toASCII(host);
            if (HOST.matcher(ascii).matches()) {
                return ascii;
            }
        } catch (IllegalArgumentException e) {
            // Reported below
        }
        throw new URISyntaxException(host, "expected a host");
    }

    boolean secure() {
        return uri.getScheme().equalsIgnoreCase("https");
    }
}
