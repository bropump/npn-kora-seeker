package com.neiropay.seeker;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class OperatorSettingsUpgradeTest {
    @Test public void openingLegacySettingsKeepsProviderAndRelayWithoutRewritingSecrets() throws Exception {
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertTrue("Disposable package only", app.getPackageName().equals("com.neiropay.seeker.walletqa.uicheck"));
        SharedPreferences prefs = app.getSharedPreferences("settings", 0);
        String rpc = "https://provider.example/mainnet?key=fixture";
        String relay = "https://relay.example";
        JSONObject old = new JSONObject().put("rpc",rpc).put("relayChoice","Custom").put("relay",relay)
            .put(OperatorService.CUSTOM_RELAY,relay).put("peer","fixture").put("advanced","# fixture");
        SettingsVault.save(prefs,old);
        String encrypted = prefs.getString("protectedSettings",null);
        Object[] expected = {rpc,relay,"Custom","fixture","# fixture"};
        JSONObject opened = SettingsVault.loadOperator(app);
        assertArrayEquals(expected,new Object[]{opened.getString("rpc"),opened.getString("relay"),opened.getString("relayChoice"),
            opened.getString("peer"),opened.getString("advanced")});
        assertEquals(encrypted,prefs.getString("protectedSettings",null));
        prefs.edit().putString("protectedSettings","damaged-test-data").commit();
        assertThrows(Exception.class, () -> SettingsVault.loadOperator(app));
        assertEquals("damaged-test-data",prefs.getString("protectedSettings",null));
        prefs.edit().remove("protectedSettings").commit();
    }
}
