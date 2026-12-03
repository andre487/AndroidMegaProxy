package net.megaproxy487

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.megaproxy487.data.*
import net.megaproxy487.model.ProxyProfile
import net.megaproxy487.vpn.PersistentDiagnosticLog
import net.megaproxy487.vpn.ProxyVpnService
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.util.Base64
import java.util.UUID
import java.util.zip.GZIPInputStream

internal const val SUBSCRIPTION_JOB_ID = 48703
internal const val SUBSCRIPTION_CLIENT_ID = "android"

internal fun subscriptionDelay(state: ConfigSubscriptionState, now: Long): Long =
    if (state.lastAttempt == 0L) 0 else
        (state.lastAttempt.coerceAtMost(now) + state.settings.intervalMinutes * 60_000L - now).coerceAtLeast(0)

/** Full downloads, no conditional cache, redirects, retries, cookies or interactive authentication. */
internal suspend fun downloadConfiguration(
    settings: ConfigSubscription, url: String,
    open: (URI) -> HttpURLConnection = { it.toURL().openConnection(java.net.Proxy.NO_PROXY) as HttpURLConnection },
    timeoutMillis: Long = 45_000,
): String {
    settings.validate()
    require(url in listOf(settings.url) + settings.fallbackUrls)
    return withTimeoutOrNull(timeoutMillis) {
        val connection = open(URI(url))
        coroutineScope {
            val request = async(Dispatchers.IO) {
                val job = coroutineContext
                try {
                    readSubscription(connection, settings) { job.ensureActive() }
                } catch (error: Exception) {
                    job.ensureActive()
                    throw error
                }
            }
            try {
                request.await()
            } finally {
                // A coroutine deadline alone cannot interrupt responseCode or a gzip header read.
                withContext(NonCancellable + Dispatchers.IO) { connection.disconnect() }
            }
        }
    } ?: throw java.net.SocketTimeoutException("Subscription request timed out")
}

private fun readSubscription(connection: HttpURLConnection, settings: ConfigSubscription, checkActive: () -> Unit): String {
    connection.requestMethod = "GET"
    connection.connectTimeout = 15_000
    connection.readTimeout = 15_000
    connection.instanceFollowRedirects = false
    connection.useCaches = false
    connection.setRequestProperty("X-MegaProxy-Client", SUBSCRIPTION_CLIENT_ID)
    connection.setRequestProperty("X-MegaProxy-Version", BuildConfig.VERSION_NAME)
    connection.setRequestProperty("Accept-Encoding", "gzip")
    connection.setRequestProperty("Cookie", "")
    if (settings.username != null || settings.password != null) connection.setRequestProperty("Authorization",
        "Basic " + Base64.getEncoder().encodeToString("${settings.username.orEmpty()}:${settings.password.orEmpty()}".toByteArray(Charsets.UTF_8)))
    checkActive()
    require(connection.responseCode == 200)
    return connection.inputStream.use { raw ->
        val stream = when (connection.contentEncoding?.lowercase()) {
            null, "", "identity" -> raw
            "gzip" -> GZIPInputStream(raw)
            else -> throw java.io.IOException("Unsupported content encoding")
        }
        stream.readConfigText(checkActive)
    }
}

internal fun parseSubscriptionSnapshot(text: String, previous: List<ProxyProfile>): PortableConfiguration {
    // Trusted snapshots may replace source URLs. Local auth and scheduling survive at commit time.
    val root = if (text.firstOrNull { !it.isWhitespace() } == '{') boundedJsonObject(text) else null
    if (root != null && ConfigTransfer.isSupportedSchema(root.optString("schema"))) {
        val value = ConfigTransfer.importJson(root, acceptSubscription = true)
        if (root.optInt("version") >= 8) validateSubscriptionConfiguration(root)
        val ids = value.profiles.map(ProxyProfile::id).toSet() + value.unsupportedProfileIds
        for (key in listOf("activeProfileId", "alwaysOnProfileId")) {
            val owner = if (key == "alwaysOnProfileId") root.androidSection()?.takeIf { it.has(key) } ?: root else root
            if (owner.has(key) && !owner.isNull(key)) require(owner.get(key) is String && owner.getString(key) in ids)
        }
        root.optJSONObject("failover")?.optJSONArray("profileIds")?.let { array ->
            require((0 until array.length()).all { array.get(it) is String && array.getString(it) in ids })
        }
        return value
    }
    val list = if (root == null) parseTextProxyList(text).value else FoxyProxyParser.decode(root)
    val used = mutableSetOf<String>()
    fun endpoint(profile: ProxyProfile) = Triple(profile.config.type, profile.config.host.lowercase(), profile.config.port)
    val provisional = list.proxies.map { source -> ProxyProfile(
        UUID.randomUUID().toString(), source.name, 0, source.countryCode, source.config) }
    val nameCounts = provisional.groupingBy { it.name }.eachCount()
    val endpointCounts = provisional.groupingBy(::endpoint).eachCount()
    val previousNames = previous.groupBy { it.name }
    val previousEndpoints = previous.groupBy(::endpoint)
    val profiles = provisional.map { source ->
        val key = endpoint(source)
        val byName = if (source.name.isNotBlank() && nameCounts[source.name] == 1)
            previousNames[source.name]?.singleOrNull() else null
        val byEndpoint = if (endpointCounts[key] == 1) previousEndpoints[key]?.singleOrNull() else null
        val match = byName ?: byEndpoint
        val reusable = match?.takeIf { used.add(it.id) }
        if (reusable == null) source.also { used.add(it.id) } else reusable.copy(
            name = source.name.ifBlank { reusable.name },
            countryCode = source.countryCode.ifBlank { reusable.countryCode },
            config = reusable.config.copy(type = source.config.type, host = source.config.host,
                port = source.config.port, username = source.config.username, password = source.config.password),
        )
    }
    return PortableConfiguration(profiles, null, null, skippedProfiles = list.skippedNonHttps,
        secretPresence = profiles.associate { it.id to ProfileSecretPresence(password = it.config.password.isNotEmpty()) })
}

