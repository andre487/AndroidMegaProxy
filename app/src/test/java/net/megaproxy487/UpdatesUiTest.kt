package net.megaproxy487

import androidx.compose.ui.test.*
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Test

class UpdatesUiTest : MainUiTestBase() {
    @Test fun newUpdateScrollsIntoViewOnShortScreens() {
        val model = UpdatesViewModel(activity.application, checkUpdate = { AppUpdate(it, "99.0.0") })
        model.select(UpdateSource.GITHUB)
        content { Box(Modifier.height(300.dp)) { UpdatesScreen(activity, {}, model) } }
        for (source in UpdateSource.entries) {
            compose.runOnIdle { model.select(source) }
            node(R.string.update_check).performScrollTo().performClick()
            compose.onNodeWithText(activity.uiText(R.string.update_available, "99.0.0")).assertIsDisplayed()
            node(if (source != UpdateSource.FDROID) R.string.update_download else R.string.update_in_fdroid).assertIsDisplayed()
        }
    }

    @Test fun unknownSourceRequiresChoiceAndGithubDownloadRequiresConsent() {
        activity.getSharedPreferences("updates", 0).edit().clear().commit()
        var checks = 0
        var downloads = 0
        val model = UpdatesViewModel(activity.application, checkUpdate = {
            checks++
            AppUpdate(it, "0.1.2")
        }, downloadUpdate = {
            downloads++
            throw UiException(R.string.update_signature_error)
        })
        content { UpdatesScreen(activity, {}, model) }
        node(R.string.update_check).assertIsNotEnabled()
        node(R.string.update_github).performScrollTo().performClick()
        compose.runOnIdle { assertEquals(0, checks) }
        node(R.string.update_check).performScrollTo().performClick()
        node(R.string.update_changelog).performScrollTo().performClick()
        compose.runOnIdle {
            val intent = org.robolectric.Shadows.shadowOf(activity).nextStartedActivity
            assertEquals("https://github.com/andre487/AndroidMegaProxy/releases/tag/v0.1.2", intent.dataString)
            assertEquals(0, downloads)
        }
        node(R.string.update_download).performScrollTo().performClick()
        node(R.string.update_github_consent).assertIsDisplayed()
        node(R.string.cancel).performClick()
        compose.runOnIdle { assertEquals(0, downloads) }
        node(R.string.update_download).performScrollTo().performClick()
        compose.onNode(hasText(activity.uiText(R.string.update_download)) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        node(R.string.update_signature_error).assertExists()
        node(R.string.update_failed).assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, downloads); assertNull(model.apk) }
        assertEquals(UpdateSource.GITHUB, AppUpdates(activity).source())
    }

    @Test fun downloadedApkCanEnableStableAutoInstallWhenOpeningTheInstaller() {
        val apk = java.io.File(activity.cacheDir, "updates/manual.apk").apply {
            parentFile!!.mkdirs()
            writeText("fixture")
        }
        val prefs = UpdatePreferences(activity)
        val model = UpdatesViewModel(activity.application, checkUpdate = { AppUpdate(it, "99.0.0") }, downloadUpdate = { apk })
        model.select(UpdateSource.GITHUB)
        org.robolectric.Shadows.shadowOf(activity.packageManager).setCanRequestPackageInstalls(true)
        content { UpdatesScreen(activity, {}, model) }
        node(R.string.update_check).performScrollTo().performClick()
        node(R.string.update_download).performScrollTo().performClick()
        compose.onNode(hasText(text(R.string.update_download)) and hasAnyAncestor(isDialog()) and hasClickAction()).performClick()
        node(R.string.update_auto_install_future_stable).performScrollTo().assertIsOff().performClick()
        assertFalse(prefs.autoInstall(UpdateSource.GITHUB))
        node(R.string.update_install).performScrollTo().performClick()
        compose.runOnIdle {
            assertTrue(prefs.autoInstall(UpdateSource.GITHUB))
            assertFalse(prefs.autoInstall(UpdateSource.GITHUB_NIGHTLY))
            assertEquals("application/vnd.android.package-archive", org.robolectric.Shadows.shadowOf(activity).nextStartedActivity.type)
        }
    }

    @Test fun githubChannelSurvivesSourceChanges() {
        val model = UpdatesViewModel(activity.application, checkUpdate = { null })
        model.select(UpdateSource.GITHUB)
        content { UpdatesScreen(activity, {}, model) }
        node(R.string.update_nightly_channel).performScrollTo().performClick()
        assertEquals(UpdateSource.GITHUB_NIGHTLY, AppUpdates(activity).source())
        node(R.string.update_fdroid).performScrollTo().performClick()
        node(R.string.update_channel).assertDoesNotExist()
        node(R.string.update_github).performScrollTo().performClick()
        assertEquals(UpdateSource.GITHUB_NIGHTLY, AppUpdates(activity).source())
        node(R.string.update_stable_channel).performScrollTo().performClick()
        assertEquals(UpdateSource.GITHUB, AppUpdates(activity).source())
    }

    @Test fun connectedVpnSwitchFollowsTheSelectedChannelsInstallPreference() {
        org.robolectric.Shadows.shadowOf(activity.packageManager).setCanRequestPackageInstalls(true)
        val model = UpdatesViewModel(activity.application)
        model.select(UpdateSource.GITHUB)
        content { UpdatesScreen(activity, {}, model) }
        val toggle = compose.onNodeWithContentDescription(text(R.string.update_install_with_vpn))
        toggle.assertDoesNotExist()
        compose.runOnIdle { model.setAutoInstall(UpdateSource.GITHUB, true) }
        toggle.assertIsOff().performScrollTo().performClick()
        compose.runOnIdle {
            model.select(UpdateSource.GITHUB_NIGHTLY)
            model.setAutoInstall(UpdateSource.GITHUB_NIGHTLY, true)
        }
        toggle.assertIsOff()
        compose.runOnIdle { model.select(UpdateSource.GITHUB) }
        toggle.assertIsOn()
        compose.runOnIdle { model.select(UpdateSource.FDROID) }
        toggle.assertDoesNotExist()
    }

    @Test fun installAccessIsRequestedOnlyByTheSelectedGithubChannelSwitch() {
        org.robolectric.Shadows.shadowOf(activity.packageManager).setCanRequestPackageInstalls(false)
        val model = UpdatesViewModel(activity.application)
        model.select(UpdateSource.FDROID)
        content { UpdatesScreen(activity, {}, model) }
        val toggle = compose.onNodeWithContentDescription(activity.uiText(R.string.update_auto_install))
        toggle.assertDoesNotExist()
        for (channel in listOf(UpdateSource.GITHUB, UpdateSource.GITHUB_NIGHTLY)) {
            compose.runOnIdle { model.select(channel) }
            toggle.assertIsOff()
            val shadow = org.robolectric.Shadows.shadowOf(activity)
            assertNull(shadow.nextStartedActivity)
            toggle.performScrollTo().performClick()
            compose.runOnIdle {
                val request = requireNotNull(shadow.nextStartedActivity)
                assertEquals(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, request.action)
                shadow.receiveResult(request, android.app.Activity.RESULT_CANCELED, null)
                assertFalse(UpdatePreferences(activity).autoInstall(channel))
            }
            compose.runOnIdle { assertEquals(text(R.string.update_auto_denied), org.robolectric.shadows.ShadowToast.getTextOfLatestToast()) }
        }
    }

    @Test fun manualDownloadCanEnableFutureUpdatesOnlyAfterConfirmation() {
        val permissions = org.robolectric.Shadows.shadowOf(activity.packageManager)
        permissions.setCanRequestPackageInstalls(false)
        val shadow = org.robolectric.Shadows.shadowOf(activity)
        val prefs = UpdatePreferences(activity)
        var downloads = 0
        val model = UpdatesViewModel(activity.application, checkUpdate = { AppUpdate(it, "99.0.0") },
            downloadUpdate = { downloads++; java.io.File(activity.cacheDir, "test.apk") })
        model.select(UpdateSource.GITHUB_NIGHTLY)
        model.automatic(false)
        content { UpdatesScreen(activity, {}, model) }
        node(R.string.update_check).performScrollTo().performClick()
        node(R.string.update_download).performScrollTo().performClick()
        compose.onNodeWithText(activity.uiText(R.string.update_download_title_nightly, "99.0.0")).assertExists()
        node(R.string.update_auto_install_future).assertIsOff().performClick()
        node(R.string.update_install_with_vpn).assertIsOff().performClick()
        node(R.string.update_auto_install_daily).assertExists()
        node(R.string.cancel).performClick()
        compose.runOnIdle {
            assertNull(shadow.nextStartedActivity)
            assertEquals(0, downloads)
            assertFalse(prefs.installWithVpn(UpdateSource.GITHUB_NIGHTLY))
            assertFalse(prefs.automatic)
        }
        node(R.string.update_download).performScrollTo().performClick()
        node(R.string.update_auto_install_future).assertIsOff().performClick()
        node(R.string.update_install_with_vpn).assertIsOff().performClick()
        compose.onNode(hasText(text(R.string.update_download)) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        compose.runOnIdle {
            val request = shadow.nextStartedActivityForResult.intent
            assertEquals(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, request.action)
            assertEquals(1, downloads)
            assertFalse(prefs.autoInstall(UpdateSource.GITHUB_NIGHTLY))
            permissions.setCanRequestPackageInstalls(true)
            shadow.receiveResult(request, android.app.Activity.RESULT_OK, null)
        }
        compose.runOnIdle {
            assertEquals(activity.uiText(R.string.update_auto_granted, "Nightly"), org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
            assertTrue(prefs.automatic)
            assertTrue(prefs.installWithVpn(UpdateSource.GITHUB_NIGHTLY))
            assertTrue(prefs.autoInstall(UpdateSource.GITHUB_NIGHTLY))
            assertFalse(prefs.autoInstall(UpdateSource.GITHUB))
        }
    }

    @org.robolectric.annotation.Config(sdk = [26])
    @Test fun olderAndroidOffersOnlyManualDownloadInDialog() {
        val model = UpdatesViewModel(activity.application, checkUpdate = { AppUpdate(it, "99.0.0") })
        model.select(UpdateSource.GITHUB)
        content { UpdatesScreen(activity, {}, model) }
        node(R.string.update_check).performScrollTo().performClick()
        node(R.string.update_download).performScrollTo().performClick()
        node(R.string.update_github_consent).assertIsDisplayed()
        node(R.string.update_auto_install_future_stable).assertDoesNotExist()
        node(R.string.cancel).performClick()
        node(R.string.update_auto_confirm_always).assertExists()
    }

    @org.robolectric.annotation.Config(sdk = [26, 35])
    @Test fun explainsWhenNotificationsBlockAutomaticInstallation() {
        val source = UpdateSource.GITHUB
        val candidate = AppUpdate(source, "99.0.0")
        val prefs = UpdatePreferences(activity)
        org.robolectric.Shadows.shadowOf(activity.packageManager).setCanRequestPackageInstalls(true)
        org.robolectric.Shadows.shadowOf(activity.getSystemService(android.app.NotificationManager::class.java))
            .setNotificationsEnabled(false)
        val model = UpdatesViewModel(activity.application)
        model.select(source)
        model.setAutoInstall(source, true)
        prefs.detected(source, candidate)
        content { UpdatesScreen(activity, {}, model) }
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            node(R.string.update_auto_blocked).assertDoesNotExist()
            compose.runOnIdle { prefs.awaitingConfirmation(candidate, 42); model.refresh() }
        }
        node(R.string.update_auto_blocked).assertExists()
    }

    @Test fun explainsPausedInstallationAndHowToEnableIt() {
        val source = UpdateSource.GITHUB
        org.robolectric.Shadows.shadowOf(activity.packageManager).setCanRequestPackageInstalls(true)
        val model = UpdatesViewModel(activity.application)
        model.select(source)
        model.setAutoInstall(source, true)
        model.automatic(false)
        content { UpdatesScreen(activity, {}, model) }
        node(R.string.update_auto_paused).assertExists()
        compose.runOnIdle { model.setAutoInstall(source, false) }
        node(R.string.update_auto_requires_checks).assertExists()
    }

    @Test fun nightlyDownloadRequiresItsOwnConsent() {
        var downloads = 0
        val model = UpdatesViewModel(activity.application, checkUpdate = { AppUpdate(it, "99.0.0-n42") },
            downloadUpdate = { downloads++; throw UiException(R.string.update_nightly_unavailable) })
        model.select(UpdateSource.GITHUB_NIGHTLY)
        content { UpdatesScreen(activity, {}, model) }
        node(R.string.update_check).performScrollTo().performClick()
        node(R.string.update_download).performScrollTo().performClick()
        node(R.string.update_nightly_consent).assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, downloads) }
        compose.onNode(hasText(activity.uiText(R.string.update_download)) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        node(R.string.update_nightly_unavailable).assertExists()
        compose.runOnIdle { assertEquals(1, downloads); assertNull(model.update) }
    }

    @Test fun fdroidNeverDownloadsAndFailureDoesNotSwitchSource() {
        val model = UpdatesViewModel(activity.application, checkUpdate = { throw UiException(R.string.update_not_published) },
            downloadUpdate = { error("Must not download") })
        model.select(UpdateSource.FDROID)
        content { UpdatesScreen(activity, {}, model) }
        node(R.string.update_check).performScrollTo().performClick()
        node(R.string.update_not_published).assertExists()
        assertEquals(UpdateSource.FDROID, model.source)
        node(R.string.update_download).assertDoesNotExist()
    }

    @Test fun fdroidOffersStoreInsteadOfApkDownload() {
        var downloads = 0
        val model = UpdatesViewModel(activity.application, checkUpdate = { AppUpdate(it, "0.1.2") },
            downloadUpdate = { downloads++; java.io.File(activity.cacheDir, "unexpected.apk") })
        model.select(UpdateSource.FDROID)
        content { UpdatesScreen(activity, {}, model) }
        node(R.string.update_check).performScrollTo().performClick()
        node(R.string.update_in_fdroid).assertExists()
        node(R.string.update_download).assertDoesNotExist()
        node(R.string.update_in_fdroid).performScrollTo().performClick()
        compose.runOnIdle {
            val intent = org.robolectric.Shadows.shadowOf(activity).nextStartedActivity
            assertEquals(FDROID_APP_URL, intent.data.toString())
            assertNull(intent.`package`)
            model.download()
        }
        compose.waitUntil { !model.busy }
        compose.runOnIdle { assertEquals(0, downloads) }
    }
    @Test fun nightlyDialogOpensDetectedBuildChangelogAndKeepsUpdatePending() {
        val sha = "a".repeat(40)
        val candidate = AppUpdate(UpdateSource.GITHUB_NIGHTLY, "99.0.0-n42", nightlyIndexSha = sha)
        AppUpdates(activity).select(candidate.source)
        UpdatePreferences(activity).detected(candidate.source, candidate)
        content { UpdateAvailableDialog(activity, 0) { error("Changelog must not start an update") } }
        node(R.string.update_changelog).performClick()
        compose.runOnIdle {
            val intent = org.robolectric.Shadows.shadowOf(activity).nextStartedActivity
            assertEquals("https://github.com/andre487/AndroidMegaProxy/blob/$sha/CHANGELOG.md", intent.dataString)
            assertEquals(candidate, UpdatePreferences(activity).pending())
        }
    }

    @Test fun launchDialogCanEnableAutomaticInstallationForTheAnnouncedChannel() {
        val source = UpdateSource.GITHUB
        AppUpdates(activity).select(source)
        val prefs = UpdatePreferences(activity)
        prefs.detected(source, AppUpdate(source, "99.0.0"))
        org.robolectric.Shadows.shadowOf(activity.packageManager).setCanRequestPackageInstalls(true)
        var opened = false
        content { UpdateAvailableDialog(activity, 0) { opened = true } }
        node(R.string.update_auto_install_future_stable).assertIsOff().performClick()
        assertFalse(prefs.autoInstall(source))
        node(R.string.update_notification_open).performClick()
        compose.runOnIdle {
            assertTrue(opened)
            assertTrue(prefs.autoInstall(source))
            assertFalse(prefs.autoInstall(UpdateSource.GITHUB_NIGHTLY))
        }
    }

    @Test fun openingGithubUpdateLeavesAutomaticInstallationPending() {
        AppUpdates(activity).select(UpdateSource.GITHUB)
        val prefs = UpdatePreferences(activity)
        val candidate = AppUpdate(UpdateSource.GITHUB, "99.0.0")
        prefs.detected(candidate.source, candidate)
        prefs.setAutoInstall(candidate.source, true)
        var opened = 0
        content { UpdateAvailableDialog(activity, 0) { opened++ } }
        node(R.string.update_skip).assertIsDisplayed()
        node(R.string.update_remind_later).assertIsDisplayed()
        node(R.string.update_notification_open).performClick()
        compose.runOnIdle {
            assertEquals(1, opened)
            assertEquals(candidate, prefs.pending())
        }
        compose.onNode(isDialog()).assertDoesNotExist()
    }

    @Test fun launchDialogFdroidOpensPackagePage() {
        AppUpdates(activity).select(UpdateSource.FDROID)
        val prefs = UpdatePreferences(activity)
        val update = AppUpdate(UpdateSource.FDROID, "99.0.0")
        prefs.detected(update.source, update)
        content { UpdateAvailableDialog(activity, 0) { error("F-Droid must not download") } }
        node(R.string.update_auto_install_future_stable).assertDoesNotExist()
        node(R.string.update_in_fdroid).performClick()
        compose.runOnIdle {
            assertEquals(FDROID_APP_URL, org.robolectric.Shadows.shadowOf(activity).nextStartedActivity.data.toString())
            assertNull(prefs.pending())
        }
    }

    @Test fun launchDialogSkipSuppressesVersionAcrossRecreation() {
        AppUpdates(activity).select(UpdateSource.GITHUB)
        val prefs = UpdatePreferences(activity)
        prefs.detected(UpdateSource.GITHUB, AppUpdate(UpdateSource.GITHUB, "99.0.0"))
        content { UpdateAvailableDialog(activity, 0) {} }
        node(R.string.update_skip).performClick()
        compose.runOnIdle { assertNull(UpdatePreferences(activity).pending(Long.MAX_VALUE)) }
        compose.onNode(isDialog()).assertDoesNotExist()
    }

    @Test fun backgroundDiagnosticIsVisibleAndManualCheckDoesNotOverwriteIt() {
        AppUpdates(activity).select(UpdateSource.GITHUB)
        val prefs = UpdatePreferences(activity)
        prefs.backgroundStarted(UpdateSource.GITHUB_NIGHTLY, 1000)
        prefs.backgroundFinished("network_error")
        val model = UpdatesViewModel(activity.application, checkUpdate = { null })
        content { UpdatesScreen(activity, {}, model) }
        compose.onNodeWithText("GitHub / Nightly", substring = true).assertExists()
        node(R.string.update_background_retry).performScrollTo().assertIsDisplayed()
        node(R.string.update_check).performScrollTo().performClick()
        node(R.string.update_current).assertExists()
        compose.runOnIdle {
            assertEquals(1000, prefs.lastBackgroundTime)
            assertEquals("network_error", prefs.lastBackgroundResult)
        }
    }

}
