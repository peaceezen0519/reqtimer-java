package io.github.peaceezen0519.reqtimer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.net.URI;
import java.net.URISyntaxException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class WebAddressTest {
    @ParameterizedTest
    @CsvSource({
        "a.example, https://a.example",
        "a.example:81/b, https://a.example:81/b",
        "HTTP://a.example/b?c#d, HTTP://a.example/b?c#d",
        "a.example/?u=http://b.example, https://a.example/?u=http://b.example",
        "http://a.example/?u=http://b.example, http://a.example/?u=http://b.example",
        "http://a.example/b c?d={1|2}, http://a.example/b%20c?d=%7B1%7C2%7D",
        "http://a.example/b%20c?d=%7B, http://a.example/b%20c?d=%7B"
    })
    void typedAddresses(String text, String address) throws URISyntaxException {
        assertEquals(address, WebAddress.parse(text).uri().toString());
    }

    @ParameterizedTest
    @CsvSource({
        "http://my_service:8080/a?b#c, http://my_service:8080/a?b#c, my_service, 8080",
        "http://b\u00fccher.example, http://xn--bcher-kva.example, xn--bcher-kva.example, 80",
        "https://[::1]/a, https://[::1]/a, ::1, 443",
        "https://[::1]:8443, https://[::1]:8443, ::1, 8443",
        "http://a.example:/b, http://a.example/b, a.example, 80"
    })
    void hosts(String text, String address, String host, int port) throws URISyntaxException {
        assertEquals(
                new WebAddress(URI.create(address), host, port), WebAddress.parse(text));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "http://",
                "http://:80",
                "http:///a",
                "http://a b",
                "http://a%20b",
                "http://a.example:x",
                "http://a.example:65536",
                "http://a..example",
                "http://[::1",
                "http://[x]",
                "http://user:secret@my_service",
                "ftp://a.example"
            })
    void rejectsWrongAddresses(String text) {
        var e = assertThrows(URISyntaxException.class, () -> WebAddress.parse(text));
        assertFalse(e.getReason().contains("secret"));
    }

    @ParameterizedTest
    @CsvSource({
        "http://a.example/b/c?d, ?page=2, http://a.example/b/c?page=2",
        "http://a.example/b/, ?page=2, http://a.example/b/?page=2",
        "http://a.example, ?page=2, http://a.example?page=2",
        "http://a.example/b/c?d, e, http://a.example/b/e",
        "http://a.example/b/c, ../e?f, http://a.example/e?f",
        "http://a.example:81/b, /e, http://a.example:81/e",
        "http://a.example, e, http://a.example/e",
        "http://my_service:81/b, c, http://my_service:81/c",
        "http://a.example, //b\u00fccher.example/c, http://xn--bcher-kva.example/c",
        "http://a.example/b, /c d, http://a.example/c%20d",
        "http://a.example/b, ?c d, http://a.example/b?c%20d",
        "https://a.example/b, //c.example/d, https://c.example/d",
        "https://a.example/b, http://c.example:81, http://c.example:81"
    })
    void redirects(String from, String location, String to) throws URISyntaxException {
        assertEquals(to, WebAddress.parse(from).resolve(location).uri().toString());
    }
}
