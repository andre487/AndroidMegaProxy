package net.megaproxy487

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Build
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.Modifier
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import net.megaproxy487.uiStringResource as stringResource

private val UpdateSource.channelLabel get() = if (this == UpdateSource.GITHUB) R.string.update_stable_channel else label

internal class UpdatesViewModel @JvmOverloads constructor(
    application: Application,
    private val updates: AppUpdates = AppUpdates(application),
    private val checkUpdate: suspend (UpdateSource) -> AppUpdate? = updates::check,
    private val downloadUpdate: suspend (AppUpdate) -> File = updates::download,
) : AndroidViewModel(application) {
    var backgroundTime by mutableStateOf(UpdatePreferences(application).lastBackgroundTime)
        private set
    var backgroundResult by mutableStateOf(UpdatePreferences(application).lastBackgroundResult)
        private set
    var backgroundSource by mutableStateOf(UpdatePreferences(application).lastBackgroundSource)
        private set
    var automatic by mutableStateOf(UpdatePreferences(application).automatic)
        private set
    var source by mutableStateOf(updates.source())
        private set
    var autoInstall by mutableStateOf(false)
        private set

    var installWithVpn by mutableStateOf(false)
        private set

    fun changeInstallWithVpn(enabled: Boolean) {
        val channel = source ?: return
        UpdatePreferences(getApplication()).setInstallWithVpn(channel, enabled)
        installWithVpn = enabled
    }

    fun setAutoInstall(channel: UpdateSource, enabled: Boolean) {
        if (source != channel) return
        val prefs = UpdatePreferences(getApplication())
        prefs.setAutoInstall(channel, enabled)
        autoInstall = prefs.autoInstall(channel)
        if (autoInstall && !automatic) automatic(true)
    }

    var needsConfirmation by mutableStateOf(false)
        private set

    private fun refreshConfirmation() {
        val prefs = UpdatePreferences(getApplication())
        needsConfirmation = prefs.pending()?.let(prefs::needsInstallConfirmation) == true
    }

    var busy by mutableStateOf(false)
        private set
    var update by mutableStateOf<AppUpdate?>(null)
        private set
    var apk by mutableStateOf<File?>(null)
        private set
    var message by mutableStateOf<Int?>(null)
        private set

    fun selectGithub() = select(updates.githubChannel())

    fun select(value: UpdateSource) {
        if (busy) return
        updates.select(value)
        UpdateNotifications.schedule(getApplication())
        source = value
        refresh()
        update = null
        apk = null
        message = null
    }

    private var handledCheckRequest = 0

    fun checkFromNotification(request: Int) {
        if (request <= 0 || request == handledCheckRequest) return
        handledCheckRequest = request
        check()
    }

    fun check() {
        val selected = source ?: return
        if (busy) return
        update = null
        apk = null
        runOperation {
            update = checkUpdate(selected)
            UpdatePreferences(getApplication()).detected(selected, update)
            refreshConfirmation()
            if (update == null) message = R.string.update_current
        }
    }

    fun download() {
        val candidate = update ?: return
        if (busy || candidate.source == UpdateSource.FDROID) return
        runOperation { apk = downloadUpdate(candidate) }
    }

    fun automatic(value: Boolean) {
        UpdatePreferences(getApplication()).automatic = value
        automatic = value
        refreshConfirmation()
        UpdateNotifications.schedule(getApplication())
    }

    fun refresh() {
        val prefs = UpdatePreferences(getApplication())
        automatic = prefs.automatic
        val channel = source
        installWithVpn = channel != null && prefs.installWithVpn(channel)
        autoInstall = channel != null && prefs.autoInstall(channel)
        if (channel != null && autoInstall && !getApplication<Application>().packageManager.canRequestPackageInstalls()) {
            setAutoInstall(channel, false)
        }
        refreshConfirmation()
        backgroundTime = prefs.lastBackgroundTime
        backgroundResult = prefs.lastBackgroundResult
        backgroundSource = prefs.lastBackgroundSource
    }

    fun reportOpenError() { message = R.string.update_open_error }

    private fun runOperation(operation: suspend () -> Unit) {
        busy = true
        message = null
        viewModelScope.launch {
            try { operation() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                message = (error as? UiException)?.textId ?: R.string.update_failed
                if (message == R.string.update_nightly_unavailable) {
                    update = null
                    UpdatePreferences(getApplication()).nightlyUnavailable()
                }
            }
            finally { busy = false }
        }
    }
}

