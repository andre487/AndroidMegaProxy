package net.megaproxy487

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import net.megaproxy487.data.boundedJsonObject

internal enum class UpdateSource(val label: Int) {
    FDROID(R.string.update_fdroid), GITHUB(R.string.update_github), GITHUB_NIGHTLY(R.string.update_nightly_channel);

    companion object {
        fun fromStored(value: String?): UpdateSource? =
            entries.firstOrNull { it.name == value }
    }
}

internal fun updateSourceForInstaller(installer: String?, handlesFdroidRepos: Boolean? = false): UpdateSource? = when {
    installer.isNullOrBlank() -> null
    installer == "org.fdroid.fdroid" || installer == "org.fdroid.fdroid.privileged" -> UpdateSource.FDROID
    handlesFdroidRepos == null -> null
    handlesFdroidRepos -> UpdateSource.FDROID
    else -> UpdateSource.GITHUB
}

internal data class AppUpdate(
    val source: UpdateSource,
    val version: String,
    val apkUrl: String? = null,
    val sha256: String? = null,
    val size: Long = 0,
    val nightlyIndexSha: String? = null,
) {
    val changelogUrl: String?
        get() = when (source) {
            UpdateSource.GITHUB_NIGHTLY -> nightlyIndexSha?.takeIf { it.matches(COMMIT_SHA) }
                ?.let { "$REPOSITORY_URL/blob/$it/CHANGELOG.md" }
            else -> version.takeIf { it.matches(STABLE_VERSION) }?.let { "$REPOSITORY_URL/releases/tag/v$it" }
        }
}

private const val REPOSITORY_URL = "https://github.com/andre487/AndroidMegaProxy"
private val STABLE_VERSION = Regex("[0-9]+\\.[0-9]+\\.[0-9]+")
private val COMMIT_SHA = Regex("[a-f0-9]{40}")

internal const val FDROID_APP_URL = "https://f-droid.org/packages/net.megaproxy487/"
internal const val GITHUB_RELEASES_API = "https://api.github.com/repos/andre487/AndroidMegaProxy/releases/latest"
internal const val FDROID_UPDATE_API = "https://f-droid.org/api/v1/packages/net.megaproxy487"
private const val GITHUB_API = "https://api.github.com/repos/andre487/AndroidMegaProxy"
private const val RELEASE_DOWNLOAD_PREFIX = "$REPOSITORY_URL/releases/download/"
internal const val MAX_UPDATE_APK_BYTES = 200L * 1024 * 1024

private fun versionParts(version: String): List<Long> {
    val parts = version.split("-n", limit = 2)
    require(parts[0].matches(STABLE_VERSION))
    val build = parts.getOrNull(1)?.let {
        require(Regex("[1-9][0-9]*").matches(it))
        it.toLong()
    } ?: 0L
    return parts[0].split('.').map(String::toLong) + build
}

internal fun newerVersion(candidate: String, installed: String): Boolean {
    val comparison = versionParts(candidate).zip(versionParts(installed))
    return comparison.firstOrNull { (a, b) -> a != b }?.let { (a, b) -> a > b } ?: false
}

internal fun parseGithubUpdate(json: String, installedVersion: String, variant: String): AppUpdate? {
    require(variant in setOf("universal", "arm64-v8a", "armeabi-v7a", "x86", "x86_64"))
    val filename = "mega-proxy-$variant.apk"
    val release = boundedJsonObject(json)
    require(!release.getBoolean("draft") && !release.getBoolean("prerelease"))
    val tag = release.getString("tag_name")
    require(tag.startsWith("v") && tag.drop(1).matches(STABLE_VERSION))
    val version = tag.removePrefix("v")
    if (!newerVersion(version, installedVersion)) return null
    val assets = release.getJSONArray("assets")
    val matches = (0 until assets.length()).map { assets.getJSONObject(it) }
        .filter { it.getString("name") == filename }
    require(matches.size == 1)
    val asset = matches.single()
    val url = asset.getString("browser_download_url")
    require(url == "$RELEASE_DOWNLOAD_PREFIX$tag/$filename")
    require(asset.getString("state") == "uploaded")
    val digest = asset.getString("digest")
    require(Regex("sha256:[a-fA-F0-9]{64}").matches(digest))
    val size = asset.getLong("size")
    require(size in 1..MAX_UPDATE_APK_BYTES)
    return AppUpdate(UpdateSource.GITHUB, version, url, digest.removePrefix("sha256:").lowercase(), size)
}

