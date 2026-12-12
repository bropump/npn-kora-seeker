package com.neiropay.seeker;

import android.content.Context;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.SystemClock;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.concurrent.TimeUnit;

/** One authenticated Redis child per operator service. No network listener. */
final class OperatorRedis implements AutoCloseable {
    private final File executable, data, socket;
    private final String base, secret;
    private volatile Process child;
    private volatile boolean closed;
    private Thread monitor;

    private OperatorRedis(Context context) throws IOException {
        executable = new File(context.getApplicationInfo().nativeLibraryDir, "libnpn_redis.so");
        data = new File(context.getNoBackupFilesDir(), "redis");
        if (!data.isDirectory() && !data.mkdirs()) throw new IOException("Cache directory");
        socket = new File(data, "r.sock");
        byte[] random = new byte[32];
        new SecureRandom().nextBytes(random);
        secret = android.util.Base64.encodeToString(random, android.util.Base64.URL_SAFE
                | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING);
        try (InputStream in = context.getAssets().open("kora-redis.conf")) {
            base = new String(in.readAllBytes(), StandardCharsets.UTF_8)
                    .replace("dir /data", "dir .")
                    .replace("bind 0.0.0.0", "bind 127.0.0.1");
        }
    }

    static OperatorRedis start(Context context, Runnable unavailable) {
        try {
            OperatorRedis cache = new OperatorRedis(context);
            try {
                cache.launch();
                cache.monitor = new Thread(() -> cache.supervise(unavailable), "npn-redis");
                cache.monitor.setDaemon(true);
                cache.monitor.start();
                return cache;
            } catch (Exception failure) {
                cache.close();
                throw failure;
            }
        } catch (Exception failure) {
            throw new IllegalStateException("Could not start the private Redis cache. Check device storage and restart NPN.");
        }
    }

    String endpoint() {
        return "redis+unix://" + socket.getAbsolutePath() + "?pass=" + secret;
    }

    private synchronized void launch() throws IOException {
        if (closed) throw new IOException("Stopped");
        ProcessBuilder builder = new ProcessBuilder(executable.getAbsolutePath(), "-",
                "--port", "0", "--unixsocket", socket.getAbsolutePath(), "--unixsocketperm", "600",
                "--set-proc-title", "no", "--crash-memcheck-enabled", "no");
        builder.directory(data);
        builder.environment().clear();
        builder.redirectErrorStream(true);
        builder.redirectOutput(new File("/dev/null"));
        Process p = builder.start();
        child = p;
        try {
            try (OutputStream out = p.getOutputStream()) {
                out.write((base + "\nrequirepass " + secret + "\n").getBytes(StandardCharsets.UTF_8));
            }
            long deadline = SystemClock.elapsedRealtime() + 8000;
            while (!closed && p.isAlive() && SystemClock.elapsedRealtime() < deadline) {
                if (socket.exists() && ready()) return;
                SystemClock.sleep(40);
            }
            throw new IOException("Cache unavailable");
        } catch (IOException failure) {
            terminate(p);
            throw failure;
        }
    }

    private boolean ready() {
        try (LocalSocket client = new LocalSocket()) {
            client.connect(new LocalSocketAddress(socket.getAbsolutePath(), LocalSocketAddress.Namespace.FILESYSTEM));
            client.setSoTimeout(500);
            client.getOutputStream().write(("AUTH " + secret + "\r\nPING\r\n").getBytes(StandardCharsets.US_ASCII));
            BufferedReader reader = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.US_ASCII));
            return "+OK".equals(reader.readLine()) && "+PONG".equals(reader.readLine());
        } catch (IOException ignored) { return false; }
    }

    private void supervise(Runnable unavailable) {
        int failures = 0;
        long started = SystemClock.elapsedRealtime();
        while (!closed) {
            try {
                child.waitFor();
                if (closed) return;
                if (SystemClock.elapsedRealtime() - started > 60_000) failures = 0;
                if (++failures > 3) { unavailable.run(); return; }
                Thread.sleep(250L << failures);
                started = SystemClock.elapsedRealtime();
                launch();
            } catch (InterruptedException stopped) {
                return;
            } catch (IOException failed) {
                // waitFor on the previous, exited child returns immediately. Retry with backoff.
            }
        }
    }

    private static void terminate(Process p) {
        if (p == null || !p.isAlive()) return;
        // The Stop action interrupts this worker. Give Redis a bounded window
        // to save its last snapshot before restoring the interrupt.
        boolean interrupted = Thread.interrupted();
        p.destroy();
        try {
            if (!p.waitFor(1200, TimeUnit.MILLISECONDS)) p.destroyForcibly();
        } catch (InterruptedException stopped) {
            p.destroyForcibly();
            interrupted = true;
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    @Override public void close() {
        closed = true;
        if (monitor != null) monitor.interrupt();
        synchronized (this) { terminate(child); }
    }
}