@Composable
internal fun rememberAutoInstallPermission(
    activity: Activity, onChanged: () -> Unit, onError: () -> Unit,
): (UpdateSource, Boolean?) -> Unit {
    var permissionChannel by rememberSaveable { mutableStateOf<UpdateSource?>(null) }
    var permissionWithVpn by rememberSaveable { mutableStateOf<Boolean?>(null) }
    fun finishEnable(channel: UpdateSource, granted: Boolean, withVpn: Boolean?) {
        if (channel != AppUpdates(activity).source()) return
        val prefs = UpdatePreferences(activity)
        if (granted && withVpn != null) prefs.setInstallWithVpn(channel, withVpn)
        prefs.setAutoInstall(channel, granted)
        if (granted && !prefs.automatic) {
            prefs.automatic = true
            UpdateNotifications.schedule(activity)
        }
        onChanged()
        val text = if (granted) activity.uiText(R.string.update_auto_granted, activity.uiText(channel.channelLabel))
            else activity.uiText(R.string.update_auto_denied)
        android.widget.Toast.makeText(activity, text, android.widget.Toast.LENGTH_LONG).show()
    }
    val installPermission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        permissionChannel?.let { finishEnable(it, activity.packageManager.canRequestPackageInstalls(), permissionWithVpn) }
        permissionChannel = null
    }
    return { channel, withVpn ->
        if (activity.packageManager.canRequestPackageInstalls()) {
            finishEnable(channel, true, withVpn)
        } else {
            permissionWithVpn = withVpn
            permissionChannel = channel
            try {
                installPermission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${activity.packageName}")))
            } catch (_: Exception) {
                permissionChannel = null
                onError()
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun UpdatesScreen(activity: Activity, onBack: () -> Unit, model: UpdatesViewModel = viewModel(), checkRequest: Int = 0) {
    val lifecycle = LocalLifecycleOwner.current
    var notificationsEnabled by remember { mutableStateOf(UpdateNotifications.enabled(activity)) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                model.refresh()
                notificationsEnabled = UpdateNotifications.enabled(activity)
            }
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(checkRequest) {
        model.checkFromNotification(checkRequest)
    }
    var consent by rememberSaveable { mutableStateOf(false) }
    val enableAutoInstall = rememberAutoInstallPermission(activity, model::refresh, model::reportOpenError)
    SettingsScaffold(onBack, stringResource(R.string.updates)) {
        Text(stringResource(R.string.update_installed, BuildConfig.VERSION_NAME))
        Text(stringResource(R.string.update_manual_description))
        if (model.backgroundTime == 0L) Text(stringResource(R.string.update_background_never))
        else {
            val time = formatConnectionStartedAt(model.backgroundTime, systemFormattingLocale())
            val checked = UpdateSource.fromStored(model.backgroundSource)
            val origin = when (checked) {
                UpdateSource.GITHUB, UpdateSource.GITHUB_NIGHTLY -> stringResource(R.string.update_history_github_channel, stringResource(checked.channelLabel))
                UpdateSource.FDROID -> stringResource(checked.label)
                null -> stringResource(R.string.update_unknown_source)
            }
            Text(stringResource(R.string.update_background_time, time, origin))
            val result = when (model.backgroundResult) {
                "running" -> R.string.update_background_running
                "current" -> R.string.update_current
                "available" -> R.string.update_background_available
                "network_error" -> R.string.update_background_retry
                "interrupted" -> R.string.update_background_interrupted
                "signature_error" -> R.string.update_signature_error
                "file_error" -> R.string.update_file_error
                "incompatible" -> R.string.update_incompatible
                "nightly_unavailable" -> R.string.update_nightly_unavailable
                else -> R.string.update_background_error
            }
            Text(stringResource(result))
        }
        Text(stringResource(R.string.update_automatic))
        Switch(checked = model.automatic, onCheckedChange = model::automatic,
            modifier = Modifier.semantics { contentDescription = activity.uiText(R.string.update_automatic) })
        if (!notificationsEnabled) {
            Text(stringResource(R.string.update_notifications_disabled))
            TextButton(onClick = {
                try {
                    activity.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName))
                } catch (_: Exception) { model.reportOpenError() }
            }) { Text(stringResource(R.string.update_allow_notifications)) }
        }
        Text(stringResource(R.string.update_source), style = MaterialTheme.typography.titleMedium)
        if (model.source == null) Text(stringResource(R.string.update_choose_source))
        listOf(UpdateSource.FDROID, UpdateSource.GITHUB).forEach { source ->
            val label = stringResource(source.label)
            TextButton(
                onClick = { if (source == UpdateSource.GITHUB) model.selectGithub() else model.select(source) }, enabled = !model.busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (model.source == source || source == UpdateSource.GITHUB && model.source == UpdateSource.GITHUB_NIGHTLY) stringResource(R.string.update_selected_source, label) else label)
            }
        }
        if (model.source == UpdateSource.GITHUB || model.source == UpdateSource.GITHUB_NIGHTLY) {
            val nightly = model.source == UpdateSource.GITHUB_NIGHTLY
            Text(stringResource(R.string.update_channel), style = MaterialTheme.typography.titleMedium)
            for ((channel, label) in listOf(UpdateSource.GITHUB to R.string.update_stable_channel,
                    UpdateSource.GITHUB_NIGHTLY to R.string.update_nightly_channel)) {
                TextButton(onClick = { model.select(channel) }, enabled = !model.busy, modifier = Modifier.fillMaxWidth()) {
                    val name = stringResource(label)
                    Text(if (model.source == channel) stringResource(R.string.update_selected_source, name) else name)
                }
            }
            if (nightly) Text(stringResource(R.string.update_nightly_description))
            val channel = requireNotNull(model.source)
            val autoLabel = stringResource(R.string.update_auto_install)
            Text(autoLabel)
            val explanation = when {
                !model.automatic -> if (model.autoInstall) R.string.update_auto_paused else R.string.update_auto_requires_checks
                model.autoInstall && !notificationsEnabled && (Build.VERSION.SDK_INT < 31 || model.needsConfirmation) -> R.string.update_auto_blocked
                else -> null
            }
            if (explanation != null) Text(stringResource(explanation))
            if (model.automatic) {
                Text(stringResource(if (nightly) R.string.update_auto_install_nightly else R.string.update_auto_install_stable))
                if (explanation == null) Text(stringResource(if (Build.VERSION.SDK_INT < 31)
                    R.string.update_auto_confirm_always else R.string.update_auto_confirm_maybe))
            }
            Switch(checked = model.autoInstall, enabled = model.automatic && !model.busy,
                modifier = Modifier.semantics { contentDescription = autoLabel },
                onCheckedChange = { enabled ->
                    if (enabled) enableAutoInstall(channel, null) else model.setAutoInstall(channel, false)
                })
            if (model.autoInstall) {
                val vpnLabel = stringResource(R.string.update_install_with_vpn)
                Text(vpnLabel)
                Text(stringResource(R.string.update_install_with_vpn_notice))
                Switch(checked = model.installWithVpn, enabled = model.automatic && !model.busy,
                    modifier = Modifier.semantics { contentDescription = vpnLabel },
                    onCheckedChange = model::changeInstallWithVpn)
            }
        }
        Button(onClick = model::check, enabled = model.source != null && !model.busy) {
            Text(stringResource(R.string.update_check))
        }
        if (model.busy) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(stringResource(R.string.update_working))
        }
        if (model.message != null || model.update != null) {
            val resultView = remember { BringIntoViewRequester() }
            Column(Modifier.bringIntoViewRequester(resultView), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                LaunchedEffect(model.update, model.message, model.apk) { resultView.bringIntoView() }
                model.message?.let { Text(stringResource(it)) }
                model.update?.let { update ->
                    Text(stringResource(R.string.update_available, update.version), style = MaterialTheme.typography.titleMedium)
                    UpdateChangelogButton(activity, update, model::reportOpenError)
                    if (update.source == UpdateSource.FDROID) {
                        Button(onClick = {
                            try {
                                activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(FDROID_APP_URL)))
                            } catch (_: Exception) { model.reportOpenError() }
                        }) { Text(stringResource(R.string.update_in_fdroid)) }
                    } else if (model.apk == null) {
                        Button(onClick = { consent = true }, enabled = !model.busy) {
                            Text(stringResource(R.string.update_download))
                        }
                    } else {
                        Text(stringResource(R.string.update_ready))
                        Text(stringResource(R.string.update_install_permission))
                        var enableForFuture by rememberSaveable(update.source, update.version) { mutableStateOf(false) }
                        val offerAutoInstall = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !(model.automatic && model.autoInstall)
                        if (offerAutoInstall) {
                            FutureInstallCheckbox(update.source, enableForFuture) { enableForFuture = it }
                            if (enableForFuture) {
                                Text(stringResource(if (update.source == UpdateSource.GITHUB_NIGHTLY)
                                    R.string.update_auto_install_nightly else R.string.update_auto_install_stable))
                                if (!model.automatic) Text(stringResource(R.string.update_auto_install_daily))
                            }
                        }
                        Button(onClick = {
                            try {
                                if (!activity.packageManager.canRequestPackageInstalls()) {
                                    activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                        Uri.parse("package:${activity.packageName}")))
                                } else {
                                    val apk = requireNotNull(model.apk)
                                    require(apk.isFile)
                                    val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", apk)
                                    activity.startActivity(Intent(Intent.ACTION_VIEW)
                                        .setDataAndType(uri, "application/vnd.android.package-archive")
                                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                                    if (offerAutoInstall && enableForFuture) enableAutoInstall(update.source, null)
                                }
                            } catch (_: Exception) { model.reportOpenError() }
                        }, enabled = !model.busy) { Text(stringResource(R.string.update_install)) }
                    }
                }
            }
        }
    }
    val candidate = model.update
    if (consent && candidate != null && candidate.source != UpdateSource.FDROID) {
        var enableForFuture by rememberSaveable(candidate.source, candidate.version) { mutableStateOf(false) }
        var withVpn by rememberSaveable(candidate.source, candidate.version) { mutableStateOf(model.installWithVpn) }
        val offerAutoInstall = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !(model.automatic && model.autoInstall)
        AlertDialog(
            onDismissRequest = { consent = false },
            title = { DialogTitle(stringResource(if (candidate.source == UpdateSource.GITHUB_NIGHTLY) R.string.update_download_title_nightly else R.string.update_download_title_stable, candidate.version)) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(if (model.source == UpdateSource.GITHUB_NIGHTLY) R.string.update_nightly_consent else R.string.update_github_consent))
                if (offerAutoInstall) {
                    FutureInstallCheckbox(candidate.source, enableForFuture) { enableForFuture = it }
                    if (enableForFuture && !model.automatic) Text(stringResource(R.string.update_auto_install_daily))
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && (!offerAutoInstall || enableForFuture)) {
                    Row(Modifier.fillMaxWidth().toggleable(withVpn, role = Role.Checkbox) { withVpn = it },
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(withVpn, null)
                        Text(stringResource(R.string.update_install_with_vpn))
                    }
                    if (withVpn) Text(stringResource(R.string.update_install_with_vpn_notice))
                }
            } },
            confirmButton = { TextButton(onClick = {
                consent = false
                model.download()
                if (offerAutoInstall && enableForFuture) enableAutoInstall(candidate.source, withVpn)
                else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !offerAutoInstall) model.changeInstallWithVpn(withVpn)
            }) {
                Text(stringResource(R.string.update_download))
            } },
            dismissButton = { TextButton(onClick = { consent = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
internal fun FutureInstallCheckbox(source: UpdateSource, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox, onValueChange = onChange),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, null)
        Text(stringResource(if (source == UpdateSource.GITHUB_NIGHTLY) R.string.update_auto_install_future else R.string.update_auto_install_future_stable))
    }
}