internal fun parseNightlyArtifact(json: String, version: String, variant: String): AppUpdate {
    val artifacts = boundedJsonObject(json).getJSONArray("artifacts")
    val asset = (0 until artifacts.length()).map { artifacts.getJSONObject(it) }
        .singleOrNull { it.getString("name") == "nightly-$variant" }
    if (asset == null || asset.getBoolean("expired")) throw UiException(R.string.update_nightly_unavailable)
    val id = asset.getLong("id")
    val size = asset.getLong("size_in_bytes")
    val digest = asset.getString("digest")
    require(id > 0 && size in 1..MAX_UPDATE_APK_BYTES && digest.matches(Regex("sha256:[a-f0-9]{64}")))
    return AppUpdate(UpdateSource.GITHUB_NIGHTLY, version,
        "https://nightly.link/andre487/AndroidMegaProxy/actions/artifacts/$id.zip", digest.removePrefix("sha256:"), size)
}

internal fun unpackNightly(archive: File, apk: File, variant: String, checkActive: () -> Unit) {
    java.util.zip.ZipFile(archive).use { zip ->
        requireUi(zip.size() == 1) { UiException(R.string.update_file_error) }
        val entry = zip.entries().nextElement()
        requireUi(entry.name == "mega-proxy-$variant.apk") { UiException(R.string.update_file_error) }
        zip.getInputStream(entry).use { input ->
            copyUpdate(input, apk, entry.size, checkActive = checkActive)
        }
    }
}

private fun copyUpdate(input: InputStream, file: File, size: Long, digest: MessageDigest? = null, checkActive: () -> Unit) {
    requireUi(size in 1..MAX_UPDATE_APK_BYTES) { UiException(R.string.update_file_error) }
    file.outputStream().use { output ->
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            checkActive()
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            requireUi(total <= size) { UiException(R.string.update_file_error) }
            digest?.update(buffer, 0, count)
            output.write(buffer, 0, count)
        }
        requireUi(total == size) { UiException(R.string.update_file_error) }
    }
}

internal fun parseFdroidUpdate(json: String, installedCode: Long): AppUpdate? {
    val result = boundedJsonObject(json)
    require(result.getString("packageName") == "net.megaproxy487")
    val suggested = result.getLong("suggestedVersionCode")
    if (suggested <= installedCode) return null
    val packages = result.getJSONArray("packages")
    val candidate = (0 until packages.length()).map { packages.getJSONObject(it) }
        .firstOrNull { it.getLong("versionCode") == suggested }
    requireNotNull(candidate)
    return AppUpdate(UpdateSource.FDROID, candidate.getString("versionName"))
}

internal fun validateUpdateIdentity(
    packageName: String, version: String?, code: Long, signers: Set<String>,
    installedPackage: String, installedCode: Long, installedSigners: Set<String>, expectedVersion: String,
) {
    requireUi(packageName == installedPackage && version == expectedVersion && code > installedCode && code % 1000 == installedCode % 1000) { UiException(R.string.update_incompatible) }
    requireUi(signers.isNotEmpty()) { UiException(R.string.update_file_error) }
    requireUi(signers == installedSigners) { UiException(R.string.update_signature_error) }
}

internal class AppUpdates(private val context: Context) {
    private val preferences = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val manager = context.packageManager

