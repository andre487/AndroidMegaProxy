package net.megaproxy487.data

import net.megaproxy487.model.*
import org.junit.Assert.*
import org.junit.Test

class ProfileSecretRetentionTest {
    private fun original(type: ProxyType) = ProxyProfile("stable", "Original", 0, config = ProxyConfig(
        type = type, host = "proxy.example", port = type.defaultPort, username = "user",
        password = "saved-password", privateKey = "saved-key", jumpHost = "jump.example",
        jumpPort = type.defaultPort, sameJumpAuthentication = false, jumpUsername = "jump-user",
        jumpPassword = "saved-jump-password", jumpPrivateKey = "saved-jump-key",
    ))
    @Test fun localPassphrasesFollowOnlyIdenticalKeysOnTheSameAccount() {
        val phrase = KeyPassphrase("local", true)
        val current = original(ProxyType.SSH_JUMP).let { it.copy(config = it.config.copy(
            privateKeyPassphrase = phrase, jumpPrivateKeyPassphrase = phrase)) }
        fun resolve(config: ProxyConfig) = retainLocalProfileState(current.copy(config = config), current).config
        assertEquals(phrase, resolve(current.config).privateKeyPassphrase)
        assertEquals(phrase, resolve(current.config).jumpPrivateKeyPassphrase)
        assertEquals(KeyPassphrase(), resolve(current.config.copy(host = "other.example")).privateKeyPassphrase)
        assertEquals(KeyPassphrase(), resolve(current.config.copy(jumpPrivateKey = "")).jumpPrivateKeyPassphrase)
        assertEquals(KeyPassphrase(), resolve(current.config.copy(privateKey = "new")).privateKeyPassphrase)
    }

    @Test fun clearingCredentialsAlsoDiscardsAllTheirOpaqueCopies() {
        val incoming = original(ProxyType.SSH_JUMP).let { it.copy(config = it.config.copy(
            username = "", password = "", privateKey = "", jumpUsername = "", jumpPassword = "", jumpPrivateKey = "")) }
        val opaque = listOf("password", "privateKey", "privateKeyPassphrase", "jumpPassword", "jumpPrivateKey", "jumpPrivateKeyPassphrase")
            .associateWith { "opaque" }
        val current = incoming.copy(config = incoming.config.copy(unreadableSecrets = opaque))
        assertEquals(incoming, retainLocalProfileState(incoming, current))
    }
}
