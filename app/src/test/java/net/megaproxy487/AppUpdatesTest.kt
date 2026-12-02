package net.megaproxy487

import java.io.ByteArrayInputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AppUpdatesTest {
    @Test fun installerSelectionDoesNotGuessWhenUnknown() {
        assertNull(updateSourceForInstaller(null))
        assertNull(updateSourceForInstaller(""))
        assertEquals(UpdateSource.FDROID, updateSourceForInstaller("org.example.fdroid", true))
        assertNull(updateSourceForInstaller("org.example.fdroid", null))
        assertEquals(UpdateSource.FDROID, updateSourceForInstaller("org.fdroid.fdroid"))
        assertEquals(UpdateSource.FDROID, updateSourceForInstaller("org.fdroid.fdroid.privileged"))
        for (installer in listOf("com.android.chrome", "com.android.documentsui", "org.example.other", "net.megaproxy487")) {
            assertEquals(UpdateSource.GITHUB, updateSourceForInstaller(installer))
        }
    }

    @Test fun requestsAndRedirectsStayWithinTheSelectedChannel() {
        val hosts = setOf("f-droid.org", "api.github.com", "github.com", "release-assets.githubusercontent.com",
            "nightly.link", "productionresultssa9.blob.core.windows.net", "github.com.example.com")
        for (source in UpdateSource.entries) {
            val metadataHost = if (source == UpdateSource.FDROID) "f-droid.org" else "api.github.com"
            assertEquals(setOf(metadataHost), hosts.filter { updateHostAllowed(source, false, it) }.toSet())
            val downloadHosts = when (source) {
                UpdateSource.FDROID -> emptySet()
                UpdateSource.GITHUB -> setOf("github.com", "release-assets.githubusercontent.com")
                UpdateSource.GITHUB_NIGHTLY -> setOf("nightly.link", "productionresultssa9.blob.core.windows.net")
            }
            assertEquals(downloadHosts, hosts.filter { updateHostAllowed(source, true, it) }.toSet())
        }
    }

    private fun github(tag: String = "v0.1.2"): JSONObject = JSONObject().apply {
        put("tag_name", tag); put("draft", false); put("prerelease", false)
        put("assets", JSONArray().put(JSONObject().apply {
            put("name", "mega-proxy-universal.apk"); put("state", "uploaded"); put("size", 123)
            put("digest", "sha256:" + "ab".repeat(32))
            put("browser_download_url", "https://github.com/andre487/AndroidMegaProxy/releases/download/$tag/mega-proxy-universal.apk")
        }))
    }

    @Test fun githubUsesStableUniversalAssetAndComparesVersionsNumerically() {
        assertNull(parseGithubUpdate(github().toString(), "0.1.2", "universal"))
        assertNull(parseGithubUpdate(github().toString(), "0.2.0", "universal"))
        assertTrue(newerVersion("0.10.0", "0.9.9"))
        val update = parseGithubUpdate(github().toString(), "0.1.1", "universal")!!
        assertEquals("0.1.2", update.version)
        assertEquals(UpdateSource.GITHUB, update.source)
        assertEquals(123L, update.size)
        assertEquals("ab".repeat(32), update.sha256)
    }

    @Test fun nightlyUsesExactArtifactAndRejectsExpiredMissingAndInvalidMetadata() {
        val asset = JSONObject().put("id", 142).put("name", "nightly-universal")
            .put("expired", false).put("size_in_bytes", 123).put("digest", "sha256:" + "ab".repeat(32))
        val json = JSONObject().put("artifacts", JSONArray().put(asset))
        fun parse(variant: String = "universal") = parseNightlyArtifact(json.toString(), "1.5.1-n164", variant)
        val update = parse()
        assertEquals(UpdateSource.GITHUB_NIGHTLY, update.source)
        assertEquals("https://nightly.link/andre487/AndroidMegaProxy/actions/artifacts/142.zip", update.apkUrl)
        assertEquals("ab".repeat(32), update.sha256)
        assertEquals(R.string.update_nightly_unavailable, assertThrows(UiException::class.java) { parse("x86") }.textId)
        asset.put("expired", true)
        assertThrows(UiException::class.java) { parse() }
        asset.put("expired", false).put("digest", "invalid")
        assertThrows(IllegalArgumentException::class.java) { parse() }
    }

    @Test fun corruptedDownloadIsDiscardedBeforeApkVerification() {
        val directory = java.nio.file.Files.createTempDirectory("verified-update").toFile()
        try {
            val original = "abc".toByteArray()
            val update = AppUpdate(UpdateSource.GITHUB, "1.5.2", size = original.size.toLong(),
                sha256 = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
            val error = assertThrows(UiException::class.java) {
                storeVerifiedUpdate(directory, update, "abd".byteInputStream(),
                    { _, _ -> fail("Corrupt bytes reached APK verification") }) {}
            }
            assertEquals(R.string.update_file_error, error.textId)
            assertTrue(directory.listFiles()!!.isEmpty())
            var verified = false
            val apk = storeVerifiedUpdate(directory, update, original.inputStream(), { file, version ->
                assertArrayEquals(original, file.readBytes())
                assertEquals(update.version, version)
                verified = true
            }) {}
            assertTrue(verified)
            assertArrayEquals(original, apk.readBytes())
        } finally { directory.deleteRecursively() }
    }

    @Test fun nightlyArchiveContainsOnlyTheExpectedApk() {
        val directory = java.nio.file.Files.createTempDirectory("nightly").toFile()
        try {
            val archive = directory.resolve("artifact.zip")
            val apk = directory.resolve("result.apk")
            fun write(vararg names: String) {
                java.util.zip.ZipOutputStream(archive.outputStream()).use { zip ->
                    for (name in names) {
                        zip.putNextEntry(java.util.zip.ZipEntry(name))
                        zip.write(byteArrayOf(1, 2, 3))
                        zip.closeEntry()
                    }
                }
            }
            val expected = "mega-proxy-universal.apk"
            write(expected)
            unpackNightly(archive, apk, "universal") {}
            assertArrayEquals(byteArrayOf(1, 2, 3), apk.readBytes())
            for (entries in listOf(arrayOf("../$expected"), arrayOf(expected, "other.apk"), arrayOf("mega-proxy-x86.apk"))) {
                write(*entries)
                assertThrows(IllegalArgumentException::class.java) { unpackNightly(archive, apk, "universal") {} }
            }
        } finally { directory.deleteRecursively() }
    }

    @Test fun changelogIsScopedToTheAnnouncedVersionOrIndexCommit() {
        val root = "https://github.com/andre487/AndroidMegaProxy"
        for (source in listOf(UpdateSource.FDROID, UpdateSource.GITHUB)) {
            assertEquals("$root/releases/tag/v1.5.2", AppUpdate(source, "1.5.2").changelogUrl)
            assertNull(AppUpdate(source, "../latest").changelogUrl)
        }
        val old = AppUpdate(UpdateSource.GITHUB_NIGHTLY, "1.5.2-n42")
        assertNull(old.changelogUrl)
        assertNull(old.copy(nightlyIndexSha = "main").changelogUrl)
        val sha = "b".repeat(40)
        assertEquals("$root/blob/$sha/CHANGELOG.md", old.copy(nightlyIndexSha = sha).changelogUrl)
    }

    @Test fun stableAndNightlyVersionsRemainOrdered() {
        assertTrue(newerVersion("1.5.1-n164", "1.5.1-n99"))
        assertTrue(newerVersion("1.5.1-n164", "1.5.1"))
        assertFalse(newerVersion("1.5.1-n164", "1.5.1-n164"))
        assertNull(parseGithubUpdate(github("v1.5.1").toString(), "1.5.1-n164", "universal"))
        assertNotNull(parseGithubUpdate(github("v1.5.2").toString(), "1.5.1-n164", "universal"))
    }

    @Test fun githubRejectsUnsafeOrIncompleteAssetsAndPrereleases() {
        fun reject(change: (JSONObject) -> Unit) {
            val release = github().also(change)
            assertThrows(IllegalArgumentException::class.java) { parseGithubUpdate(release.toString(), "0.1.1", "universal") }
        }
        reject { it.put("prerelease", true) }
        reject { it.put("draft", true) }
        reject { it.put("tag_name", "v0.1.2-beta") }
        reject { it.getJSONArray("assets").getJSONObject(0).put("browser_download_url", "https://evil.example/update.apk") }
        reject { it.getJSONArray("assets").getJSONObject(0).put("size", MAX_UPDATE_APK_BYTES + 1) }
        reject { it.getJSONArray("assets").getJSONObject(0).put("digest", "sha256:bad") }
        reject { it.put("assets", JSONArray()) }
        reject { val assets = it.getJSONArray("assets"); assets.put(assets.getJSONObject(0)) }
    }

    @Test fun fdroidUsesSuggestedPublishedVersionNotNewestUnstableVersion() {
        val json = """{"packageName":"net.megaproxy487","suggestedVersionCode":15000,"packages":[
            {"versionName":"0.2.0-beta","versionCode":16000},{"versionName":"0.1.2","versionCode":15000}]}"""
        assertEquals("0.1.2", parseFdroidUpdate(json, 14004)!!.version)
        assertNull(parseFdroidUpdate(json, 15000))
        assertNull(parseFdroidUpdate(json, 15004))
        assertThrows(IllegalArgumentException::class.java) { parseFdroidUpdate(json.replace("net.megaproxy487", "other"), 14000) }
        assertThrows(IllegalArgumentException::class.java) { parseFdroidUpdate(json.replace("\"suggestedVersionCode\":15000", "\"suggestedVersionCode\":17000"), 14000) }
    }

    @Test fun apkIdentityRejectsWrongPackageSignerVersionAndDowngrade() {
        fun verify(pkg: String = "net.megaproxy487", version: String = "0.1.2", code: Long = 15004,
                   signatures: Set<String> = setOf("release")) = validateUpdateIdentity(
            pkg, version, code, signatures, "net.megaproxy487", 14004, setOf("release"), "0.1.2")
        verify()
        assertThrows(IllegalArgumentException::class.java) { verify(code = 15000) }
        assertEquals(R.string.update_incompatible, assertThrows(UiException::class.java) { verify(pkg = "other") }.textId)
        assertThrows(IllegalArgumentException::class.java) { verify(version = "0.1.1") }
        assertThrows(IllegalArgumentException::class.java) { verify(code = 14000) }
        assertThrows(IllegalArgumentException::class.java) { verify(code = 14004) }
        assertEquals(R.string.update_signature_error, assertThrows(UiException::class.java) { verify(signatures = setOf("debug")) }.textId)
        assertEquals(R.string.update_file_error, assertThrows(UiException::class.java) { verify(signatures = emptySet()) }.textId)
        assertThrows(IllegalArgumentException::class.java) { verify(signatures = setOf("release", "other")) }
    }

    @Test fun githubPreservesEveryApkVariantAndRejectsMissingVariant() {
        for (variant in listOf("universal", "arm64-v8a", "armeabi-v7a", "x86", "x86_64")) {
            val release = github().toString().replace("mega-proxy-universal.apk", "mega-proxy-$variant.apk")
            assertTrue(parseGithubUpdate(release, "0.1.1", variant)!!.apkUrl!!.endsWith("mega-proxy-$variant.apk"))
        }
        assertThrows(IllegalArgumentException::class.java) { parseGithubUpdate(github().toString(), "0.1.1", "arm64-v8a") }
        assertThrows(IllegalArgumentException::class.java) { parseGithubUpdate(github().toString(), "0.1.1", "unknown") }
    }

    @Test fun ignoredUpdateWaitsAWeekAndSkippedVersionStaysSkipped() {
        val time = 1_000_000L
        assertTrue(shouldNotifyUpdate("GITHUB:2", null, null, 0, time))
        assertFalse(shouldNotifyUpdate("GITHUB:2", null, "GITHUB:2", time, time + UPDATE_REMINDER_INTERVAL - 1))
        assertTrue(shouldNotifyUpdate("GITHUB:2", null, "GITHUB:2", time, time + UPDATE_REMINDER_INTERVAL))
        assertFalse(shouldNotifyUpdate("GITHUB:2", "GITHUB:2", "GITHUB:2", time, time + UPDATE_REMINDER_INTERVAL * 2))
        assertTrue(shouldNotifyUpdate("GITHUB:3", "GITHUB:2", "GITHUB:2", time, time + 1))
        assertTrue(shouldNotifyUpdate("FDROID:2", "GITHUB:2", "GITHUB:2", time, time + 1))
        assertFalse(shouldNotifyUpdate("GITHUB:2", null, "GITHUB:2", time, time - 1))
    }

    @Test fun oversizedMetadataIsRejectedBeforeParsing() {
        assertArrayEquals(byteArrayOf(1, 2), readUpdateMetadata(ByteArrayInputStream(byteArrayOf(1, 2))))
        assertThrows(IllegalArgumentException::class.java) { readUpdateMetadata(ByteArrayInputStream(ByteArray(1024 * 1024 + 1))) }
    }
    @Test fun updateCacheKeepsCurrentAndPreviousApkAndRemovesAbandonedParts() {
        val directory = java.nio.file.Files.createTempDirectory("update-cache").toFile()
        try {
            fun file(name: String, modified: Long) = java.io.File(directory, name).apply {
                writeText("fixture")
                check(setLastModified(modified))
            }
            val current = file("current.apk", 1)
            val previous = file("previous.apk", 300)
            val obsolete = file("obsolete.apk", 200)
            val active = file("active.part", 400)
            val abandoned = file("abandoned.part", 1)
            val unrelated = file("metadata.json", 1)
            pruneUpdateCache(directory, current, 2L * 24 * 60 * 60 * 1000 + 200)
            assertTrue(current.exists())
            assertTrue(previous.exists())
            assertFalse(obsolete.exists())
            assertTrue(active.exists())
            assertFalse(abandoned.exists())
            assertTrue(unrelated.exists())
        } finally { directory.deleteRecursively() }
    }

}
