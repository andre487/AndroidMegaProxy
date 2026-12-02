package net.megaproxy487

import androidx.compose.runtime.snapshots.Snapshot
import net.megaproxy487.vpn.VpnRuntimeState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26], application = MegaProxyApplication::class)
class ColdStartVpnStateTest {
    @Test fun firstScreenCanReadItsSnapshotAfterAlwaysOnServiceStarts() {
        RuntimeEnvironment.getApplication()
        val firstFrame = Snapshot.takeSnapshot()
        try {
            VpnRuntimeState.updateSystem(true, true, "startup")
            firstFrame.enter {
                assertFalse(VpnRuntimeState.alwaysOn.value)
                assertFalse(VpnRuntimeState.lockdown.value)
            }
            assertTrue(VpnRuntimeState.alwaysOn.value)
            assertTrue(VpnRuntimeState.lockdown.value)
        } finally {
            firstFrame.dispose()
            VpnRuntimeState.updateSystem(false, false, "")
        }
    }
}
