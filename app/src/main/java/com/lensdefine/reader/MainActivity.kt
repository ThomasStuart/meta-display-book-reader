package com.lensdefine.reader

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.lensdefine.reader.dat.SessionUiState
import com.lensdefine.reader.service.ReaderForegroundService
import com.lensdefine.reader.ui.theme.MetadisplaybookreaderTheme
import com.meta.wearable.dat.core.types.RegistrationState

class MainActivity : ComponentActivity() {

    private val sessionManager by lazy {
        (application as ReaderApplication).sessionManager
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sessionManager.handleCallbackIntent(intent)
        enableEdgeToEdge()

        setContent {
            MetadisplaybookreaderTheme {
                val state by sessionManager.uiState.collectAsState()
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    CompanionDashboard(
                        state = state,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                        onStartService = { ReaderForegroundService.start(this) },
                        onStopService = { ReaderForegroundService.stop(this) },
                        onRegister = { sessionManager.startRegistration(this) },
                        onUnregister = { sessionManager.startUnregistration(this) },
                        onEnableMock = { sessionManager.enableMockRayBanDisplay() },
                        onDisableMock = { sessionManager.disableMockDevice() },
                        onRequestBatteryExemption = { requestBatteryOptimizationExemption() },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        sessionManager.handleCallbackIntent(intent)
    }

    @SuppressLint("BatteryLife")
    private fun requestBatteryOptimizationExemption() {
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:$packageName")
        }
        startActivity(intent)
    }
}

@Composable
private fun CompanionDashboard(
    state: SessionUiState,
    modifier: Modifier = Modifier,
    onStartService: () -> Unit,
    onStopService: () -> Unit,
    onRegister: () -> Unit,
    onUnregister: () -> Unit,
    onEnableMock: () -> Unit,
    onDisableMock: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
) {
    val context = LocalContext.current
    val requiredPermissions = remember {
        arrayOf(
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.POST_NOTIFICATIONS,
        )
    }

    fun checkAllPermissionsGranted(): Boolean = requiredPermissions.all { perm ->
        ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
    }

    fun checkBatteryExempt(): Boolean {
        val pm = context.getSystemService(PowerManager::class.java)
        return pm?.isIgnoringBatteryOptimizations(context.packageName) == true
    }

    var permissionsGranted by remember { mutableStateOf(checkAllPermissionsGranted()) }
    var batteryExempt by remember { mutableStateOf(checkBatteryExempt()) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        permissionsGranted = checkAllPermissionsGranted()
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "LensDefine Book Reader",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = "Meta Ray-Ban Display Companion (Milestone 1)",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        SectionCard(title = "1. Permissions & Locked-Phone Power") {
            Text(
                text = "Bluetooth + Notifications: ${if (permissionsGranted) "Granted" else "Missing"}",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = "Battery Optimization Exemption: ${if (batteryExempt) "Exempt" else "Standard"}",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { permissionLauncher.launch(requiredPermissions) },
                    enabled = !permissionsGranted,
                ) {
                    Text("Grant Permissions")
                }
                OutlinedButton(
                    onClick = {
                        onRequestBatteryExemption()
                        batteryExempt = checkBatteryExempt()
                    },
                    enabled = !batteryExempt,
                ) {
                    Text("Ignore Battery Opt")
                }
            }
        }

        SectionCard(title = "2. Companion Foreground Service") {
            Text(
                text = "Status: ${if (state.serviceRunning) "Running" else "Stopped"}",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onStartService,
                    enabled = permissionsGranted && !state.serviceRunning,
                ) {
                    Text("Start Service")
                }
                OutlinedButton(
                    onClick = onStopService,
                    enabled = state.serviceRunning,
                ) {
                    Text("Stop Service")
                }
            }
        }

        SectionCard(title = "3. Meta Wearables DAT Session") {
            Text("SDK Initialized: ${state.sdkInitialized} (DevMode: ${state.isDevMode})")
            Text("Registration: ${state.registrationState.name}")
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onRegister,
                    enabled = state.sdkInitialized && state.registrationState != RegistrationState.REGISTERED,
                ) {
                    Text("Register")
                }
                OutlinedButton(
                    onClick = onUnregister,
                    enabled = state.sdkInitialized && state.registrationState == RegistrationState.REGISTERED,
                ) {
                    Text("Unregister")
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Discovered Devices (${state.devices.size}):",
                fontWeight = FontWeight.SemiBold,
            )
            if (state.devices.isEmpty()) {
                Text(
                    text = "None yet — connect glasses or enable MockDeviceKit below.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                state.devices.forEach { device ->
                    Text(
                        text = "• ${device.name} [${device.deviceType}] — ${device.linkState}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        SectionCard(title = "4. MockDeviceKit (Pre-Hardware)") {
            Text(
                text = "Mock Mode: ${if (state.mockEnabled) "Enabled" else "Off"} | Paired: ${state.mockPaired}",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onEnableMock,
                    enabled = !state.mockPaired,
                ) {
                    Text("Pair Mock Ray-Ban Display")
                }
                OutlinedButton(
                    onClick = onDisableMock,
                    enabled = state.mockEnabled,
                ) {
                    Text("Disable Mock")
                }
            }
        }

        SectionCard(title = "Latest Event") {
            Text(
                text = state.lastStatusMessage,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(modifier = Modifier.height(6.dp))
            content()
        }
    }
}
