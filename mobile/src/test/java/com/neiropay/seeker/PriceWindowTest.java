package com.neiropay.seeker;

import java.io.IOException;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class PriceWindowTest {
    private final AtomicLong time = new AtomicLong();
    private final PriceWindow cache = new PriceWindow(time::get);

    @Test public void refreshFailureCannotExtendDeadline() throws Exception {
        assertEquals("first", cache.read(() -> "first"));
        time.set(4999);
        assertEquals("first", cache.read(() -> "unexpected"));
        time.set(5000);
        assertThrows(IOException.class, () -> cache.read(() -> {throw new IOException("offline");}));
        assertEquals("second", cache.read(() -> "second"));
    }

    @Test public void slowResponseIsDiscarded() throws Exception {
        assertThrows(IOException.class, () -> cache.read(() -> {time.set(5001); return "expired";}));
        assertEquals("new", cache.read(() -> "new"));
    }

    @Test public void switchingProvidersDoesNotSharePrices() throws Exception {
        assertEquals("A", cache.read(() -> "A"));
        assertEquals("B", new PriceWindow(time::get).read(() -> "B"));
    }

    @Test public void simultaneousRequestsShareOneFetch() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        ExecutorService workers = Executors.newFixedThreadPool(12);
        CyclicBarrier start = new CyclicBarrier(12);
        try {
            java.util.List<Future<String>> reads = new java.util.ArrayList<>();
            for (int i=0; i<12; ++i) reads.add(workers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return cache.read(() -> String.valueOf(calls.incrementAndGet()));
            }));
            for (Future<String> r : reads) assertEquals("1", r.get(6, TimeUnit.SECONDS));
            assertEquals(1, calls.get());
        } finally { workers.shutdownNow(); }
    }
}
