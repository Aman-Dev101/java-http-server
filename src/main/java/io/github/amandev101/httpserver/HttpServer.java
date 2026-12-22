package io.github.amandev101.httpserver;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The server. The ONLY thing that differs between concurrency models is how an accepted
 * connection is handed to a thread (see dispatch):
 *
 *   SINGLE  - handled right on the accept thread: one connection at a time (the baseline)
 *   POOL    - fixed number of worker threads + BOUNDED queue; when both are full the
 *             connection is rejected immediately with 503 (backpressure)
 *   VIRTUAL - one Java 21 virtual thread per connection (cheap, but unbounded)
 */
public final class HttpServer implements AutoCloseable {

    public enum Model { SINGLE, POOL, VIRTUAL }

    public record Config(int port, Model model, int poolSize, int queueCapacity, int readTimeoutMillis,
                         int idleTimeoutMillis, int maxRequestsPerConnection) {
        public Config {
            if (port < 0 || port > 65_535) throw new IllegalArgumentException("port must be 0-65535");
            Objects.requireNonNull(model, "model");
            if (poolSize < 1) throw new IllegalArgumentException("threads must be >= 1");
            if (queueCapacity < 1) throw new IllegalArgumentException("queue must be >= 1");
            if (readTimeoutMillis < 1) throw new IllegalArgumentException("timeout must be >= 1");
            if (idleTimeoutMillis < 1) throw new IllegalArgumentException("idle must be >= 1");
            if (maxRequestsPerConnection < 1) throw new IllegalArgumentException("max requests must be >= 1");
        }

        public Config(int port, Model model, int poolSize, int queueCapacity, int readTimeoutMillis) {
            this(port, model, poolSize, queueCapacity, readTimeoutMillis, readTimeoutMillis, 100);
        }

        public static Config defaults() {
            return new Config(8080, Model.POOL, 16, 64, 5_000);
        }
    }

    private static final System.Logger LOG = System.getLogger(HttpServer.class.getName());
    private static final int LINGER_MILLIS = 200;
    private static final int MAX_LINGER_BYTES = 16 * 1024;

    private final Config config;
    private final Router router;
    private final HttpRequestParser parser = new HttpRequestParser(); // stateless, thread-safe
    private final ServerSocket serverSocket;
    private final ExecutorService executor; // null for SINGLE
    private volatile boolean running = true;
    private final Set<Socket> open = ConcurrentHashMap.newKeySet();
    private final Set<Socket> idle = ConcurrentHashMap.newKeySet();
        private final Metrics metrics = new Metrics();
            private volatile boolean accessLog;

    public HttpServer(Config config, Router router) throws IOException {
        this.config = config;
        this.router = router;
                this.serverSocket = new ServerSocket(config.port(), 1024); // larger accept backlog
        this.executor = switch (config.model()) {
            case SINGLE -> null;
            case POOL -> new ThreadPoolExecutor(
                    config.poolSize(), config.poolSize(),
                    0L, TimeUnit.MILLISECONDS,
                    new ArrayBlockingQueue<>(config.queueCapacity()), // bounded on purpose
                    namedThreads("worker-"),
                    new ThreadPoolExecutor.AbortPolicy());            // full -> RejectedExecutionException
            case VIRTUAL -> Executors.newVirtualThreadPerTaskExecutor();
        };
    }

    public int getPort() {
        return serverSocket.getLocalPort();
    }

    /** Runs the accept loop on the calling thread until close() is called. */
    public void serve() {
        while (running) {
            Socket client;
            try {
                client = serverSocket.accept();
            } catch (IOException e) {
                if (!running) {
                    return; // closed on purpose
                }
                LOG.log(System.Logger.Level.ERROR, "accept failed: " + e.getMessage());
                pause();
                continue;
            }
            dispatch(client);
        }
    }
        public void enableAccessLog() {
        accessLog = true;
    }
        public String metricsJson() {
        int queueDepth = executor instanceof ThreadPoolExecutor pool ? pool.getQueue().size() : 0;
        return metrics.toJson(open.size(), queueDepth);
    }

    private void dispatch(Socket client) {
        open.add(client);
        if (executor == null) {
            handleConnection(client);
            return;
        }
        try {
            executor.execute(() -> handleConnection(client));
        } catch (RejectedExecutionException overloaded) {

            open.remove(client);
                        metrics.recordRejected();
            Thread.startVirtualThread(() -> rejectOverloaded(client));
        }
    }

