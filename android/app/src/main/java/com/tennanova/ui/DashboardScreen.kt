package com.tennanova.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Message
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tennanova.R
import com.tennanova.clipboard.ClipboardAccessStatus
import com.tennanova.core.CallAccessStatus
import com.tennanova.core.ConnectionPreference
import com.tennanova.core.ConnectionStatus
import com.tennanova.core.SmsAccessStatus
import com.tennanova.files.TransferDirection
import com.tennanova.files.TransferItem
import com.tennanova.files.TransferState
import com.tennanova.mirror.MirrorPhase
import com.tennanova.net.ConnectionTransport

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DashboardScreen(
    state: MainUiState,
    onOpenNotificationAccess: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onScanQr: () -> Unit,
    onPair: (String) -> Boolean,
    onUnpair: () -> Unit,
    onSetSmsEnabled: (Boolean) -> Unit,
    onSetCallsEnabled: (Boolean) -> Unit,
    onSetPreferUsb: (Boolean) -> Unit = {},
    onEnableBluetooth: () -> Unit = {},
    onConnectBluetoothNow: () -> Unit = {},
    onRetryConnection: () -> Unit = {},
    onGrantCallControl: () -> Unit,
    onStartMirror: () -> Unit,
    onStopMirror: () -> Unit,
    onCancelTransfer: (String) -> Unit = {},
    onClearTransfers: () -> Unit = {}
) {
    var showManualPair by rememberSaveable { mutableStateOf(false) }
    var showUnpair by rememberSaveable { mutableStateOf(false) }

    val notificationsReady = state.listenerEnabled
    val clipboardReady = state.clipboard == ClipboardAccessStatus.READY
    val everythingGranted = notificationsReady && clipboardReady

    Box(Modifier.fillMaxSize().tennaBackdrop()) {
        Scaffold(
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onBackground,
            topBar = {
                DashboardTopBar(
                    paired = state.paired,
                    onUnpair = { showUnpair = true }
                )
            }
        ) { insets ->
            Column(
                modifier = Modifier.fillMaxSize().padding(insets)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp)
                    .padding(top = 4.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                ConnectionHero(
                    state = state,
                    onRetry = onRetryConnection,
                    onConnectBluetoothNow = onConnectBluetoothNow
                )

                AnimatedVisibility(
                    state.error != null || state.message != null || state.lastTransfer != null
                ) {
                    ActivityBanner(state)
                }

                if (!state.paired) {
                    PairingCard(onScanQr) { showManualPair = true }
                }

                if (!everythingGranted) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionTitle("Finish setup")
                        GlassSurface(
                            modifier = Modifier.fillMaxWidth(),
                            tone = GlassTone.Flat,
                            shape = MaterialTheme.shapes.medium,
                            cornerRadius = 18.dp
                        ) {
                            if (!notificationsReady) {
                                SetupItemRow(
                                    icon = Icons.Outlined.Notifications,
                                    title = "Notification access",
                                    subtitle = "Required to mirror alerts and replies.",
                                    isError = false,
                                    onAction = onOpenNotificationAccess
                                )
                            }
                            if (!notificationsReady && !clipboardReady) {
                                InsetDivider()
                            }
                            if (!clipboardReady) {
                                val (status, detail) = clipboardCopy(state)
                                SetupItemRow(
                                    icon = Icons.Outlined.ContentCopy,
                                    title = "Universal clipboard",
                                    subtitle = detail,
                                    isError = status == "Needs attention",
                                    onAction = onOpenAccessibility
                                )
                            }
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionTitle("Features")
                    GlassSurface(
                        modifier = Modifier.fillMaxWidth(),
                        tone = GlassTone.Flat,
                        shape = MaterialTheme.shapes.medium,
                        cornerRadius = 18.dp
                    ) {
                        if (state.peerSupportsMirror || state.mirror.isActive) {
                            MirrorRow(state, onStartMirror, onStopMirror)
                            InsetDivider()
                        }

                        val (smsStatus, smsDetail) = smsCopy(state)
                        ToggleItemRow(
                            icon = Icons.AutoMirrored.Outlined.Message,
                            title = "Text messages",
                            subtitle = if (state.sms == SmsAccessStatus.READY && state.smsThreadCount > 0)
                                "${state.smsThreadCount} SMS threads synced"
                            else if (state.sms == SmsAccessStatus.OFF)
                                "Read and send SMS from your Mac"
                            else smsDetail,
                            isError = smsStatus == "Needs attention",
                            checked = state.sms != SmsAccessStatus.OFF,
                            onCheckedChange = onSetSmsEnabled
                        )

                        InsetDivider()

                        val (callStatus, _) = callsCopy(state)
                        ToggleItemRow(
                            icon = Icons.Outlined.Call,
                            title = "Calls on Mac",
                            subtitle = when (state.calls) {
                                CallAccessStatus.OFF -> "See and answer incoming calls on your Mac"
                                CallAccessStatus.LIMITED -> "Ringing on Mac · audio stays on phone"
                                CallAccessStatus.READY -> "Full call controls active · audio stays on phone"
                            },
                            isError = callStatus == "Needs attention",
                            checked = state.calls != CallAccessStatus.OFF,
                            onCheckedChange = onSetCallsEnabled,
                            action = "Allow call access".takeIf {
                                state.calls == CallAccessStatus.LIMITED
                            },
                            onAction = onGrantCallControl
                        )
                    }
                }

                if (state.transfers.isNotEmpty() || state.peerSupportsFiles) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            SectionTitle("Files", modifier = Modifier.weight(1f))
                            if (state.transfers.any { it.state.isFinished }) {
                                TextButton(
                                    onClick = onClearTransfers,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                                ) { Text("Clear") }
                            }
                        }
                        FilesCard(state, onCancelTransfer)
                    }
                }

                if (state.paired) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionTitle("Connection")
                        GlassSurface(
                            modifier = Modifier.fillMaxWidth(),
                            tone = GlassTone.Flat,
                            shape = MaterialTheme.shapes.medium,
                            cornerRadius = 18.dp
                        ) {
                            BluetoothItemRow(
                                state = state,
                                onEnable = onEnableBluetooth,
                                onConnectNow = onConnectBluetoothNow
                            )
                            InsetDivider()
                            ToggleItemRow(
                                icon = Icons.Outlined.Usb,
                                title = "Prefer USB",
                                subtitle = if (state.connectionPreference == ConnectionPreference.USB_FIRST)
                                    "Tries USB cable first, then Wi-Fi & Bluetooth"
                                else "Wi-Fi & Bluetooth first, USB as fallback",
                                isError = false,
                                checked = state.connectionPreference == ConnectionPreference.USB_FIRST,
                                onCheckedChange = onSetPreferUsb
                            )
                        }
                    }
                }

                PrivacyNote()
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (showManualPair) ManualPairSheet(onDismiss = { showManualPair = false }) { value ->
        if (onPair(value)) showManualPair = false
    }
    if (showUnpair) UnpairDialog(
        onDismiss = { showUnpair = false },
        onConfirm = { showUnpair = false; onUnpair() }
    )
}