/** Application scope keeps manual transfers alive across navigation and configuration changes. */
internal object ConfigSubscriptions {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutex = Mutex()
    private val mutableBusy = MutableStateFlow(false)
    val busy = mutableBusy.asStateFlow()
    private val mutableRevision = MutableStateFlow(0)
    val revision = mutableRevision.asStateFlow()
    private val mutableError = MutableStateFlow(false)
    val error = mutableError.asStateFlow()

    fun configure(context: Context, settings: ConfigSubscription?) {
        val application = context.applicationContext
        scope.launch {
            mutableError.value = false
            try { withContext(ConfigIoDispatcher) { ConfigStore(application).saveSubscription(settings) } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { mutableError.value = true }
            finally { mutableRevision.value++ }
        }
    }

    fun refresh(context: Context) {
        val application = context.applicationContext
        if (mutableBusy.value) return
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            mutableError.value = false
            try { refreshNow(application, manual = true) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { mutableError.value = true; mutableRevision.value++ }
        }
    }

    fun schedule(context: Context) {
        val application = context.applicationContext
        scope.launch(ConfigIoDispatcher) { runBackgroundSetup("subscription_job") { scheduleNow(application) } }
    }

    private fun scheduleNow(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        val state = operationResult { ConfigStore(context).subscriptionState() }.getOrNull()
        if (state == null || !state.settings.enabled) {
            scheduler.cancel(SUBSCRIPTION_JOB_ID)
            return
        }
        val stamp = "${state.generation}:${state.lastAttempt}"
        if (scheduler.getPendingJob(SUBSCRIPTION_JOB_ID)?.extras?.getString("stamp") == stamp) return
        scheduler.schedule(JobInfo.Builder(SUBSCRIPTION_JOB_ID, ComponentName(context, ConfigSubscriptionService::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setMinimumLatency(subscriptionDelay(state, System.currentTimeMillis()))
            .setExtras(PersistableBundle().apply { putString("stamp", stamp) })
            .setPersisted(true).build())
    }

    internal suspend fun refreshNow(
        context: Context, manual: Boolean,
        download: suspend (ConfigSubscription, String) -> String = { settings, url ->
            withContext(Dispatchers.IO) { downloadConfiguration(settings, url) }
        },
        connectionRunning: () -> Boolean = { ProxyVpnService.isRunning },
    ): Boolean = mutex.withLock {
        mutableBusy.value = true
        try {
            val store = ConfigStore(context)
            val state = withContext(ConfigIoDispatcher) { store.subscriptionState() } ?: return@withLock false
            if (!manual && (!state.settings.enabled || subscriptionDelay(state, System.currentTimeMillis()) > 0)) return@withLock false
            for ((index, url) in (listOf(state.settings.url) + state.settings.fallbackUrls).withIndex()) {
                try {
                    val text = download(state.settings, url)
                    var reconnectToken: String? = null
                    val applied = withContext(ConfigIoDispatcher) {
                        val current = store.subscriptionState()?.takeIf { it.generation == state.generation }
                            ?: return@withContext false
                        val owned = store.profiles().filter { it.id in current.ownedIds }
                        val parsed = parseSubscriptionSnapshot(text, owned)
                        val previousToken = store.pendingReconnectToken()
                        store.applySubscriptionSnapshot(state.generation, parsed, index,
                            System.currentTimeMillis(), connectionRunning()).also { applied ->
                            if (applied) reconnectToken = store.pendingReconnectToken()?.takeIf { it != previousToken }
                        }
                    }
                    if (applied) operationResult { PersistentDiagnosticLog.setLimitMb(store.diagnosticLogLimitMb()) }
                    if (applied && !manual) reconnectToken?.let { token ->
                        operationResult { SubscriptionNotifications.show(context, token, connectionRunning) }
                    }
                    return@withLock applied
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { /* No URLs, credentials, payloads or remote error messages in logs. */ }
            }
            withContext(ConfigIoDispatcher) { store.recordSubscriptionFailure(state.generation, System.currentTimeMillis()) }
            false
        } finally {
            mutableBusy.value = false
            mutableRevision.value++
            if (manual) schedule(context)
        }
    }
}

class ConfigSubscriptionService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var check: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        check = scope.launch {
            try { ConfigSubscriptions.refreshNow(this@ConfigSubscriptionService, manual = false) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* The screen reports unreadable stored settings; never retry without credentials. */ }
            jobFinished(params, false)
            ConfigSubscriptions.schedule(this@ConfigSubscriptionService)
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean {
        check?.cancel()
        return true
    }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
