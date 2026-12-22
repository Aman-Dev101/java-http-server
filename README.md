# java-http-server

![CI](https://github.com/Aman-Dev101/java-http-server/actions/workflows/ci.yml/badge.svg)

A multi-threaded HTTP/1.1 server built from raw TCP sockets in Java 21. No frameworks.

## Features
- Request parser with size limits, router, static files
- Keep-alive, graceful shutdown, `/metrics`, optional access log
- Three concurrency models: single thread, bounded pool, virtual threads
- Backpressure: `503` + `Retry-After` when the pool queue is full
- Path traversal protection and slow-client deadlines
- 73 JUnit tests, CI, Docker

## Run
```bash
mvn clean package
java -cp target/classes io.github.amandev101.httpserver.Main --model=pool
```
Or with Docker:
```bash
docker build -t java-http-server .
docker run --rm -p 8080:8080 java-http-server
```
Options: `--port --model=single|pool|virtual --threads --queue --timeout --root --access-log=true`

Endpoints: `GET /hello`, `POST /echo`, `GET /health`, `GET /slow?ms=`, `GET /metrics`

### Benchmark Environment
* **OS:** Microsoft Windows 11 Home Single Language
* **CPU:** 12th Gen Intel(R) Core(TM) i3-1215U (6 Cores, 8 Threads)
* **RAM:** 7.69 GB
* **Java Version:** java version "23.0.1" 
* **Load Testing Tool:** k6

`/slow?ms=100` (simulated blocking call):

| Model | Requests/s | p95 latency | Failures |
|---|---|---|---|
| Single thread | 9.1 | 5.51 s | 0% |
| Pool (16 threads) | 145 | 392 ms | 0% |
| Virtual threads | 437 | 133 ms | 0% |

`/hello` (no blocking work):

| Model | Requests/s | p95 latency | Failures |
|---|---|---|---|
| Single thread | 6,296 | 12.5 ms | 0% |
| Pool (16 threads) | 6,494 | 13.6 ms | 0% |
| Virtual threads | 5,952 | 15.1 ms | 0% |

The models are effectively tied here: runs varied widely (virtual: 2,881 to 7,309 req/s).
## Design decisions
- **Bounded queue:** overload gets a fast 503 instead of growing memory without limit.
- **Virtual threads:** high throughput for blocking work, but no built-in limit on connections.
- **Keep-alive in the pool:** connections are closed when others are queued, so workers are shared.
- **Total request deadline:** stops clients that send one byte at a time.

## Limitations
No TLS, HTTP/2 or chunked request bodies. Static files are read fully into memory. Single-thread mode disables keep-alive. An idle keep-alive connection can delay new ones in pool mode. `/metrics` latency excludes queue wait.