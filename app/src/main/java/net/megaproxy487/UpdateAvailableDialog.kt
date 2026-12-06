package net.megaproxy487

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import net.megaproxy487.uiStringResource as stringResource

@Composable
internal fun UpdateAvailableDialog(activity: Activity, openRequest: Int, onOpen: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current
    val preferences = remember { UpdatePreferences(activity) }
    var update by remember { mutableStateOf<AppUpdate?>(null) }
    var openedUpdate by rememberSaveable { mutableStateOf<String?>(null) }
    var openFailed by remember { mutableStateOf(false) }
    DisposableEffect(lifecycle, openRequest) {
        fun refresh(suppress: Boolean = false) {
            update = if (suppress) null else preferences.pending()?.takeUnless { UpdatePreferences.key(it) == openedUpdate }
            openFailed = false
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refresh()
        }
        lifecycle.lifecycle.addObserver(observer)
        if (lifecycle.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) refresh(openRequest > 0)
        onDispose { lifecycle.lifecycle.removeObserver(observer) }
    }
    val enableAutoInstall = rememberAutoInstallPermission(activity, onChanged = {}, onError = {
        android.widget.Toast.makeText(activity, activity.uiText(R.string.update_open_error), android.widget.Toast.LENGTH_LONG).show()
    })
    val candidate = update ?: return
    val offerAutoInstall = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        candidate.source != UpdateSource.FDROID && !preferences.autoInstall(candidate.source)
    var enableForFuture by rememberSaveable(candidate.source, candidate.version) { mutableStateOf(false) }
    fun later() {
        preferences.remindLater(candidate)
        UpdateNotifications.cancel(activity)
        update = null
    }
    AlertDialog(
        onDismissRequest = ::later,
        title = { DialogTitle(stringResource(R.string.update_available, candidate.version)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val label = stringResource(candidate.source.label)
                Text(stringResource(R.string.update_notification_text, label))
                if (offerAutoInstall) {
                    FutureInstallCheckbox(candidate.source, enableForFuture) { enableForFuture = it }
                    if (enableForFuture) Text(stringResource(if (candidate.source == UpdateSource.GITHUB_NIGHTLY)
                        R.string.update_auto_install_nightly else R.string.update_auto_install_stable))
                }
                UpdateChangelogButton(activity, candidate) { openFailed = true }
                if (openFailed) Text(stringResource(R.string.update_open_error))
                TextButton(onClick = ::later) { Text(stringResource(R.string.update_remind_later)) }
                TextButton(onClick = {
                    preferences.skip(UpdatePreferences.key(candidate))
                    UpdateNotifications.cancel(activity)
                    update = null
                }) { Text(stringResource(R.string.update_skip)) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (candidate.source == UpdateSource.FDROID) {
                    try {
                        activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(FDROID_APP_URL)))
                        later()
                    } catch (_: Exception) { openFailed = true }
                } else {
                    openedUpdate = UpdatePreferences.key(candidate)
                    update = null
                    onOpen()
                    if (offerAutoInstall && enableForFuture) enableAutoInstall(candidate.source, null)
                }
            }) { Text(stringResource(if (candidate.source == UpdateSource.FDROID) R.string.update_in_fdroid else R.string.update_notification_open)) }
        },
    )
}

@Composable
internal fun UpdateChangelogButton(activity: Activity, update: AppUpdate, onError: () -> Unit) {
    val url = update.changelogUrl ?: return
    TextButton(onClick = {
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: android.content.ActivityNotFoundException) { onError() }
        catch (_: SecurityException) { onError() }
    }) { Text(stringResource(R.string.update_changelog)) }
}
