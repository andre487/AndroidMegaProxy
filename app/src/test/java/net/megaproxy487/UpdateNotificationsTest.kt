package net.megaproxy487

import android.app.Application
import android.app.NotificationManager
import android.app.job.JobScheduler
import android.content.Intent
import android.content.pm.PackageInstaller
import kotlinx.coroutines.async
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowPackageInstaller
import net.megaproxy487.vpn.VpnConnectionState
import net.megaproxy487.vpn.VpnRuntimeState
import java.io.ByteArrayOutputStream
import java.io.OutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class UpdateNotificationsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val scheduler get() = app.getSystemService(JobScheduler::class.java)
    private val notifications get() = app.getSystemService(NotificationManager::class.java)

    @Before fun reset() {
        app.getSharedPreferences("updates", 0).edit().clear().commit()
        scheduler.cancelAll()
        notifications.cancelAll()
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
    }

    @Test fun autoInstallConsentIsIndependentAndOnlyAvailableForGithub() {
        val prefs = UpdatePreferences(app)
        for (source in UpdateSource.entries) assertFalse(prefs.autoInstall(source))
        prefs.setAutoInstall(UpdateSource.GITHUB, true)
        prefs.setAutoInstall(UpdateSource.FDROID, true)
        assertTrue(prefs.autoInstall(UpdateSource.GITHUB))
        assertFalse(prefs.autoInstall(UpdateSource.GITHUB_NIGHTLY))
        assertFalse(prefs.autoInstall(UpdateSource.FDROID))
        prefs.setAutoInstall(UpdateSource.GITHUB_NIGHTLY, true)
        prefs.setAutoInstall(UpdateSource.GITHUB, false)
        assertTrue(UpdatePreferences(app).autoInstall(UpdateSource.GITHUB_NIGHTLY))
    }

    @Config(shadows = [RecordingInstallSession::class])
    @Test fun activeVpnInstallRequiresCurrentChannelConsentUntilSubmission() = kotlinx.coroutines.runBlocking {
        val update = AppUpdate(UpdateSource.GITHUB_NIGHTLY, "99.0.0-n42")
        val prefs = UpdatePreferences(app)
        AppUpdates(app).select(update.source)
        prefs.setAutoInstall(update.source, true)
        prefs.detected(update.source, update)
        shadowOf(app.packageManager).setCanRequestPackageInstalls(true)
        val apk = java.io.File(app.cacheDir, "verified.apk").apply { writeBytes(byteArrayOf(1)) }
        try {
            VpnRuntimeState.update(VpnConnectionState.CONNECTED)
            prefs.setInstallWithVpn(UpdateSource.GITHUB, true)
            assertFalse(submitAutomaticUpdate(app, update) { error("Wrong channel consent") })
            prefs.setInstallWithVpn(update.source, true)
            VpnRuntimeState.update(VpnConnectionState.CONNECTING)
            assertFalse(submitAutomaticUpdate(app, update) { error("VPN is connecting") })
            VpnRuntimeState.update(VpnConnectionState.CONNECTED)
            assertFalse(submitAutomaticUpdate(app, update) {
                prefs.setInstallWithVpn(update.source, false)
                apk
            })
            assertTrue(app.packageManager.packageInstaller.mySessions.isEmpty())
            prefs.setInstallWithVpn(update.source, true)
            assertTrue(submitAutomaticUpdate(app, update) { apk })
        } finally {
            VpnRuntimeState.update(VpnConnectionState.DISCONNECTED)
            apk.delete()
        }
    }

    @Test fun installerConfirmationUsesSystemIntentAndKeepsNightlyChangelog() {
        val source = UpdateSource.GITHUB_NIGHTLY
        val update = AppUpdate(source, "99.0.0-n42", nightlyIndexSha = "b".repeat(40))
        AppUpdates(app).select(source)
        val prefs = UpdatePreferences(app)
        prefs.detected(source, update)
        val result = Intent().putExtra("source", source.name).putExtra("version", update.version)
            .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION)
            .putExtra(PackageInstaller.EXTRA_SESSION_ID, 42)
            .putExtra(Intent.EXTRA_INTENT, Intent("test.SYSTEM_CONFIRM"))
        val receiver = UpdateInstallReceiver()
        receiver.onReceive(app, result)
        assertNull(shadowOf(notifications).getNotification(UPDATE_NOTIFICATION_ID))
        prefs.setAutoInstall(source, true)
        receiver.onReceive(app, result)
        val notice = shadowOf(notifications).getNotification(UPDATE_NOTIFICATION_ID)
        assertEquals("test.SYSTEM_CONFIRM", shadowOf(notice.contentIntent).savedIntent.action)
        val changelog = notice.actions.single { it.title == app.uiText(R.string.update_changelog) }
        assertEquals(update.changelogUrl, shadowOf(changelog.actionIntent).savedIntent.dataString)
        AppUpdates(app).select(UpdateSource.FDROID)
        receiver.onReceive(app, result)
        assertNull(shadowOf(notifications).getNotification(UPDATE_NOTIFICATION_ID))
    }

    @Config(sdk = [26, 35])
    @Test fun confirmationIsReplacedByInstalledNoticeOnlyAfterSuccess() {
        val update = AppUpdate(UpdateSource.GITHUB, "99.0.0")
        AppUpdates(app).select(update.source)
        val prefs = UpdatePreferences(app)
        prefs.setAutoInstall(update.source, true)
        prefs.detected(update.source, update)
        val receiver = UpdateInstallReceiver()
        prefs.recordInstallSession(update.version, 42)
        val callback = confirmation(update, 42)
        receiver.onReceive(app, callback)
        val confirm = notifications.activeNotifications.single().notification
        assertEquals(app.uiText(R.string.update_confirm_install), confirm.extras.getString(android.app.Notification.EXTRA_TEXT))
        assertEquals("test.SYSTEM_CONFIRM", shadowOf(confirm.contentIntent).savedIntent.action)

        receiver.onReceive(app, callback.putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_SUCCESS))
        UpdatePreferences(app).onPackageReplaced(update.version)
        UpdateNotifications.cancel(app) // A later check clears ordinary update reminders.
        val installed = notifications.activeNotifications.single().notification
        assertEquals(app.uiText(R.string.update_installed_notice, update.version),
            installed.extras.getString(android.app.Notification.EXTRA_TITLE))
        assertEquals(MainActivity::class.java.name, shadowOf(installed.contentIntent).savedIntent.component?.className)
        assertNull(installed.deleteIntent)
    }

    @Test fun unrelatedOrAbandonedInstallationDoesNotAnnounceSuccess() {
        val prefs = UpdatePreferences(app)
        prefs.recordInstallSession("2.0", 42)
        prefs.onPackageReplaced("1.9")
        prefs.recordInstallSession("2.0", 43)
        prefs.forgetInstallSession(43)
        prefs.onPackageReplaced("2.0")
        assertTrue(notifications.activeNotifications.isEmpty())
    }

    @Config(sdk = [26])
    @Test fun olderAndroidSkipsApkDownloadWhenNotificationsAreBlocked() = kotlinx.coroutines.runBlocking {
        val prefs = UpdatePreferences(app)
        val update = AppUpdate(UpdateSource.GITHUB, "99.0.0")
        AppUpdates(app).select(update.source)
        prefs.setAutoInstall(update.source, true)
        prefs.detected(update.source, update)
        shadowOf(app.packageManager).setCanRequestPackageInstalls(true)
        shadowOf(notifications).setNotificationsEnabled(false)
        assertFalse(submitAutomaticUpdate(app, update) { error("Cannot present confirmation") })
        assertEquals(update, prefs.pending())
    }

    @Test fun newerAndroidRemembersWhichDownloadNeedsConfirmationWhenNotificationsAreBlocked() = kotlinx.coroutines.runBlocking {
        val prefs = UpdatePreferences(app)
        val update = AppUpdate(UpdateSource.GITHUB_NIGHTLY, "99.0.0-n12")
        AppUpdates(app).select(update.source)
        prefs.setAutoInstall(update.source, true)
        prefs.detected(update.source, update)
        shadowOf(app.packageManager).setCanRequestPackageInstalls(true)
        shadowOf(notifications).setNotificationsEnabled(false)
        var downloads = 0
        suspend fun downloadAndStop(candidate: AppUpdate): java.io.File {
            downloads++
            prefs.detected(candidate.source, null)
            return java.io.File(app.cacheDir, "unused.apk")
        }
        assertFalse(submitAutomaticUpdate(app, update, ::downloadAndStop))
        prefs.detected(update.source, update)
        val installer = app.packageManager.packageInstaller
        val id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
        UpdateInstallReceiver().onReceive(app, confirmation(update, id))
        assertNull(installer.getSessionInfo(id))
        assertFalse(submitAutomaticUpdate(app, update, ::downloadAndStop))
        assertEquals(1, downloads)
        assertEquals(update, prefs.pending())
        val next = update.copy(version = "99.0.0-n13")
        prefs.detected(next.source, next)
        assertFalse(submitAutomaticUpdate(app, next, ::downloadAndStop))
        assertEquals(2, downloads)
    }

    private fun confirmation(update: AppUpdate, id: Int) = Intent()
        .putExtra("source", update.source.name).putExtra("version", update.version)
        .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION)
        .putExtra(PackageInstaller.EXTRA_SESSION_ID, id)
        .putExtra(Intent.EXTRA_INTENT, Intent("test.SYSTEM_CONFIRM"))

    @Test fun dismissingInstallConfirmationAbandonsOnlyItsSessionAndAllowsReminderAfterAWeek() {
        val update = AppUpdate(UpdateSource.GITHUB, "99.0.0")
        val prefs = UpdatePreferences(app)
        AppUpdates(app).select(update.source)
        prefs.setAutoInstall(update.source, true)
        prefs.detected(update.source, update)
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        val id = installer.createSession(params)
        val other = installer.createSession(params)
        val receiver = UpdateInstallReceiver()
        receiver.onReceive(app, confirmation(update, id))
        val notice = shadowOf(notifications).getNotification(UPDATE_NOTIFICATION_ID)
        receiver.onReceive(app, shadowOf(notice.deleteIntent).savedIntent)
        assertNull(installer.getSessionInfo(id))
        assertNotNull(installer.getSessionInfo(other))
        assertNull(prefs.pending())
        val nextWeek = System.currentTimeMillis() + UPDATE_REMINDER_INTERVAL
        assertEquals(update, prefs.pending(nextWeek))
        assertTrue(prefs.shouldNotify(update, nextWeek))
    }

    @Implements(PackageInstaller.Session::class)
    class RecordingInstallSession : ShadowPackageInstaller.ShadowSession() {
        companion object {
            val bytes = ByteArrayOutputStream()
            var onStaged: (() -> Unit)? = null
        }

        // The default Robolectric session discards every byte written to it.
        @Implementation
        override fun openWrite(name: String, offsetBytes: Long, lengthBytes: Long): OutputStream =
            object : java.io.FilterOutputStream(bytes) {
                override fun close() {
                    super.close()
                    onStaged?.invoke()
                }
            }
    }

    @Config(shadows = [RecordingInstallSession::class])
    @Test fun disconnectedVpnAllowsVerifiedBytesToBeSubmittedToAndroid() = kotlinx.coroutines.runBlocking {
        val update = AppUpdate(UpdateSource.GITHUB, "99.0.0")
        val prefs = UpdatePreferences(app)
        AppUpdates(app).select(update.source)
        prefs.setAutoInstall(update.source, true)
        prefs.detected(update.source, update)
        shadowOf(app.packageManager).setCanRequestPackageInstalls(true)
        val apk = java.io.File(app.cacheDir, "verified.apk")
        val content = byteArrayOf(7, 17, 27)
        apk.writeBytes(content)
        RecordingInstallSession.bytes.reset()
        try {
            VpnRuntimeState.update(VpnConnectionState.CONNECTED)
            assertFalse(submitAutomaticUpdate(app, update) { error("Downloaded while VPN is connected") })
            VpnRuntimeState.update(VpnConnectionState.DISCONNECTED)
            assertTrue(submitAutomaticUpdate(app, update) { apk })
            assertArrayEquals(content, RecordingInstallSession.bytes.toByteArray())
            val callback = shadowOf(app).broadcastIntents.single {
                it.component?.className == UpdateInstallReceiver::class.java.name
            }
            assertEquals(update.version, callback.getStringExtra("version"))
            assertEquals(update.source.name, callback.getStringExtra("source"))
        } finally {
            VpnRuntimeState.update(VpnConnectionState.DISCONNECTED)
            apk.delete()
        }
    }

    @Config(shadows = [RecordingInstallSession::class])
    @Test fun revokingConsentAfterStagingAbandonsTheOpenSession() = kotlinx.coroutines.runBlocking {
        val update = AppUpdate(UpdateSource.GITHUB, "99.0.0")
        val prefs = UpdatePreferences(app)
        AppUpdates(app).select(update.source)
        prefs.setAutoInstall(update.source, true)
        prefs.detected(update.source, update)
        shadowOf(app.packageManager).setCanRequestPackageInstalls(true)
        val apk = java.io.File(app.cacheDir, "verified.apk").apply { writeBytes(byteArrayOf(1)) }
        val staged = java.util.concurrent.CountDownLatch(1)
        RecordingInstallSession.onStaged = { staged.countDown() }
        try {
            val submitted = synchronized(automaticInstallLock) {
                val worker = async(kotlinx.coroutines.Dispatchers.IO) { submitAutomaticUpdate(app, update) { apk } }
                assertTrue(staged.await(10, java.util.concurrent.TimeUnit.SECONDS))
                prefs.setAutoInstall(update.source, false)
                worker
            }
            assertFalse(submitted.await())
            assertTrue(app.packageManager.packageInstaller.mySessions.isEmpty())
        } finally {
            RecordingInstallSession.onStaged = null
            apk.delete()
        }
    }

    @Test fun backgroundDownloadRequiresChannelConsentAndRechecksBeforeInstall() = kotlinx.coroutines.runBlocking {
        val prefs = UpdatePreferences(app)
        shadowOf(app.packageManager).setCanRequestPackageInstalls(true)
        for (source in listOf(UpdateSource.GITHUB, UpdateSource.GITHUB_NIGHTLY)) {
            AppUpdates(app).select(source)
            val update = AppUpdate(source, "99.0.0")
            prefs.detected(source, update)
            assertFalse(submitAutomaticUpdate(app, update) { error("No consent") })
            prefs.setAutoInstall(source, true)
            var downloads = 0
            assertFalse(submitAutomaticUpdate(app, update) {
                downloads++
                prefs.automatic = false
                java.io.File(app.cacheDir, "unused.apk")
            })
            assertEquals(1, downloads)
            assertTrue(app.packageManager.packageInstaller.mySessions.isEmpty())
            prefs.automatic = true
        }
    }

    @Test fun signatureMismatchBlocksOnlyTheSameBackgroundArtifactInItsChannel() = kotlinx.coroutines.runBlocking {
        val prefs = UpdatePreferences(app)
        shadowOf(app.packageManager).setCanRequestPackageInstalls(true)
        var downloads = 0
        suspend fun attempt(candidate: AppUpdate) {
            AppUpdates(app).select(candidate.source)
            prefs.setAutoInstall(candidate.source, true)
            prefs.detected(candidate.source, candidate)
            val error = runCatching {
                submitAutomaticUpdate(app, candidate) {
                    downloads++
                    throw UiException(R.string.update_signature_error)
                }
            }.exceptionOrNull()
            assertEquals(R.string.update_signature_error, (error as UiException).textId)
        }
        val update = AppUpdate(UpdateSource.GITHUB, "99.0.0", sha256 = "a".repeat(64))
        attempt(update)
        attempt(update)
        assertEquals(1, downloads)
        attempt(update.copy(source = UpdateSource.GITHUB_NIGHTLY, version = "99.0.0-n1"))
        attempt(update.copy(sha256 = "b".repeat(64)))
        assertEquals(3, downloads)
    }

    @Test fun defaultsEnabledButUnknownInstallerSchedulesNothing() {
        assertTrue(UpdatePreferences(app).automatic)
        UpdateNotifications.schedule(app)
        assertNull(scheduler.getPendingJob(UPDATE_JOB_ID))
        AppUpdates(app).select(UpdateSource.GITHUB)
        UpdateNotifications.schedule(app)
        val job = scheduler.getPendingJob(UPDATE_JOB_ID)!!
        assertTrue(job.isPeriodic)
        assertTrue(job.isPersisted)
        assertEquals(java.util.concurrent.TimeUnit.DAYS.toMillis(1), job.intervalMillis)
    }

    @Test fun notificationActionsSkipOnlyThatVersionAndDisableCancelsJob() {
        AppUpdates(app).select(UpdateSource.GITHUB)
        UpdateNotifications.schedule(app)
        val update = AppUpdate(UpdateSource.GITHUB, "0.1.2")
        UpdateNotifications.show(app, update, 1000)
        val notification = shadowOf(notifications).getNotification(UPDATE_NOTIFICATION_ID)
        assertNotNull(notification)
        fun action(label: Int): Intent {
            val button = notification.actions.single { it.title == app.uiText(label) }
            return shadowOf(button.actionIntent).savedIntent
        }
        val notes = action(R.string.update_changelog)
        assertEquals(Intent.ACTION_VIEW, notes.action)
        assertEquals("https://github.com/andre487/AndroidMegaProxy/releases/tag/v0.1.2", notes.dataString)
        val open = shadowOf(notification.contentIntent).savedIntent
        assertEquals(OPEN_UPDATES_ACTION, open.action)
        assertEquals(MainActivity::class.java.name, open.component!!.className)
        UpdateActionReceiver().onReceive(app, action(R.string.update_skip))
        assertNull(shadowOf(notifications).getNotification(UPDATE_NOTIFICATION_ID))
        assertFalse(UpdatePreferences(app).shouldNotify(update, UPDATE_REMINDER_INTERVAL * 2))
        assertTrue(UpdatePreferences(app).shouldNotify(update.copy(version = "0.1.3"), 1001))
        UpdateActionReceiver().onReceive(app, action(R.string.update_disable))
        assertFalse(UpdatePreferences(app).automatic)
        assertNull(scheduler.getPendingJob(UPDATE_JOB_ID))
    }

    @Test fun expiredNightlyClearsPendingUpdateAndNotification() = kotlinx.coroutines.runBlocking {
        val source = UpdateSource.GITHUB_NIGHTLY
        AppUpdates(app).select(source)
        val update = AppUpdate(source, "99.0.0-n42")
        val prefs = UpdatePreferences(app)
        prefs.detected(source, update)
        UpdateNotifications.show(app, update)
        assertNotNull(prefs.pending())
        assertFalse(runBackgroundUpdateCheck(app, source) { throw UiException(R.string.update_nightly_unavailable) })
        assertNull(prefs.pending())
        assertNull(shadowOf(notifications).getNotification(UPDATE_NOTIFICATION_ID))
        assertEquals("nightly_unavailable", prefs.lastBackgroundResult)
    }

    @Test fun reminderPersistsAndDoesNotPostBeforeOneWeek() {
        AppUpdates(app).select(UpdateSource.FDROID)
        val update = AppUpdate(UpdateSource.FDROID, "0.1.2")
        UpdateNotifications.show(app, update, 1000)
        notifications.cancelAll()
        UpdateNotifications.show(app, update, 1000 + UPDATE_REMINDER_INTERVAL - 1)
        assertNull(shadowOf(notifications).getNotification(UPDATE_NOTIFICATION_ID))
        UpdateNotifications.show(app, update, 1000 + UPDATE_REMINDER_INTERVAL)
        assertNotNull(shadowOf(notifications).getNotification(UPDATE_NOTIFICATION_ID))
    }

    @Test fun changedSourceOrDisabledChecksSuppressInFlightResult() {
        AppUpdates(app).select(UpdateSource.FDROID)
        UpdateNotifications.show(app, AppUpdate(UpdateSource.GITHUB, "0.1.2"))
        assertNull(shadowOf(notifications).getNotification(UPDATE_NOTIFICATION_ID))
        UpdatePreferences(app).automatic = false
        UpdateNotifications.show(app, AppUpdate(UpdateSource.FDROID, "0.1.2"))
        assertNull(shadowOf(notifications).getNotification(UPDATE_NOTIFICATION_ID))
    }
    @Test fun disablingChecksSuppressesPreviouslyDetectedDialog() {
        AppUpdates(app).select(UpdateSource.GITHUB)
        val prefs = UpdatePreferences(app)
        prefs.detected(UpdateSource.GITHUB, AppUpdate(UpdateSource.GITHUB, "99.0.0"))
        assertNotNull(prefs.pending())
        prefs.automatic = false
        assertNull(prefs.pending())
    }
    @Test fun detectionSurvivesDeniedNotificationsAndReminderAndSkipPersist() {
        AppUpdates(app).select(UpdateSource.GITHUB)
        val update = AppUpdate(UpdateSource.GITHUB, "99.0.0")
        shadowOf(app).denyPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        kotlinx.coroutines.runBlocking { assertFalse(runBackgroundUpdateCheck(app, update.source) { update }) }
        val prefs = UpdatePreferences(app)
        assertTrue(prefs.lastBackgroundTime > 0)
        assertEquals("available", prefs.lastBackgroundResult)
        assertEquals(update, prefs.pending())
        prefs.remindLater(update, 1000)
        assertNull(UpdatePreferences(app).pending(1001))
        assertFalse(prefs.shouldNotify(update, 1001))
        assertEquals(update, prefs.pending(1000 + UPDATE_REMINDER_INTERVAL))
        prefs.skip(UpdatePreferences.key(update))
        assertNull(prefs.pending(1000 + UPDATE_REMINDER_INTERVAL * 2))
        prefs.detected(update.source, update.copy(version = "99.0.1"))
        assertEquals("99.0.1", prefs.pending(1001)?.version)
        AppUpdates(app).select(UpdateSource.FDROID)
        assertNull(prefs.pending())
    }

    @Test fun backgroundFailureRetriesOnlyTransientErrorsAndKeepsDetectedVersion() {
        AppUpdates(app).select(UpdateSource.GITHUB)
        val prefs = UpdatePreferences(app)
        val update = AppUpdate(UpdateSource.GITHUB, "99.0.0")
        prefs.detected(update.source, update)
        kotlinx.coroutines.runBlocking {
            assertTrue(runBackgroundUpdateCheck(app, update.source) { throw java.io.IOException() })
            assertEquals("network_error", prefs.lastBackgroundResult)
            assertEquals(update, prefs.pending())
            assertFalse(runBackgroundUpdateCheck(app, update.source) { throw IllegalArgumentException() })
            assertEquals("error", prefs.lastBackgroundResult)
            assertFalse(runBackgroundUpdateCheck(app, update.source) { null })
            assertEquals("current", prefs.lastBackgroundResult)
            assertNull(prefs.pending())
            assertFalse(runBackgroundUpdateCheck(app, update.source) {
                prefs.automatic = false
                throw java.io.IOException()
            })
        }
        assertEquals(UPDATE_RETRY_INTERVAL, run {
            prefs.automatic = true
            UpdateNotifications.schedule(app)
            scheduler.getPendingJob(UPDATE_JOB_ID)!!.initialBackoffMillis
        })
    }

    @Test fun staleBackgroundResultDoesNotReplaceDetectedSourceAndCancellationIsRecorded() {
        AppUpdates(app).select(UpdateSource.FDROID)
        val prefs = UpdatePreferences(app)
        val current = AppUpdate(UpdateSource.FDROID, "99.0.0")
        prefs.detected(current.source, current)
        kotlinx.coroutines.runBlocking {
            runBackgroundUpdateCheck(app, UpdateSource.GITHUB) { AppUpdate(it, "99.0.1") }
            assertEquals(current, prefs.pending())
            try {
                runBackgroundUpdateCheck(app, current.source) { throw kotlinx.coroutines.CancellationException() }
                fail("Cancellation must propagate")
            } catch (_: kotlinx.coroutines.CancellationException) { }
        }
        assertEquals("interrupted", prefs.lastBackgroundResult)
    }

}