@Composable
private fun InsetDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        thickness = 1.dp,
        color = LocalGlass.current.hairline
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DashboardTopBar(
    paired: Boolean,
    onUnpair: () -> Unit
) {
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = Color.Transparent,
            scrolledContainerColor = Color.Transparent,
            titleContentColor = MaterialTheme.colorScheme.onBackground
        ),
        title = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Image(
                    painter = painterResource(R.drawable.tennanova_icon),
                    contentDescription = null,
                    modifier = Modifier.size(30.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .border(1.dp, LocalGlass.current.hairlineStrong, RoundedCornerShape(9.dp))
                )
                Text(
                    "Tennanova",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        actions = {
            if (paired) {
                IconButton(onClick = onUnpair) {
                    Icon(
                        Icons.Outlined.LinkOff,
                        contentDescription = "Unpair Mac",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConnectionHero(
    state: MainUiState,
    onRetry: () -> Unit,
    onConnectBluetoothNow: () -> Unit
) {
    val (title, detail) = connectionCopy(state)
    val accent = connectionAccent(state.connection)
    val isConnecting = state.connection in setOf(
        ConnectionStatus.CONNECTING,
        ConnectionStatus.AUTHENTICATING,
        ConnectionStatus.DISCONNECTED
    ) && state.paired && state.listenerEnabled

    val transportBadge = when {
        state.connection != ConnectionStatus.CONNECTED -> null
        state.transport == ConnectionTransport.USB -> "USB" to Icons.Outlined.Usb
        state.transport == ConnectionTransport.BLUETOOTH -> "Bluetooth" to Icons.Outlined.Bluetooth
        else -> "Wi-Fi" to Icons.Outlined.Wifi
    }

    val canReconnect = state.paired &&
        state.listenerEnabled &&
        state.connection in setOf(ConnectionStatus.DISCONNECTED, ConnectionStatus.CONNECTING)

    val canBluetoothNow = state.bluetoothSupported &&
        state.bluetoothPermissionGranted &&
        state.bluetoothEnabled &&
        state.paired &&
        state.connectionServiceRunning &&
        state.transport == ConnectionTransport.NONE &&
        state.connection in setOf(ConnectionStatus.DISCONNECTED, ConnectionStatus.CONNECTING) &&
        !state.manualBluetoothAttemptActive

    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        tone = GlassTone.Raised,
        cornerRadius = 22.dp,
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            StatusHeadline(
                title = title,
                accent = accent,
                pulsing = isConnecting,
                modifier = Modifier.weight(1f)
            )
            if (transportBadge != null) {
                StatusPill(
                    label = transportBadge.first,
                    tint = LocalGlass.current.connected,
                    icon = transportBadge.second
                )
            }
        }

        if (state.paired) {
            val macLabel = state.macName ?: state.host
            if (!macLabel.isNullOrBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        Icons.Outlined.Devices,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        macLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Text(
            detail,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (state.connection == ConnectionStatus.CONNECTED) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 2.dp)
            ) {
                CapabilityChip(
                    Icons.Outlined.Notifications, "Notifications", state.listenerEnabled
                )
                CapabilityChip(
                    Icons.Outlined.ContentCopy, "Clipboard",
                    state.clipboard == ClipboardAccessStatus.READY
                )
                if (state.peerSupportsImages) {
                    CapabilityChip(
                        Icons.Outlined.Image, "Images",
                        state.clipboard == ClipboardAccessStatus.READY
                    )
                }
                CapabilityChip(
                    Icons.Outlined.Call, "Calls", state.calls != CallAccessStatus.OFF
                )
                if (state.peerSupportsFiles) {
                    CapabilityChip(Icons.Outlined.FolderOpen, "Files", true)
                }
            }
        } else if (canReconnect) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 2.dp)
            ) {
                FilledTonalButton(
                    onClick = onRetry,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Reconnect")
                }
                if (canBluetoothNow) {
                    TextButton(
                        onClick = onConnectBluetoothNow,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Icon(Icons.Outlined.Bluetooth, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(4.dp))
                        Text("Try Bluetooth")
                    }
                }
            }
        }
    }
}

@Composable
private fun ActivityBanner(state: MainUiState) {
    val isError = state.error != null
    val message = state.error ?: state.message ?: state.lastTransfer.orEmpty()
    val tint = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(tint.copy(alpha = 0.10f))
            .border(1.dp, tint.copy(alpha = 0.20f), RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            message,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun SetupItemRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    isError: Boolean,
    onAction: () -> Unit
) {
    val tint = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        IconBadge(icon = icon, tint = tint)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        FilledTonalButton(
            onClick = onAction,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
        ) {
            Text("Enable")
        }
    }
}

@Composable
private fun ToggleItemRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    isError: Boolean,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    action: String? = null,
    onAction: () -> Unit = {}
) {
    val tint = when {
        isError -> MaterialTheme.colorScheme.error
        checked -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        IconBadge(icon = icon, tint = tint)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (action != null) {
                TextButton(
                    onClick = onAction,
                    contentPadding = PaddingValues(horizontal = 0.dp, vertical = 2.dp)
                ) { Text(action) }
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                uncheckedTrackColor = LocalGlass.current.panelSunk,
                uncheckedBorderColor = LocalGlass.current.hairlineStrong
            )
        )
    }
}