    @Suppress("DEPRECATION")
    fun source(): UpdateSource? {
        val saved = preferences.getString("source", null)
        UpdateSource.fromStored(saved)?.let { return it }
        val installer = try {
            if (Build.VERSION.SDK_INT >= 30) manager.getInstallSourceInfo(context.packageName).installingPackageName
            else manager.getInstallerPackageName(context.packageName)
        } catch (_: Exception) { null }
        if (installer.isNullOrBlank()) return null
        val handlesRepos = try {
            listOf("fdroidrepo", "fdroidrepos").any { scheme ->
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse("$scheme://f-droid.org/repo"))
                    .addCategory(Intent.CATEGORY_BROWSABLE)
                    .setPackage(installer)
                manager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
                    .any { it.activityInfo?.packageName == installer }
            }
        } catch (_: Exception) { null }
        return updateSourceForInstaller(installer, handlesRepos)
    }

    fun githubChannel(): UpdateSource = if (preferences.getBoolean("github_nightly", false))
        UpdateSource.GITHUB_NIGHTLY else UpdateSource.GITHUB

    fun select(source: UpdateSource): Unit = synchronized(automaticInstallLock) {
        val changed = source != source()
        preferences.edit().putString("source", source.name).apply {
            if (source != UpdateSource.FDROID) putBoolean("github_nightly", source == UpdateSource.GITHUB_NIGHTLY)
        }.apply()
        if (changed) cancelAutomaticInstall(context)
    }

    suspend fun check(source: UpdateSource): AppUpdate? = withContext(Dispatchers.IO) {
        fun metadata(url: String, raw: Boolean = false) = request(url, source, raw = raw) { connection ->
            if (connection.responseCode == 404 || connection.responseCode == 410)
                throw UiException(if (source == UpdateSource.GITHUB_NIGHTLY) R.string.update_nightly_unavailable else R.string.update_not_published)
            if (connection.responseCode == 429 || connection.responseCode in 500..599)
                throw java.io.IOException("Update service temporarily unavailable")
            require(connection.responseCode == 200)
            connection.inputStream.use { stream ->
                String(readUpdateMetadata(stream), Charsets.UTF_8)
            }
        }
        when (source) {
            UpdateSource.FDROID -> parseFdroidUpdate(metadata(FDROID_UPDATE_API), installedCode())
            UpdateSource.GITHUB -> parseGithubUpdate(metadata(GITHUB_RELEASES_API), BuildConfig.VERSION_NAME, BuildConfig.APK_VARIANT)
            UpdateSource.GITHUB_NIGHTLY -> {
                val ref = boundedJsonObject(metadata("$GITHUB_API/git/ref/heads/published/github-nightly"))
                val indexSha = ref.getJSONObject("object").getString("sha")
                require(indexSha.matches(COMMIT_SHA))
                val index = boundedJsonObject(metadata("$GITHUB_API/contents/nightly.json?ref=$indexSha", raw = true))
                val version = index.getString("version")
                require("-n" in version)
                if (!newerVersion(version, BuildConfig.VERSION_NAME)) return@withContext null
                val run = index.getLong("run")
                require(run > 0)
                parseNightlyArtifact(metadata("$GITHUB_API/actions/runs/$run/artifacts"), version, BuildConfig.APK_VARIANT)
                    .copy(nightlyIndexSha = indexSha)
            }
        }
    }

    suspend fun download(update: AppUpdate): File = withContext(Dispatchers.IO) {
        require(update.source != UpdateSource.FDROID)
        request(requireNotNull(update.apkUrl), update.source, download = true) { connection ->
            if (update.source == UpdateSource.GITHUB_NIGHTLY && connection.responseCode in listOf(404, 410))
                throw UiException(R.string.update_nightly_unavailable)
            require(connection.responseCode == 200)
            connection.inputStream.use { input ->
                storeVerifiedUpdate(File(context.cacheDir, "updates"), update, input, ::verifyApk) { coroutineContext.ensureActive() }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun installedCode(): Long = PackageInfoCompat.getLongVersionCode(manager.getPackageInfo(context.packageName, 0))

    @Suppress("DEPRECATION")
    private fun verifyApk(file: File, version: String) {
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val archive = manager.getPackageArchiveInfo(file.absolutePath, flags) ?: throw UiException(R.string.update_file_error)
        val installed = manager.getPackageInfo(context.packageName, flags)
        validateUpdateIdentity(archive.packageName, archive.versionName, PackageInfoCompat.getLongVersionCode(archive),
            signers(archive), context.packageName, PackageInfoCompat.getLongVersionCode(installed), signers(installed), version)
    }

    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
        return signatures.orEmpty().map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).hex() }.toSet()
    }
}

