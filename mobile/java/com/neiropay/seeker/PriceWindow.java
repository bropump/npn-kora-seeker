package com.neiropay.seeker;

import java.io.IOException;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.function.LongSupplier;

/** One SOL/NEIRO request per feed, including concurrent startup and quote requests. */
final class PriceWindow {
    private final LongSupplier clock;
    private FutureTask<String> current;
    private long deadline;

    PriceWindow(LongSupplier clock) { this.clock = clock; }

    String read(Callable<String> fetch) throws Exception {
        FutureTask<String> request;
        long expires;
        synchronized (this) {
            long now = clock.getAsLong();
            if (current == null || (current.isDone() && now >= deadline)) {
                current = new FutureTask<>(fetch);
                deadline = now + 5_000;
            }
            request = current;
            expires = deadline;
        }
        request.run(); // FutureTask runs the fetch exactly once, outside the lock.
        try {
            String body = request.get();
            if (clock.getAsLong() >= expires) throw new IOException("Price expired. Please retry.");
            return body;
        } catch (ExecutionException failed) {
            synchronized (this) { if (current == request) current = null; }
            if (failed.getCause() instanceof Exception) throw (Exception) failed.getCause();
            throw new IOException("Price request failed", failed.getCause());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("Price request interrupted", interrupted);
        }
    }
}
