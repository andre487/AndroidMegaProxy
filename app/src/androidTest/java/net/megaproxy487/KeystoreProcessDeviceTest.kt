package net.megaproxy487

import android.os.Process
import android.util.Base64
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.uiautomator.By
import androidx.test.ext.junit.runners.AndroidJUnit4
import net.megaproxy487.model.KeyPassphrase
import net.megaproxy487.model.ProxyType
import net.megaproxy487.model.SshAuthMode
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore

@RunWith(AndroidJUnit4::class)
class KeystoreProcessDeviceTest : DeviceTestBase() {
    private fun clickAppButton(id: Int) {
        val label = text(id)
        // Only the active window owns input when the passphrase dialog overlays Connect.
        await("Missing enabled button: $label") {
            val root = instrumentation.uiAutomation.rootInActiveWindow ?: return@await false
            if (root.packageName != context.packageName) return@await false
            fun clickLabel(node: AccessibilityNodeInfo): Boolean {
                if (!node.isEnabled) return false
                if (node.isVisibleToUser && node.text?.toString() == label) {
                    val button = generateSequence(node) { it.parent }.firstOrNull { it.isClickable }
                    return button?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
                }
                return (0 until node.childCount).any { node.getChild(it)?.let(::clickLabel) == true }
            }
            clickLabel(root)
        }
    }

    @Test fun credentialsSurviveProcessRestart() {
        val privateKey = Base64.decode(argument("sshKey"), Base64.NO_WRAP).toString(Charsets.UTF_8)
        val phrase = argument("sshKeyPassphrase")
        val marker = File(context.filesDir, "device-test-process")
        if (argument("phase") == "seed") {
            io {
                store.saveProfile(store.activeProfile().let { it.copy(config = it.config.copy(
                    type = ProxyType.SSH, port = argument("sshPort").toInt(), username = "proxy",
                    password = argument("sshPassword"), privateKey = privateKey,
                    privateKeyPassphrase = KeyPassphrase(phrase, remember = true),
                    jumpPrivateKey = privateKey, jumpPrivateKeyPassphrase = KeyPassphrase(phrase),
                    trustedHostKey = argument("sshFingerprint"), allowInvalidProxyCertificate = false,
                )) })
                store.saveGlobalConnectionSettings(store.globalConnectionSettings().copy(sshAuthMode = SshAuthMode.KEY_ONLY))
            }
            saved()
            assertTrue("Session-only phrase unavailable in same process", store.activeProfile().config.jumpPrivateKeyPassphrase.value == phrase)
            val preferences = File(context.applicationInfo.dataDir, "shared_prefs/proxy_config.xml").readText()
            assertFalse("Plaintext password on disk", preferences.contains(argument("sshPassword")))
            assertFalse("Plaintext key passphrase on disk", preferences.contains(phrase))
            assertFalse("Plaintext key on disk", preferences.contains("BEGIN OPENSSH PRIVATE KEY"))
            assertTrue(KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                .containsAlias("megaproxy.proxy.credentials.v1"))
            marker.writeText(Process.myPid().toString())
        } else {
            assertEquals("verify", argument("phase"))
            assertNotEquals("Activity recreation is insufficient: require a fresh process", marker.readText(), Process.myPid().toString())
            val config = store.activeProfile().config
            // Avoid printing disposable private key material in assertion failures.
            assertTrue("Password did not survive process restart", config.password == argument("sshPassword"))
            assertTrue("SSH key did not survive process restart", config.privateKey == privateKey)
            assertTrue("Remembered key passphrase unavailable", config.privateKeyPassphrase.value == phrase)
            assertTrue("Session-only passphrase survived process restart", config.jumpPrivateKeyPassphrase.value.isEmpty())
            assertEquals(argument("sshFingerprint"), config.trustedHostKey)
            directOriginUnavailable()
            io { store.saveGlobalConnectionSettings(store.globalConnectionSettings().copy(sshAuthMode = SshAuthMode.PASSWORD_ONLY)) }
            connect { clickAppButton(R.string.connect) }
            roundTrip() // No key fallback: the recovered password must authenticate.
            clickAppButton(R.string.disconnect)
            stopped()
            io { store.saveGlobalConnectionSettings(store.globalConnectionSettings().copy(sshAuthMode = SshAuthMode.KEY_ONLY)) }
            connect { clickAppButton(R.string.connect) }
            roundTrip() // No password fallback: the recovered key must authenticate.
            clickAppButton(R.string.disconnect)
            stopped()
            io {
                val profile = store.activeProfile()
                store.saveProfile(profile.copy(config = profile.config.copy(privateKeyPassphrase = KeyPassphrase())))
            }
            scenario.recreate()
            clickAppButton(R.string.connect)
            clickAppButton(R.string.cancel)
            stopped()
            clickAppButton(R.string.connect)
            val input = By.clazz("android.widget.EditText").pkg(context.packageName)
            appNode(input).text = "incorrect"
            clickAppButton(R.string.connect)
            appNode(By.text(text(R.string.ssh_unlock_failed)))
            assertFalse(store.isConnectionDesired())
            appNode(input).text = phrase
            connect { clickAppButton(R.string.connect) }
            roundTrip()
            assertTrue(store.activeProfile().config.privateKeyPassphrase == KeyPassphrase(phrase))
            marker.delete()
        }
    }
}
