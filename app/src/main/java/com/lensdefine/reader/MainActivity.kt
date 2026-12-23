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
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.lensdefine.reader.dat.SessionUiState
import com.lensdefine.reader.hud.ReaderHudState
import com.lensdefine.reader.service.ReaderForegroundService
import com.lensdefine.reader.ui.theme.MetadisplaybookreaderTheme
import com.meta.wearable.dat.core.Wearables
import com.meta.wearable.dat.core.session.DeviceSessionState
import com.meta.wearable.dat.core.types.DatResult
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionError
import com.meta.wearable.dat.core.types.PermissionStatus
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
                        onGlassesCameraPermissionResult = { result ->
                            sessionManager.onGlassesCameraPermissionResult(result)
                        },
                        onEnableMock = { sessionManager.enableMockRayBanDisplay() },
                        onDisableMock = { sessionManager.disableMockDevice() },
                        onPickMockPhoto = { uri -> sessionManager.setMockCapturedPhoto(uri) },
                        onConnectDisplay = { sessionManager.connectDisplaySession() },
                        onDisconnectDisplay = { sessionManager.disconnectDisplaySession() },
                        onHudDefine = { sessionManager.triggerDefine() },
                        onHudDone = { sessionManager.dismissToReady() },
                        onHudVoiceFix = { sessionManager.triggerVoiceFix() },
                        onHudRetry = { sessionManager.triggerRetry() },
                        onSampleDefinition = { sessionManager.showSampleDefinition() },
                        onSampleError = { sessionManager.showSampleError() },
                        onRequestBatteryExemption = { requestBatteryOptimizationExemption() },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        sessionManager.refreshGlassesCameraPermission()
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CompanionDashboard(
    state: SessionUiState,
    modifier: Modifier = Modifier,
    onStartService: () -> Unit,
    onStopService: () -> Unit,
    onRegister: () -> Unit,
    onUnregister: () -> Unit,
    onGlassesCameraPermissionResult: (DatResult<PermissionStatus, PermissionError>) -> Unit,
    onEnableMock: () -> Unit,
    onDisableMock: () -> Unit,
    onPickMockPhoto: (Uri) -> Unit,
    onConnectDisplay: () -> Unit,
    onDisconnectDisplay: () -> Unit,
    onHudDefine: () -> Unit,
    onHudDone: () -> Unit,
    onHudVoiceFix: () -> Unit,
    onHudRetry: () -> Unit,
    onSampleDefinition: () -> Unit,
    onSampleError: () -> Unit,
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

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            onPickMockPhoto(uri)
        }
    }

    val glassesCameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = Wearables.RequestPermissionContract(),
    ) { result ->
        onGlassesCameraPermissionResult(result)
    }

    val isSessionActive = state.sessionState == DeviceSessionState.STARTING ||
        state.sessionState == DeviceSessionState.STARTED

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
            text = "Meta Ray-Ban Display Companion (Milestone 4)",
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
            Text("Glasses Camera Permission: ${if (state.glassesCameraGranted) "Granted" else "Not Granted"}")
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onRegister,
                    enabled = state.sdkInitialized && state.registrationState != RegistrationState.REGISTERED,
                ) {
                    Text("Register")
                }
                Button(
                    onClick = { glassesCameraPermissionLauncher.launch(Permission.CAMERA) },
                    enabled = state.sdkInitialized &&
                        state.registrationState == RegistrationState.REGISTERED &&
                        !state.glassesCameraGranted,
                ) {
                    Text("Grant Glasses Camera")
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
            Text(
                text = "Mock Camera Photo: ${state.mockPhotoSourceLabel}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onEnableMock,
                    enabled = !state.mockPaired,
                ) {
                    Text("Pair Mock Ray-Ban Display")
                }
                OutlinedButton(
                    onClick = {
                        photoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        )
                    },
                    enabled = state.mockPaired,
                ) {
                    Text("Pick Mock Book Photo")
                }
                OutlinedButton(
                    onClick = onDisableMock,
                    enabled = state.mockEnabled,
                ) {
                    Text("Disable Mock")
                }
            }
        }

        SectionCard(title = "5. 600×600 HUD Display & Preview") {
            Text("DeviceSession: ${state.sessionState.name} | Display: ${state.displayState.name}")
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onConnectDisplay,
                    enabled = state.sdkInitialized && state.devices.isNotEmpty() && !isSessionActive,
                ) {
                    Text("Connect HUD")
                }
                OutlinedButton(
                    onClick = onDisconnectDisplay,
                    enabled = isSessionActive,
                ) {
                    Text("Disconnect HUD")
                }
                OutlinedButton(
                    onClick = onSampleDefinition,
                    enabled = isSessionActive,
                ) {
                    Text("Test Definition")
                }
                OutlinedButton(
                    onClick = onSampleError,
                    enabled = isSessionActive,
                ) {
                    Text("Test Error")
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            HudPreviewBox(
                hudState = state.hudState,
                onDefine = onHudDefine,
                onDone = onHudDone,
                onVoiceFix = onHudVoiceFix,
                onRetry = onHudRetry,
            )
        }

        SectionCard(title = "6. Capture-First Camera Output") {
            val bitmap = state.lastCapturedBitmap
            if (bitmap == null) {
                Text(
                    text = "No photo captured yet. Connect HUD and tap Define to trigger capturePhoto() + immediate stream close.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    text = "Captured ${bitmap.width}×${bitmap.height} in ${state.lastCaptureDurationMs ?: 0}ms (stream closed)",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = "Last captured glasses photo",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.Black),
                )
            }
        }

        SectionCard(title = "7. Pointed Word Super-Zoom") {
            val zoomBitmap = state.superZoomBitmap
            if (zoomBitmap == null) {
                Text(
                    text = "Capture a photo to see a super-zoomed crop with a green box around the detected word and a red/cyan fingertip marker.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                val wordHeader = buildString {
                    append(state.detectedWord ?: "None")
                    state.detectedPartOfSpeech?.takeIf { it.isNotBlank() }?.let { pos ->
                        append(" ($pos)")
                    }
                }
                Text(
                    text = wordHeader,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                state.detectedDefinition?.takeIf { it.isNotBlank() }?.let { def ->
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = def,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                state.detectionSummary?.let { summary ->
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Image(
                    bitmap = zoomBitmap.asImageBitmap(),
                    contentDescription = "Super-zoom of pointed word with highlight box",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(240.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.Black),
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Green box = selected word • Yellow = nearby OCR • Red/Cyan = fingertip & aim",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HudPreviewBox(
    hudState: ReaderHudState,
    onDefine: () -> Unit,
    onDone: () -> Unit,
    onVoiceFix: () -> Unit,
    onRetry: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .background(Color.Black, RoundedCornerShape(16.dp))
            .border(1.dp, Color(0xFF333333), RoundedCornerShape(16.dp))
            .padding(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (hudState) {
                ReaderHudState.Disconnected -> {
                    Text(
                        text = "HUD Disconnected",
                        color = Color(0xFF888888),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "Tap Connect HUD to open Display session",
                        color = Color(0xFF666666),
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                    )
                }

                ReaderHudState.Ready -> {
                    Text(
                        text = "LensDefine",
                        color = Color.White,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Point at a word, then pinch Define",
                        color = Color(0xFFBBBBBB),
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                    )
                    Button(onClick = onDefine) {
                        Text("Define")
                    }
                }

                ReaderHudState.Capturing -> {
                    Text(
                        text = "Capturing...",
                        color = Color.White,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Hold finger steady on word",
                        color = Color(0xFFBBBBBB),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedButton(onClick = onDone) {
                        Text("Done", color = Color.White)
                    }
                }

                ReaderHudState.Processing -> {
                    Text(
                        text = "Defining word...",
                        color = Color.White,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Analyzing captured photo",
                        color = Color(0xFFBBBBBB),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedButton(onClick = onDone) {
                        Text("Done", color = Color.White)
                    }
                }

                is ReaderHudState.Definition -> {
                    Text(
                        text = hudState.word,
                        color = Color.White,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    if (hudState.partOfSpeech.isNotBlank()) {
                        Text(
                            text = hudState.partOfSpeech,
                            color = Color(0xFF99CCFF),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                    Text(
                        text = hudState.summary,
                        color = Color.White,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(onClick = onDone) {
                            Text("Done")
                        }
                        OutlinedButton(onClick = onRetry) {
                            Text("Retry", color = Color.White)
                        }
                    }
                }

                ReaderHudState.ListeningVoiceFix -> {
                    Text(
                        text = "Voice Fix",
                        color = Color.White,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Say the word clearly...",
                        color = Color(0xFFBBBBBB),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onDone) {
                            Text("Done")
                        }
                        OutlinedButton(onClick = onRetry) {
                            Text("Retry", color = Color.White)
                        }
                    }
                }

                is ReaderHudState.Error -> {
                    Text(
                        text = "Couldn't read word",
                        color = Color(0xFFFF8A80),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = hudState.message,
                        color = Color(0xFFDDDDDD),
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(onClick = onRetry) {
                            Text("Retry")
                        }
                        OutlinedButton(onClick = onDone) {
                            Text("Done", color = Color.White)
                        }
                    }
                }
            }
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
