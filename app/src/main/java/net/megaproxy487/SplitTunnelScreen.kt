package net.megaproxy487

import net.megaproxy487.data.settings

import androidx.compose.foundation.shape.RoundedCornerShape

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Switch
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import net.megaproxy487.uiStringResource as stringResource
import net.megaproxy487.data.ConfigStore
import net.megaproxy487.data.ConfigWrites
import net.megaproxy487.data.GlobalSettingsEditor
import net.megaproxy487.data.ConfigIoDispatcher
import net.megaproxy487.model.GlobalConnectionSettings
import net.megaproxy487.vpn.ProxyVpnService
import net.megaproxy487.vpn.rememberAlwaysOnVpnStatus
import net.megaproxy487.ui.theme.MegaProxyTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class AppItem(val packageName: String, val label: String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SplitTunnelScreen(activity: Activity, onBack: () -> Unit) {
    val store = remember { ConfigStore(activity) }
    val writeStatus by ConfigWrites.status.collectAsState()
    val initial = readConfiguration(store) { store.globalConnectionSettings() } ?: return
    var settings by remember { mutableStateOf(initial) }
    val edits = remember { net.megaproxy487.data.ConfigEdits<GlobalConnectionSettings>() }
    var appSearch by remember { mutableStateOf("") }
    var showReconnectPrompt by remember { mutableStateOf(false) }
    var showAlwaysOnDeferredNotice by remember { mutableStateOf(false) }
    var deferChangesUntilNextConnection by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()
    val alwaysOnActive = (rememberAlwaysOnVpnStatus(activity) ?: return).enabled

    fun updateSettings(updated: GlobalConnectionSettings) {
        val selectedPackagesOnly = settings.selectedPackages != updated.selectedPackages &&
            settings.copy(selectedPackages = updated.selectedPackages) == updated
        val affectsActiveRouting = !(settings.routeAllApps && updated.routeAllApps && selectedPackagesOnly)
        val edit = edits.settings(settings, updated)
        settings = updated
        ConfigWrites.submit(GlobalSettingsEditor.SPLIT_TUNNEL) {
            edit.write { store.editGlobalSettings(it) }
            if (ProxyVpnService.isRunning && affectsActiveRouting) store.markPendingReconnect()
        }
        if (ProxyVpnService.isRunning && affectsActiveRouting && !deferChangesUntilNextConnection) {
            if (alwaysOnActive) {
                deferChangesUntilNextConnection = true
                showAlwaysOnDeferredNotice = true
            } else {
                showReconnectPrompt = true
            }
        }
    }

    var apps by remember(activity) { mutableStateOf<List<AppItem>?>(null) }
    LaunchedEffect(activity) {
        apps = withContext(Dispatchers.IO) {
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            activity.packageManager.queryIntentActivities(launcher, 0)
                .map { AppItem(it.activityInfo.packageName, it.loadLabel(activity.packageManager).toString()) }
                .distinctBy { it.packageName }
                .sortedBy { it.label.lowercase() }
        }
    }
    val visibleApps = remember(apps, appSearch) {
        val query = appSearch.trim()
        val availableApps = apps.orEmpty()
        if (query.isEmpty()) availableApps else availableApps.filter {
            it.label.contains(query, ignoreCase = true) || it.packageName.contains(query, ignoreCase = true)
        }
    }

    val compactKeyboard = LocalCompactKeyboard.current
    val routingStatus: @Composable () -> Unit = {
        SaveStatusBanner()
        if (showReconnectPrompt || showAlwaysOnDeferredNotice) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                ),
                modifier = Modifier.fillMaxWidth().padding(12.dp),
            ) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Text(
                        if (showAlwaysOnDeferredNotice) activity.uiText(R.string.routing_deferred)
                        else activity.uiText(R.string.routing_reconnect),
                    )
                    WrappingActions() {
                        val actionColors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                            disabledContentColor = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.6f),
                        )
                        TextButton(colors = actionColors, shape = RoundedCornerShape(12.dp), onClick = {
                            showReconnectPrompt = false
                            showAlwaysOnDeferredNotice = false
                            deferChangesUntilNextConnection = true
                        }) { Text(stringResource(if (showAlwaysOnDeferredNotice) R.string.dismiss else R.string.next_connection)) }
                        if (showReconnectPrompt) {
                            TextButton(colors = actionColors, shape = RoundedCornerShape(12.dp), enabled = writeStatus.pending == 0 && !writeStatus.failed, onClick = {
                                showReconnectPrompt = false
                                deferChangesUntilNextConnection = true
                                ProxyVpnService.reconnect(activity)
                            }) { Text(stringResource(R.string.reconnect_now)) }
                        }
                    }
                }
            }
        }
    }

    Scaffold(
        topBar = {
            EditingTopAppBar(stringResource(R.string.split_tunneling), onBack, compactKeyboard)
        },
        bottomBar = {
            Column(Modifier.navigationBarsPadding().imePadding()) {
                if (!compactKeyboard) routingStatus()
            }
        },
        // A supplied bottom bar owns bottom insets, even when it has no visible notices.
        contentWindowInsets = WindowInsets.systemBars.union(WindowInsets.ime),
    ) { padding ->
        ScreenContent(Modifier.padding(padding)) {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                item(key = "routing-status") { if (compactKeyboard) routingStatus() }
                item { Text(stringResource(R.string.routing_mode), style = MaterialTheme.typography.titleMedium) }
                item {
                    Column(Modifier.selectableGroup()) {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 56.dp).selectable(
                                selected = !settings.routeAllApps,
                                onClick = { updateSettings(settings.copy(routeAllApps = false)) },
                                role = Role.RadioButton,
                            ),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        ) {
                            RadioButton(!settings.routeAllApps, null)
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.split_tunneling))
                                Text(stringResource(R.string.selected_apps_routing_description), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 56.dp).selectable(
                                selected = settings.routeAllApps,
                                onClick = { updateSettings(settings.copy(routeAllApps = true)) },
                                role = Role.RadioButton,
                            ),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        ) {
                            RadioButton(settings.routeAllApps, null)
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.global_vpn))
                                Text(stringResource(R.string.global_vpn_description), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                item {
                    val supported = android.os.Build.VERSION.SDK_INT >= 29
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(
                            value = settings.strictSourceValidation,
                            enabled = supported || settings.strictSourceValidation,
                            onValueChange = { updateSettings(settings.copy(sourceValidationOverride = it)) },
                            role = Role.Switch,
                        ),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.strict_source_title))
                            Text(stringResource(if (supported) R.string.strict_source_description else R.string.strict_source_unsupported), style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(settings.strictSourceValidation, null, enabled = supported || settings.strictSourceValidation)
                    }
                }
                if (settings.strictSourceValidation && android.os.Build.VERSION.SDK_INT >= 29) {
                    item {
                        Column(Modifier.selectableGroup()) {
                            net.megaproxy487.model.SourceValidationLevel.entries.forEach { level ->
                                Row(
                                    Modifier.fillMaxWidth().heightIn(min = 56.dp).selectable(
                                        selected = settings.sourceValidationLevel == level,
                                        onClick = { updateSettings(settings.copy(sourceValidationOverride = true, sourceValidationLevel = level)) },
                                        role = Role.RadioButton,
                                    ),
                                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                                ) {
                                    RadioButton(settings.sourceValidationLevel == level, null)
                                    Column(Modifier.weight(1f)) {
                                        Text(stringResource(level.labelResource))
                                        Text(stringResource(if (level == net.megaproxy487.model.SourceValidationLevel.STANDARD) R.string.source_level_standard_detail else R.string.source_level_strict_detail), style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                    }
                }
                if (!settings.routeAllApps) {
                    item {
                        val checked = activity.packageName in settings.selectedPackages
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(
                                value = checked,
                                onValueChange = { enabled ->
                                    updateSettings(settings.copy(selectedPackages = if (enabled) {
                                        settings.selectedPackages + activity.packageName
                                    } else {
                                        settings.selectedPackages - activity.packageName
                                    }))
                                },
                                role = Role.Switch,
                            ),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.route_megaproxy))
                                Text(stringResource(R.string.route_megaproxy_description), style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(checked, null)
                        }
                    }
                }
                item { Text(stringResource(R.string.udp_quic_blocked_description), style = MaterialTheme.typography.bodySmall) }
                item {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(
                            value = settings.bypassLocalNetworks,
                            onValueChange = { updateSettings(settings.copy(bypassLocalNetworks = it)) },
                            role = Role.Switch,
                        ),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.bypass_local_networks))
                            Text(stringResource(R.string.bypass_local_networks_description), style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(settings.bypassLocalNetworks, null)
                    }
                }
                if (!settings.routeAllApps) {
                    item { Text(stringResource(R.string.applications), style = MaterialTheme.typography.titleMedium) }
                    if (apps == null) item {
                        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.Center) {
                            CircularProgressIndicator()
                        }
                    }
                    item(key = "app-search") {
                        OutlinedTextField(
                            value = appSearch,
                            onValueChange = { appSearch = it },
                            label = { FieldLabel(stringResource(R.string.search_applications)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().revealOnKeyboard(),
                        )
                    }
                    items(visibleApps, key = { it.packageName }) { app ->
                        val checked = app.packageName in settings.selectedPackages
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(
                                value = checked,
                                onValueChange = { checkedValue ->
                                updateSettings(settings.copy(selectedPackages = if (checked) {
                                    if (checkedValue) settings.selectedPackages else settings.selectedPackages - app.packageName
                                } else {
                                    if (checkedValue) settings.selectedPackages + app.packageName else settings.selectedPackages
                                }))
                                },
                                role = Role.Checkbox,
                            ),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        ) {
                            Text(app.label, Modifier.weight(1f))
                            Checkbox(checked, null)
                        }
                    }
                }
                item { Text(stringResource(R.string.changes_saved_automatically), style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}