@Composable
private fun MirrorRow(
    state: MainUiState,
    onStart: () -> Unit,
    onStop: () -> Unit
) {
    val active = state.mirror.isActive
    val awaitingApproval = state.mirror.phase == MirrorPhase.APPROVAL_REQUIRED
    val local = state.transport == ConnectionTransport.LAN ||
        state.transport == ConnectionTransport.USB
    val detail = when (state.mirror.phase) {
        MirrorPhase.APPROVAL_REQUIRED -> "Approve screen-sharing prompt to continue"
        MirrorPhase.STARTING -> "Starting video stream…"
        MirrorPhase.STREAMING -> if (state.mirror.controlAvailable)
            "Streaming · Mac can view and control"
        else "Streaming · view only"
        MirrorPhase.ERROR -> when (state.mirror.reason) {
            "not_local" -> "Requires Wi-Fi or USB (not Bluetooth)"
            "permission_denied" -> "Screen-sharing approval declined"
            else -> "Could not start mirroring"
        }
        else -> if (local) "Share your screen to your Mac" else "Connect via Wi-Fi or USB to mirror"
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        IconBadge(
            icon = Icons.Outlined.Devices,
            tint = if (active) LocalGlass.current.connected else MaterialTheme.colorScheme.primary
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                "Screen mirroring",
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium
            )
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Button(
            onClick = if (active && !awaitingApproval) onStop else onStart,
            enabled = active || (state.peerSupportsMirror && local),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)
        ) {
            Text(when {
                awaitingApproval -> "Approve"
                active -> "Stop"
                else -> "Start"
            })
        }
    }
}