    private void handleConnection(Socket client) {
        try (client) {
            client.setTcpNoDelay(true);
            DeadlineInputStream timed = new DeadlineInputStream(client.getInputStream());
            BufferedInputStream in = new BufferedInputStream(timed);
                        OutputStream out = new BufferedOutputStream(client.getOutputStream());

            int served = 0;
            while (true) {
                                timed.stop();
                if (served > 0 && !awaitNextRequest(client, in)) {
                    return;
                }
                client.setSoTimeout(config.readTimeoutMillis());
                                timed.start(config.readTimeoutMillis());

                HttpRequest request;
                try {
                    request = parser.parse(in);
                } catch (HttpParseException e) {
                    respondAndLinger(client, out, HttpResponse.error(e.getStatus()));
                    return;
                } catch (SocketTimeoutException e) {
                    respondAndLinger(client, out, HttpResponse.error(HttpStatus.REQUEST_TIMEOUT));
                    return;
                }
                if (request == null) {
                    return;
                }
                   long start = System.nanoTime();
                HttpResponse response;
                try {
                    response = router.route(request);
                } catch (Exception e) {
                    LOG.log(System.Logger.Level.ERROR,
                            "Handler failed for " + request.method() + " " + request.path(), e);
                    response = HttpResponse.error(HttpStatus.INTERNAL_SERVER_ERROR);
                }
                served++;
                boolean keepAlive = request.keepAlive() && mayKeepAlive(served);
                response.writeTo(out, keepAlive, !request.method().equals("HEAD"));
                                metrics.recordRequest(System.nanoTime() - start);
                                                if (accessLog) {
                    // strip line breaks so a request can't forge log lines
                    LOG.log(System.Logger.Level.INFO, request.method() + " "
                            + request.path().replaceAll("[\\r\\n]", "_") + " " + response.status().code());
                }
                if (!keepAlive) {
                    if (in.available() > 0) {
                        lingeringClose(client);
                    }
                    return;
                }
            }
        } catch (IOException e) {
            // client disconnected: nothing to do
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.ERROR, "Unexpected error in connection handler", e);
        } finally {
            open.remove(client);
        }
    }

    /** Waits for the next request; false means close the idle connection. */
    private boolean awaitNextRequest(Socket client, BufferedInputStream in) throws IOException {
        idle.add(client);
        try {
            if (!running && in.available() == 0) {
                return false;
            }
            client.setSoTimeout(config.idleTimeoutMillis());
            in.mark(1);
            if (in.read() == -1) {
                return false;
            }
            in.reset();
            return true;
        } catch (SocketTimeoutException e) {
            return false;
        } finally {
            idle.remove(client);
        }
    }

    private boolean mayKeepAlive(int served) {
        if (!running || served >= config.maxRequestsPerConnection() || executor == null) {
            return false;
        }
        return !(executor instanceof ThreadPoolExecutor pool) || pool.getQueue().isEmpty();
    }

    private void rejectOverloaded(Socket client) {
        try (client) {
            HttpResponse.error(HttpStatus.SERVICE_UNAVAILABLE)
                    .header("Retry-After", "1")
                    .writeTo(new BufferedOutputStream(client.getOutputStream()), false, true);
            lingeringClose(client);
        } catch (IOException ignored) {
            // client already gone
        }
    }

    private void respondAndLinger(Socket client, OutputStream out, HttpResponse response) throws IOException {
        response.writeTo(out, false, true);
        lingeringClose(client);
    }

    /**
     * Closing a socket that still has unread incoming data makes TCP send a RST, and a RST can
     * make the client throw away the response we just wrote. So: send our FIN first, then read
     * (and discard) whatever the client still sends, briefly, then close. nginx calls this
     * "lingering close".
     */
        private static void lingeringClose(Socket client) {
        try {
            client.shutdownOutput();
            client.setSoTimeout(LINGER_MILLIS);
            InputStream in = client.getInputStream();
            byte[] sink = new byte[1024];
            int total = 0;
            int n;
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
            while (total < MAX_LINGER_BYTES && System.nanoTime() - end < 0
                    && (n = in.read(sink)) != -1) {
                total += n;
            }
        } catch (IOException ignored) {
            // timeout or reset: we are closing anyway
        }
    }

    private static ThreadFactory namedThreads(String prefix) {
        AtomicInteger counter = new AtomicInteger();
        return runnable -> new Thread(runnable, prefix + counter.incrementAndGet());
    }

    private static void pause() {
        try {
            Thread.sleep(50);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() throws IOException {
        shutdown(10_000);
    }

    /** Stop accepting, let in-flight requests finish, then force-close the rest. */
    public synchronized void shutdown(long graceMillis) throws IOException {
        running = false;
        serverSocket.close();
        for (Socket socket : idle) {
            try {
                socket.shutdownInput();
            } catch (IOException ignored) {
                // already closed
            }
        }
        if (executor != null) {
            executor.shutdown();
        }
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(graceMillis);
        while (!open.isEmpty() && System.nanoTime() < deadline) {
            pause();
        }
        for (Socket socket : open) {
            try {
                socket.close();
            } catch (IOException ignored) {
                // already closed
            }
        }
        if (executor != null) {
            executor.shutdownNow();
        }
    }
}