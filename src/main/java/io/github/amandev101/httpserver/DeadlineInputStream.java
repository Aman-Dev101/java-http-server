package io.github.amandev101.httpserver;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.util.concurrent.TimeUnit;

/** Limits the TOTAL time spent reading one request, not just the wait for each byte. */
final class DeadlineInputStream extends FilterInputStream {

    private long deadline;
    private boolean armed;

    DeadlineInputStream(InputStream in) {
        super(in);
    }

    void start(int millis) {
        deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
        armed = true;
    }

    void stop() {
        armed = false;
    }

    @Override
    public int read() throws IOException {
        check();
        return super.read();
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
        check();
        return super.read(buffer, offset, length);
    }

    private void check() throws SocketTimeoutException {
        if (armed && System.nanoTime() - deadline > 0) {
            throw new SocketTimeoutException("request deadline exceeded");
        }
    }
}