@Composable
private fun BluetoothItemRow(
    state: MainUiState,
    onEnable: () -> Unit,
    onConnectNow: () -> Unit
) {
    val detail = when {
        !state.bluetoothSupported -> "Not supported on this phone"
        !state.bluetoothPermissionGranted -> "Allow Nearby Devices for isolated Wi-Fi"
        !state.bluetoothEnabled -> "Turn on Bluetooth for Wi-Fi fallback"
        state.manualBluetoothAttemptActive -> "Scanning nearby for your Mac…"
        state.connection == ConnectionStatus.CONNECTED &&
            state.transport == ConnectionTransport.BLUETOOTH -> "Active connection"
        else -> "Ready for isolated public Wi-Fi"
    }
    val needsEnable = state.bluetoothSupported &&
        (!state.bluetoothPermissionGranted || !state.bluetoothEnabled)
    val canConnectNow = state.bluetoothSupported &&
        state.bluetoothPermissionGranted &&
        state.bluetoothEnabled &&
        state.paired &&
        state.connectionServiceRunning &&
        state.transport == ConnectionTransport.NONE &&
        state.connection in setOf(ConnectionStatus.DISCONNECTED, ConnectionStatus.CONNECTING)
    val actionLabel = when {
        needsEnable -> "Enable"
        state.manualBluetoothAttemptActive -> "Scanning…"
        canConnectNow -> "Connect"
        else -> null
    }
    val active = state.connection == ConnectionStatus.CONNECTED &&
        state.transport == ConnectionTransport.BLUETOOTH
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        IconBadge(
            icon = Icons.Outlined.Bluetooth,
            tint = if (active) LocalGlass.current.connected
            else if (needsEnable) MaterialTheme.colorScheme.tertiary
            else MaterialTheme.colorScheme.primary
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                "Bluetooth fallback",
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium
            )
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (actionLabel != null) {
            TextButton(
                onClick = if (needsEnable) onEnable else onConnectNow,
                enabled = !state.manualBluetoothAttemptActive
            ) { Text(actionLabel) }
        }
    }
}

@Composable
private fun connectionAccent(status: ConnectionStatus): Color = when (status) {
    ConnectionStatus.CONNECTED -> LocalGlass.current.connected
    ConnectionStatus.CONNECTING,
    ConnectionStatus.AUTHENTICATING,
    ConnectionStatus.DISCONNECTED -> MaterialTheme.colorScheme.tertiary
    ConnectionStatus.PIN_MISMATCH,
    ConnectionStatus.AUTH_FAILED -> MaterialTheme.colorScheme.error
    ConnectionStatus.UNPAIRED -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
private fun CapabilityChip(icon: ImageVector, label: String, active: Boolean) {
    val tint = if (active) MaterialTheme.colorScheme.primary
    else MaterialTheme.colorScheme.onSurfaceVariant
    val bg = if (active) tint.copy(alpha = 0.11f) else LocalGlass.current.panelSunk
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .border(
                1.dp,
                if (active) tint.copy(alpha = 0.22f) else LocalGlass.current.hairline,
                CircleShape
            )
            .padding(horizontal = 10.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp), tint = tint)
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = tint
        )
    }
}

@Composable
private fun PairingCard(onScan: () -> Unit, onManual: () -> Unit) {
    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        tone = GlassTone.Raised,
        cornerRadius = 22.dp,
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            "Connect your Mac",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            "Open Tennanova on your Mac, then scan its QR code.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Button(
            onClick = onScan,
            modifier = Modifier.fillMaxWidth().height(48.dp)
        ) {
            Icon(Icons.Outlined.QrCodeScanner, null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.size(8.dp))
            Text("Scan pairing code")
        }
        TextButton(onClick = onManual, modifier = Modifier.fillMaxWidth()) {
            Text("Enter code manually")
        }
    }
}