internal fun storeVerifiedUpdate(
    directory: File, update: AppUpdate, input: InputStream,
    verifyApk: (File, String) -> Unit, checkActive: () -> Unit,
): File {
    directory.mkdirs()
    pruneUpdateCache(directory)
    val partial = File.createTempFile("update-", ".part", directory)
    val apk = File(directory, partial.nameWithoutExtension + ".apk")
    try {
        val digest = MessageDigest.getInstance("SHA-256")
        copyUpdate(input, partial, update.size, digest, checkActive)
        requireUi(digest.digest().hex() == update.sha256) { UiException(R.string.update_file_error) }
        if (update.source == UpdateSource.GITHUB_NIGHTLY) {
            val extracted = File.createTempFile("nightly-", ".part", directory)
            try {
                try {
                    unpackNightly(partial, extracted, BuildConfig.APK_VARIANT, checkActive)
                } catch (_: java.util.zip.ZipException) { throw UiException(R.string.update_file_error) }
                verifyApk(extracted, update.version)
                check(extracted.renameTo(apk))
            } finally { extracted.delete() }
        } else {
            verifyApk(partial, update.version)
            check(partial.renameTo(apk))
        }
        pruneUpdateCache(directory, apk)
        return apk
    } finally {
        partial.delete()
    }
}

private fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }

internal fun updateHostAllowed(source: UpdateSource, download: Boolean, host: String?): Boolean = when (source) {
    UpdateSource.FDROID -> !download && host == "f-droid.org"
    UpdateSource.GITHUB -> if (download) host == "github.com" || host == "release-assets.githubusercontent.com"
        else host == "api.github.com"
    UpdateSource.GITHUB_NIGHTLY -> if (download) host == "nightly.link" ||
        host.orEmpty().matches(Regex("productionresults[a-z0-9]+\\.blob\\.core\\.windows\\.net"))
        else host == "api.github.com"
}

private fun <T> request(url: String, source: UpdateSource, download: Boolean = false, raw: Boolean = false, read: (HttpURLConnection) -> T): T {
    var current = url
    repeat(6) {
        val uri = URI(current)
        require(uri.scheme == "https" && uri.userInfo == null && (uri.port == -1 || uri.port == 443))
        require(updateHostAllowed(source, download, uri.host))
        val connection = uri.toURL().openConnection() as HttpURLConnection
        try {
            if (raw) connection.setRequestProperty("Accept", "application/vnd.github.raw+json")
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("User-Agent", "MegaProxy-Updates")
            if (connection.responseCode in listOf(301, 302, 303, 307, 308)) {
                current = uri.resolve(requireNotNull(connection.getHeaderField("Location"))).toString()
            } else return read(connection)
        } finally { connection.disconnect() }
    }
    error("Too many redirects")
}

internal fun readUpdateMetadata(input: InputStream): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) return output.toByteArray()
        require(output.size() + count <= 1024 * 1024)
        output.write(buffer, 0, count)
    }
}

/** Keep the current APK and one predecessor for an installer still reading its URI. */
internal fun pruneUpdateCache(directory: File, current: File? = null, now: Long = System.currentTimeMillis()) {
    val files = directory.listFiles().orEmpty().filter { it.isFile }
    val apks = files.filter { it.extension == "apk" }.sortedByDescending { it.lastModified() }
    val keep = (listOfNotNull(current) + apks).distinct().take(2).toSet()
    apks.filter { it !in keep }.forEach { it.delete() }
    files.filter { it.extension == "part" && now - it.lastModified() > 2L * 24 * 60 * 60 * 1000 }
        .forEach { it.delete() }
}
