package net.megaproxy487

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import java.io.File
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.IntentCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import net.megaproxy487.vpn.VpnConnectionState
import net.megaproxy487.vpn.VpnRuntimeState

private const val DISMISS_CONFIRMATION = "net.megaproxy487.DISMISS_INSTALL_CONFIRMATION"

// Serialize consent changes with the final handoff to Android. APK I/O stays outside the lock.
internal val automaticInstallLock = Any()

internal fun cancelAutomaticInstall(context: Context) {
    val installer = context.packageManager.packageInstaller
    for (session in installer.mySessions.filter { it.appPackageName == context.packageName && it.isSealed }) {
        try {
            installer.abandonSession(session.sessionId)
            UpdatePreferences(context).forgetInstallSession(session.sessionId)
        } catch (_: SecurityException) { /* Already finalized. */ }
    }
    UpdateNotifications.cancel(context)
}

internal suspend fun submitAutomaticUpdate(
    context: Context,
    update: AppUpdate,
    download: suspend (AppUpdate) -> File = AppUpdates(context)::download,
): Boolean {
    val prefs = UpdatePreferences(context)
    fun eligible(): Boolean {
        if (!prefs.autoInstall(update.source)) return false
        when (VpnRuntimeState.connection.value) {
            VpnConnectionState.CONNECTING -> return false
            VpnConnectionState.CONNECTED -> if (!prefs.installWithVpn(update.source)) return false
            VpnConnectionState.DISCONNECTED -> Unit
        }
        if ((Build.VERSION.SDK_INT < 31 || prefs.needsInstallConfirmation(update)) && !UpdateNotifications.enabled(context)) return false
        val pending = prefs.pending() ?: return false
        return pending.source == update.source && pending.version == update.version && context.packageManager.canRequestPackageInstalls()
    }
    if (!eligible()) return false
    return withContext(Dispatchers.IO) {
        val installer = context.packageManager.packageInstaller
        val pending = installer.mySessions.filter { it.appPackageName == context.packageName && it.isSealed }
        val label = "${context.applicationInfo.loadLabel(context.packageManager)} ${update.version}"
        val existing = pending.firstOrNull { it.appLabel?.toString() == label }
        if (existing != null) {
            if (!prefs.awaitingSession(update, existing.sessionId) || !prefs.shouldNotify(update, System.currentTimeMillis())) return@withContext true
            val manager = context.getSystemService(NotificationManager::class.java)
            if (manager.activeNotifications.any { it.id == UPDATE_NOTIFICATION_ID && it.notification.deleteIntent != null }) return@withContext true
            // Android can remove a notification without delivering its delete intent.
        }
        if (pending.isNotEmpty()) cancelAutomaticInstall(context)
        if (prefs.signatureRejected(update)) throw UiException(R.string.update_signature_error)
        val apk = try {
            download(update)
        } catch (error: UiException) {
            if (error.textId == R.string.update_signature_error) prefs.rejectSignature(update)
            throw error
        }
        if (!eligible()) return@withContext false
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setAppLabel(label)
            setSize(apk.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        var submitted = false
        try {
            installer.openSession(id).use { session ->
                session.openWrite("base.apk", 0, apk.length()).use { output ->
                    apk.inputStream().use { it.copyTo(output) }
                    session.fsync(output)
                }
                val callback = Intent(context, UpdateInstallReceiver::class.java)
                    .putExtra("source", update.source.name).putExtra("version", update.version)
                val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                val sender = PendingIntent.getBroadcast(context, id, callback, flags).intentSender
                synchronized(automaticInstallLock) {
                    ensureActive()
                    if (!eligible()) return@withContext false
                    prefs.recordInstallSession(update.version, id)
                    session.commit(sender)
                    submitted = true
                }
            }
        } finally {
            if (!submitted) {
                prefs.forgetInstallSession(id)
                installer.abandonSession(id)
            }
        }
        true
    }
}

class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val source = UpdateSource.fromStored(intent.getStringExtra("source")) ?: return
        val version = intent.getStringExtra("version") ?: return
        val prefs = UpdatePreferences(context)
        val id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status != PackageInstaller.STATUS_SUCCESS && status != PackageInstaller.STATUS_PENDING_USER_ACTION) {
            prefs.forgetInstallSession(id)
        }
        if (!prefs.automatic || !prefs.autoInstall(source) || AppUpdates(context).source() != source) return
        fun abandon() {
            prefs.forgetInstallSession(id)
            if (id >= 0) try { context.packageManager.packageInstaller.abandonSession(id) } catch (_: SecurityException) { /* Already finalized. */ }
        }
        if (intent.action == DISMISS_CONFIRMATION) {
            val update = prefs.pending()?.takeIf { it.version == version && it.source == source }
            if (id >= 0 && update != null) prefs.dismissConfirmation(update, id)
            abandon()
            return
        }
        when (status) {
            PackageInstaller.STATUS_SUCCESS -> Unit // MY_PACKAGE_REPLACED posts the receipt in the new process.
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val update = prefs.pending()?.takeIf { it.version == version && it.source == source } ?: return
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
                if (id < 0) return
                prefs.awaitingConfirmation(update, id)
                val manager = context.getSystemService(NotificationManager::class.java)
                manager.createNotificationChannel(NotificationChannel(UPDATE_NOTIFICATION_CHANNEL,
                    context.uiText(R.string.updates), NotificationManager.IMPORTANCE_DEFAULT))
                if (!UpdateNotifications.enabled(context)) {
                    abandon()
                    return
                }
                val action = PendingIntent.getActivity(context, id, confirm,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                val dismiss = PendingIntent.getBroadcast(context, id,
                    Intent(context, UpdateInstallReceiver::class.java).setAction(DISMISS_CONFIRMATION)
                        .putExtra("source", source.name).putExtra("version", version)
                        .putExtra(PackageInstaller.EXTRA_SESSION_ID, id), PendingIntent.FLAG_IMMUTABLE)
                val notification = NotificationCompat.Builder(context, UPDATE_NOTIFICATION_CHANNEL)
                    .setSmallIcon(R.drawable.ic_vpn_notification)
                    .setContentTitle(context.uiText(R.string.update_available, update.version))
                    .setContentText(context.uiText(R.string.update_confirm_install))
                    .setContentIntent(action).setDeleteIntent(dismiss).setAutoCancel(true)
                    .apply {
                        update.changelogUrl?.let { url ->
                            val notes = PendingIntent.getActivity(context, id, Intent(Intent.ACTION_VIEW, Uri.parse(url)),
                                PendingIntent.FLAG_IMMUTABLE)
                            addAction(0, context.uiText(R.string.update_changelog), notes)
                        }
                    }.build()
                try {
                    manager.notify(UPDATE_NOTIFICATION_ID, notification)
                    prefs.notified(update, System.currentTimeMillis())
                } catch (_: SecurityException) { abandon() }
            }
            else -> prefs.pending()?.takeIf { it.version == version && it.source == source }?.let { UpdateNotifications.show(context, it) }
        }
    }
}
