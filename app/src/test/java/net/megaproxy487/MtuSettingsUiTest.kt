package net.megaproxy487

import androidx.compose.ui.test.*
import net.megaproxy487.data.ConfigWrites
import net.megaproxy487.data.ConfigStore
import org.junit.Assert.assertEquals
import org.junit.Test

class MtuSettingsUiTest : MainUiTestBase() {
    @Test fun splitTunnelSaveKeepsFailedMtuEditAvailableForRetry() {
        val showMtu = androidx.compose.runtime.mutableStateOf(true)
        content {
            if (showMtu.value) MtuSettingsScreen(activity) {} else SplitTunnelScreen(activity) {}
        }
        node(R.string.mtu_1400).assertIsSelected()
        val prefs = activity.getSharedPreferences("proxy_config", android.content.Context.MODE_PRIVATE)
        val key = "global_connection_settings_v1"
        val original = prefs.getString(key, null)
        prefs.edit().putString(key, "{broken").commit()
        node(R.string.mtu_1280).performClick()
        compose.waitUntil(10_000) { ConfigWrites.status.value.failed }
        prefs.edit().putString(key, original).commit()
        compose.runOnIdle { showMtu.value = false }
        node(R.string.selected_apps_routing_description).performClick()
        compose.waitForIdle()
        compose.waitUntil(10_000) { ConfigWrites.status.value.pending == 0 }
        assertEquals(true, ConfigWrites.status.value.failed)
        ConfigWrites.retry()
        saved()
        assertEquals(1280, store.globalConnectionSettings().mtu)
        assertEquals(false, store.globalConnectionSettings().routeAllApps)
    }

    @Test fun presetsAndValidatedCustomValuePersistWithoutChangingRouting() {
        content { MtuSettingsScreen(activity) {} }
        node(R.string.mtu_1400).assertIsSelected()
        for ((label, mtu) in listOf(R.string.mtu_1280 to 1280, R.string.mtu_1500 to 1500, R.string.mtu_1400 to 1400)) {
            node(label).performClick()
            saved()
            assertEquals(mtu, ConfigStore(activity).globalConnectionSettings().mtu)
        }
        node(R.string.mtu_custom).performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("1279")
        node(R.string.apply_new_settings).assertIsNotEnabled()
        saved()
        assertEquals(1400, store.globalConnectionSettings().mtu)
        compose.onNode(hasSetTextAction()).performTextReplacement("65536")
        node(R.string.apply_new_settings).assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextReplacement("1420")
        compose.onNode(hasSetTextAction()).performTextReplacement("9".repeat(4096))
        node(R.string.apply_new_settings).performClick()
        saved()
        assertEquals(1420, ConfigStore(activity).effectiveConnectionProfile().config.mtu)
        assertEquals(true, store.globalConnectionSettings().routeAllApps)
    }
}
