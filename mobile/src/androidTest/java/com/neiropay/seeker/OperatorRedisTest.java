package com.neiropay.seeker;

import android.content.Context;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class OperatorRedisTest {
    private final Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private String template(String name) throws Exception {
        try (InputStream input = app.getAssets().open(name)) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private String query(OperatorRedis server, String command, boolean authenticate) throws Exception {
        try (LocalSocket client = new LocalSocket()) {
            File socket = new File(app.getNoBackupFilesDir(), "redis/r.sock");
            client.connect(new LocalSocketAddress(socket.getAbsolutePath(), LocalSocketAddress.Namespace.FILESYSTEM));
            client.setSoTimeout(2000);
            String login = authenticate ? "AUTH " + server.endpoint().split("pass=")[1] + "\r\n" : "";
            client.getOutputStream().write(login.getBytes(StandardCharsets.US_ASCII));
            BufferedReader reader = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.US_ASCII));
            if (authenticate) assertEquals("+OK", reader.readLine());
            client.getOutputStream().write((command + "\r\n").getBytes(StandardCharsets.US_ASCII));
            String result = reader.readLine();
            if (result != null && result.startsWith("$") && !result.equals("$-1")) return reader.readLine();
            return result;
        }
    }

    @Test public void existingAndNewOperatorsUseAuthenticatedCache() throws Exception {
        AtomicBoolean failed = new AtomicBoolean();
        String policy = template("priced.toml");
        assertTrue(policy.contains("[kora.cache]\nenabled = true"));
        String old = policy.replace("[kora.cache]\nenabled = true", "[kora.cache]\nenabled = false");
        String missing = policy.substring(0,policy.indexOf("[kora.cache]")) + policy.substring(policy.indexOf("[kora.enabled_methods]"));
        String edited = old.replace("account_ttl = 60", "account_ttl = 41 # custom");
        String migrated = Engine.managedCachePolicy(edited);
        assertEquals(edited.replace("[kora.cache]\nenabled = false", "[kora.cache]\nenabled = true"), migrated);
        assertEquals(migrated, Engine.managedCachePolicy(migrated));
        assertTrue(Engine.managedCachePolicy(missing).contains("[kora.cache]\nenabled = true"));
        assertEquals("[unclosed", Engine.managedCachePolicy("[unclosed"));
        String oldEndpoint;
        try (OperatorRedis cache = OperatorRedis.start(app, () -> failed.set(true))) {
            oldEndpoint = cache.endpoint();
            assertTrue(query(cache,"PING",false).startsWith("-NOAUTH"));
            assertEquals("+PONG",query(cache,"PING",true));
            assertTrue(Engine.checkCache(policy, oldEndpoint));
            assertTrue(Engine.checkCache(old, oldEndpoint));
            assertTrue(Engine.checkCache(missing, oldEndpoint));
            assertTrue(Engine.checkCache(template("bunny.toml"), oldEndpoint));
            assertFalse(Engine.checkCache(policy, oldEndpoint+"bad"));
            assertEquals("+OK",query(cache,"SET npn:smoke probe EX 60",true));
            assertEquals("+OK",query(cache,"SAVE",true));
        }
        try (OperatorRedis cache = OperatorRedis.start(app, () -> failed.set(true))) {
            assertFalse(Engine.checkCache(policy,oldEndpoint));
            assertTrue(Engine.checkCache(policy,cache.endpoint()));
            assertEquals("probe",query(cache,"GET npn:smoke",true));
            assertEquals(":1",query(cache,"DEL npn:smoke",true));
            query(cache,"SHUTDOWN NOSAVE",true);
            long end = android.os.SystemClock.elapsedRealtime()+8000;
            boolean recovered = false;
            while (!recovered && android.os.SystemClock.elapsedRealtime()<end) {
                Thread.sleep(100);
                recovered = Engine.checkCache(policy,cache.endpoint());
            }
            assertTrue(recovered);
        }
        assertFalse(failed.get());
    }
}
