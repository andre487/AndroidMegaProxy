package net.megaproxy487.vpn

import android.app.Application
import android.provider.Settings
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26], application = Application::class)
class LegacyAlwaysOnTrackerTest {
    @Test fun refreshPreservesSystemStartUntilProviderSettingBecomesVisible() {
        val context = RuntimeEnvironment.getApplication()
        val resolver = context.contentResolver
        val tracker = LegacyAlwaysOnTracker()
        assertFalse(tracker.refresh(context, systemStart = false).enabled)
        assertTrue(tracker.refresh(context, systemStart = true).enabled)
        assertTrue(tracker.refresh(context, systemStart = false).enabled)
        Settings.Secure.putString(resolver, "always_on_vpn_app", context.packageName)
        assertTrue(tracker.refresh(context, systemStart = false).enabled)
        Settings.Secure.putString(resolver, "always_on_vpn_app", null)
        assertFalse(tracker.refresh(context, systemStart = false).enabled)
        Settings.Secure.putString(resolver, "always_on_vpn_app", "other.vpn")
        assertFalse(tracker.refresh(context, systemStart = false).enabled)
    }
}
