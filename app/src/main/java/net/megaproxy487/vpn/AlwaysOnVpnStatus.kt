package net.megaproxy487.vpn

import android.content.Context
import android.provider.Settings
import androidx.lifecycle.repeatOnLifecycle

data class AlwaysOnVpnStatus(
    val enabled: Boolean,
    val lockdown: Boolean,
    val configuredPackage: String?,
)

val AlwaysOnVpnStatus.hasOtherProvider: Boolean
    get() = configuredPackage != null && !enabled

internal class LegacyAlwaysOnTracker {
    private var inferredFromStart = false

    fun refresh(context: Context, systemStart: Boolean): AlwaysOnVpnStatus {
        val status = readAlwaysOnVpnStatus(context, systemStart || inferredFromStart)
        // When Android exposes the provider, clearing that setting must disable Always-on.
        inferredFromStart = status.configuredPackage == null && status.enabled
        return status
    }
}

fun readAlwaysOnVpnStatus(context: Context): AlwaysOnVpnStatus =
    readAlwaysOnVpnStatus(context, ProxyVpnService.isAlwaysOnMode)

private fun readAlwaysOnVpnStatus(context: Context, fallbackEnabled: Boolean): AlwaysOnVpnStatus {
    val configuredPackage = runCatching {
        Settings.Secure.getString(context.contentResolver, "always_on_vpn_app")
            ?.takeIf(String::isNotBlank)
    }.getOrNull()
    val enabled = configuredPackage?.let { it == context.packageName }
        ?: fallbackEnabled
    val lockdown = enabled && runCatching {
        Settings.Secure.getInt(context.contentResolver, "always_on_vpn_lockdown", 0) == 1
    }.getOrDefault(ProxyVpnService.isLockdownMode)
    return AlwaysOnVpnStatus(enabled, lockdown, configuredPackage)
}

/** Refresh on each foreground visit; composition and keystrokes never query the provider. */
@androidx.compose.runtime.Composable
fun rememberAlwaysOnVpnStatus(context: Context): AlwaysOnVpnStatus? {
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    return androidx.compose.runtime.produceState<AlwaysOnVpnStatus?>(null, context, lifecycle) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            value = kotlinx.coroutines.withContext(net.megaproxy487.data.ConfigIoDispatcher) {
                readAlwaysOnVpnStatus(context)
            }
        }
    }.value
}
