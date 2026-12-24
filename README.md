# reqtimer

[![Tests](https://github.com/peaceezen0519/reqtimer-java/actions/workflows/ci.yml/badge.svg)](https://github.com/peaceezen0519/reqtimer-java/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/peaceezen0519/reqtimer-java)](https://github.com/peaceezen0519/reqtimer-java/releases/latest)
[![Licence: MIT](https://img.shields.io/badge/licence-MIT-blue)](LICENSE)

Shows where the time goes in a web request: finding the host, connecting, encryption,
waiting for the server, or downloading.

```
$ java -jar target/reqtimer.jar https://github.com
https://github.com
  200, 532,702 bytes from 140.82.114.4 with TLSv1.3

  DNS lookup      11.6 ms  |#                                       |
  Connect         49.7 ms  | ####                                   |
  TLS            105.5 ms  |     #########                          |
  Wait            88.8 ms  |              ########                  |
  Transfer       217.7 ms  |                      ##################|
  Total          473.3 ms
```

Inspired by [httptap](https://github.com/ozeranskii/httptap) by ozeranskii, a tool in
Python with more ways to show the result. reqtimer is written from scratch in Java.

## Download

Get [reqtimer.jar](https://github.com/peaceezen0519/reqtimer-java/releases/latest/download/reqtimer.jar)
from the latest release. It needs Java 21 or later, and nothing else:

```
java -jar reqtimer.jar https://github.com
```

## Build it yourself

Needs a JDK, version 21 or later. Maven is downloaded by the wrapper.

```
./mvnw package
```

This runs the tests and makes `target/reqtimer.jar`, which runs on its own.

## Use

```
java -jar target/reqtimer.jar example.com
java -jar target/reqtimer.jar --repeat 10 https://example.com/search?q=x
java -jar target/reqtimer.jar --follow --max-total 500 http://example.com
```

| Option | Effect |
|---|---|
| `-n N`, `--repeat N` | Send the request N times, and show the fastest, median and slowest |
| `-L`, `--follow` | Follow up to 10 redirects, and time each |
| `--timeout SECONDS` | How long a request may take (default 30) |
| `--max-total MS` | Exit with code 3 if it takes longer. With `--repeat`, the median counts |

| Exit code | Meaning |
|---|---|
| 0 | There was a complete answer, whatever its status |
| 1 | There was no complete answer, or the result could not be printed |
| 2 | Wrong usage |
| 3 | It took longer than `--max-total` |

## What the phases mean

| Phase | A long time suggests |
|---|---|
| DNS lookup | A slow name server |
| Connect | A server that is far away, as this takes one round trip |
| TLS | A distant server, or a long chain of certificates |
| Wait | A server that takes long to prepare the answer |
| Transfer | A large answer, or a slow connection |

## Limits

- **The first encrypted request looks slower than it is**, by about 40 ms, because Java is
  still loading classes. `--repeat 5` or more gives a median without that. For a small page,
  those medians were within a few milliseconds of what curl reports.
- Every request uses HTTP/1.1 and a new connection. Browsers often do better, by using
  HTTP/2 or 3 and keeping connections open.
- It only sends GET requests, and doesn't use a proxy.
- The operating system may remember DNS lookups from earlier requests.

## How it works

Java's HTTP clients don't tell when each phase ends, so reqtimer opens a socket and speaks
HTTP itself.

- `HttpTimer` sends a request and takes the times.
- `WebAddress` reads addresses, and finds out where redirects lead.
- `Timing` holds the times, and `Report` prints them.
- `Reqtimer` handles options, redirects and exit codes.

## Licence

MIT. See [LICENSE](LICENSE).