@Composable
private fun PrivacyNote() {
    Text(
        "Local-only sync over your Wi-Fi, Bluetooth, or USB. Nothing is sent to the cloud.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
    )
}

@Composable
private fun FilesCard(state: MainUiState, onCancel: (String) -> Unit) {
    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        tone = GlassTone.Flat,
        shape = MaterialTheme.shapes.medium,
        cornerRadius = 18.dp
    ) {
        if (state.transfers.isEmpty()) {
            val (title, detail) = filesCopy(state)
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                IconBadge(
                    icon = Icons.Outlined.FolderOpen,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            state.transfers.forEachIndexed { index, item ->
                TransferRow(item, onCancel)
                if (index != state.transfers.lastIndex) InsetDivider()
            }
        }
    }
}

@Composable
private fun TransferRow(item: TransferItem, onCancel: (String) -> Unit) {
    val outgoing = item.direction == TransferDirection.TO_MAC
    val tint = when (item.state) {
        TransferState.FAILED, TransferState.CANCELLED -> MaterialTheme.colorScheme.error
        TransferState.COMPLETED -> LocalGlass.current.connected
        else -> MaterialTheme.colorScheme.primary
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        IconBadge(
            icon = if (outgoing) Icons.Outlined.UploadFile else Icons.Outlined.Download,
            tint = tint
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                item.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                transferStatusLine(item),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!item.state.isFinished) {
                LinearProgressIndicator(
                    progress = { item.fraction },
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                    strokeCap = StrokeCap.Round
                )
            }
        }
        if (!item.state.isFinished) {
            TextButton(onClick = { onCancel(item.id) }) { Text("Stop") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ManualPairSheet(onDismiss: () -> Unit, onPair: (String) -> Unit) {
    var value by rememberSaveable { mutableStateOf("") }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        scrimColor = MaterialTheme.colorScheme.scrim.copy(alpha = 0.4f)
    ) {
        Column(
            Modifier.fillMaxWidth()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                "Enter pairing code",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                "Paste the code copied from the Tennanova Mac app.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text("Pairing code") },
                minLines = 4,
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = LocalGlass.current.panelSunk,
                    focusedContainerColor = LocalGlass.current.panelSunk,
                    unfocusedBorderColor = LocalGlass.current.hairlineStrong,
                    focusedBorderColor = MaterialTheme.colorScheme.primary
                ),
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = { onPair(value) },
                enabled = value.isNotBlank(),
                modifier = Modifier.fillMaxWidth().height(48.dp)
            ) { Text("Pair securely") }
        }
    }
}

@Composable
private fun UnpairDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                Icons.Outlined.LinkOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error
            )
        },
        title = { Text("Unpair this Mac?") },
        text = { Text("Notification and clipboard syncing will stop until you pair again.") },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.error
                )
            ) { Text("Unpair") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
        containerColor = MaterialTheme.colorScheme.surface
    )
}

/** Internal transport phases intentionally collapse to one calm, user-facing state. */
internal fun connectionCopy(state: MainUiState): Pair<String, String> {
    if (state.paired && !state.listenerEnabled) {
        return "Connection paused" to
            "Enable notification access so Android can run the Mac connection service."
    }
    if (state.paired && !state.connectionServiceRunning &&
        state.connection !in setOf(
            ConnectionStatus.CONNECTED,
            ConnectionStatus.AUTH_FAILED,
            ConnectionStatus.PIN_MISMATCH
        )) {
        return "Starting connection…" to
            "Waiting for Android to start the Tennanova connection service."
    }
    return when (state.connection) {
        ConnectionStatus.CONNECTED -> when (state.transport) {
            ConnectionTransport.BLUETOOTH ->
                "Connected over Bluetooth" to
                    "Nearby sync stays direct even when public Wi-Fi isolates devices."
            ConnectionTransport.USB ->
                "Connected by USB" to "Your phone and Mac are in sync over the cable."
            else ->
                "Connected" to "Your phone and Mac are in sync."
        }
        ConnectionStatus.CONNECTING,
        ConnectionStatus.AUTHENTICATING,
        ConnectionStatus.DISCONNECTED -> if (state.pairingConfirmed) {
            "Reconnecting…" to "Searching nearby Wi-Fi, Bluetooth, and USB for your paired Mac."
        } else {
            "Finishing pairing…" to "Searching nearby Wi-Fi, Bluetooth, and USB for your Mac."
        }
        ConnectionStatus.PIN_MISMATCH ->
            "Mac identity changed" to "Re-pair before syncing again."
        ConnectionStatus.AUTH_FAILED ->
            "Pairing rejected" to "Scan a fresh code from the Mac."
        ConnectionStatus.UNPAIRED ->
            "Pair your Mac" to "Connect once to sync notifications, text and images."
    }
}

