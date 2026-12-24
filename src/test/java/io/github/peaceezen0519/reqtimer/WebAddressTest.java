package io.github.peaceezen0519.reqtimer;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URISyntaxException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class WebAddressTest {
    @ParameterizedTest
    @CsvSource({
        "http://a.example/b/c?d, ?page=2, http://a.example/b/c?page=2",
        "http://a.example/b/, ?page=2, http://a.example/b/?page=2",
        "http://a.example, ?page=2, http://a.example?page=2",
        "http://a.example/b/c?d, e, http://a.example/b/e",
        "http://a.example/b/c, ../e?f, http://a.example/e?f",
        "http://a.example:81/b, /e, http://a.example:81/e",
        "http://a.example, e, http://a.example/e",
        "https://a.example/b, //c.example/d, https://c.example/d",
        "https://a.example/b, http://c.example:81, http://c.example:81"
    })
    void redirects(String from, String location, String to) throws URISyntaxException {
        assertEquals(to, WebAddress.parse(from).resolve(location).uri().toString());
    }
}