internal fun smsCopy(state: MainUiState): Pair<String, String> = when (state.sms) {
    SmsAccessStatus.OFF -> "Off" to
        "Turn this on to read and send your texts from your Mac. Real conversations with " +
        "their history, not just notifications."
    SmsAccessStatus.NEEDS_PERMISSION -> "Needs access" to
        "Allow Tennanova to read and send SMS, and to see your contacts so names travel " +
        "with the numbers."
    SmsAccessStatus.READY -> "On" to if (state.smsThreadCount > 0)
        "${state.smsThreadCount} conversations are on your Mac. Text messages only — " +
        "picture messages stay on the phone."
    else "Your texts will appear on your Mac. Text messages only — picture messages " +
        "stay on the phone."
    SmsAccessStatus.ERROR -> "Needs attention" to
        "Tennanova could not read this phone's messages. Check its permissions in Settings."
}

internal fun callsCopy(state: MainUiState): Pair<String, String> = when (state.calls) {
    CallAccessStatus.OFF -> "Off" to
        "Turn this on to see who is calling on your Mac and pick up from there. Phone " +
        "calls and app calls like WhatsApp and Signal both."
    CallAccessStatus.LIMITED -> "On" to
        "Calls appear on your Mac with your dialer's own Answer and Decline buttons. " +
        "Allow call access as well and Tennanova can answer even the dialers that offer " +
        "none. Either way the audio stays on this phone."
    CallAccessStatus.READY -> "On" to
        "Calls ring on your Mac, and answering, declining and hanging up all work from " +
        "there. The audio stays on this phone — Android lets no app carry it away."
}

internal fun clipboardCopy(state: MainUiState): Pair<String, String> = when (state.clipboard) {
    ClipboardAccessStatus.READY -> "Ready" to if (state.peerSupportsImages)
        "Text and single images sync in both directions while your Mac is connected."
    else "Text sync is ready. Update the Mac app to enable image sync."
    ClipboardAccessStatus.NEEDS_ACCESSIBILITY -> "Needs access" to
        "Enable Tennanova clipboard sync once in Accessibility settings. No Shizuku or reboot setup is needed."
    ClipboardAccessStatus.ERROR -> "Needs attention" to
        (state.clipboardError ?: "Clipboard capture failed. Review Accessibility access and try copying again.")
}

internal fun transferStatusLine(item: TransferItem): String = when (item.state) {
    TransferState.QUEUED -> "Waiting its turn"
    TransferState.PREPARING -> "Preparing…"
    TransferState.OFFERED -> "Waiting for the Mac"
    TransferState.ACTIVE ->
        "${formatBytes(item.transferred)} of ${formatBytes(item.bytes)} · " +
            "${(item.fraction * 100).toInt()}%"
    TransferState.PAUSED -> item.detail ?: "Paused — it will continue when you reconnect"
    TransferState.VERIFYING -> "Checking it arrived intact…"
    TransferState.COMPLETED ->
        if (item.direction == TransferDirection.TO_MAC) "Sent · ${formatBytes(item.bytes)}"
        else item.detail ?: "Saved to Downloads"
    TransferState.CANCELLED -> "Cancelled"
    TransferState.FAILED -> item.detail ?: "Failed"
}

internal fun filesCopy(state: MainUiState): Pair<String, String> = when {
    !state.peerSupportsFiles ->
        "Files" to "Update the Mac app to send and receive files."
    else ->
        "Files" to "Share anything to Tennanova to send it to your Mac. " +
            "Files from the Mac land in Downloads."
}

internal fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.1f GB".format(bytes / 1_000_000_000.0)
    bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1_000_000.0)
    bytes >= 1_000 -> "%.1f KB".format(bytes / 1_000.0)
    else -> "$bytes B"
}

@Composable
internal fun SharedImageChoice(
    onClipboard: () -> Unit,
    onFile: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Send this image how?") },
        text = {
            Text(
                "Copying puts it on the Mac's clipboard, ready to paste. " +
                    "Sending saves it to the Mac's Downloads folder."
            )
        },
        confirmButton = { TextButton(onClick = onFile) { Text("Send as a file") } },
        dismissButton = { TextButton(onClick = onClipboard) { Text("Copy to clipboard") } },
        containerColor = MaterialTheme.colorScheme.surface
    )
}
