package com.lensdefine.reader.dat

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import com.lensdefine.reader.camera.CameraCaptureController
import com.lensdefine.reader.camera.CaptureOutcome
import com.lensdefine.reader.camera.SampleBookPhotoGenerator
import com.lensdefine.reader.hud.HudActions
import com.lensdefine.reader.hud.HudRenderer
import com.lensdefine.reader.hud.ReaderHudState
import com.meta.wearable.dat.core.Wearables
import com.meta.wearable.dat.core.selectors.AutoDeviceSelector
import com.meta.wearable.dat.core.session.DeviceSession
import com.meta.wearable.dat.core.session.DeviceSessionState
import com.meta.wearable.dat.core.types.DatResult
import com.meta.wearable.dat.core.types.DeviceIdentifier
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionError
import com.meta.wearable.dat.core.types.PermissionStatus
import com.meta.wearable.dat.core.types.RegistrationState
import com.meta.wearable.dat.display.Display
import com.meta.wearable.dat.display.addDisplay
import com.meta.wearable.dat.display.removeDisplay
import com.meta.wearable.dat.display.types.DisplayState
import com.meta.wearable.dat.mockdevice.MockDeviceKit
import com.meta.wearable.dat.mockdevice.api.GlassesModel
import com.meta.wearable.dat.mockdevice.api.MockDeviceKitInterface
import com.meta.wearable.dat.mockdevice.api.MockGlasses
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ConnectedDeviceSummary(
    val id: String,
    val name: String,
    val linkState: String,
    val deviceType: String,
)

data class SessionUiState(
    val sdkInitialized: Boolean = false,
    val isDevMode: Boolean = false,
    val registrationState: RegistrationState = RegistrationState.UNAVAILABLE,
    val glassesCameraGranted: Boolean = false,
    val devices: List<ConnectedDeviceSummary> = emptyList(),
    val mockEnabled: Boolean = false,
    val mockPaired: Boolean = false,
    val mockPhotoSourceLabel: String = "Default sample book page",
    val serviceRunning: Boolean = false,
    val sessionState: DeviceSessionState = DeviceSessionState.IDLE,
    val displayState: DisplayState = DisplayState.CLOSED,
    val hudState: ReaderHudState = ReaderHudState.Disconnected,
    val lastCapturedBitmap: Bitmap? = null,
    val lastCaptureDurationMs: Long? = null,
    val lastStatusMessage: String = "Not initialized",
)

class WearablesSessionManager(
    private val appContext: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _uiState = MutableStateFlow(SessionUiState())
    val uiState: StateFlow<SessionUiState> = _uiState.asStateFlow()

    private val cameraCaptureController = CameraCaptureController()

    private var mockDeviceKit: MockDeviceKitInterface? = null
    private var mockGlasses: MockGlasses? = null

    private var deviceSession: DeviceSession? = null
    private var display: Display? = null
    private var sessionObserverJob: Job? = null
    private var sessionErrorJob: Job? = null
    private var displayObserverJob: Job? = null
    private var deviceMetadataJobs: MutableList<Job> = mutableListOf()
    private var captureFlowJob: Job? = null

    private val hudActions = HudActions(
        onDefine = { triggerDefine() },
        onDone = { dismissToReady() },
        onVoiceFix = { triggerVoiceFix() },
        onRetry = { triggerRetry() },
    )

    fun initialize() {
        if (_uiState.value.sdkInitialized) return

        val result = Wearables.initialize(appContext)
        if (result.isSuccess) {
            _uiState.update {
                it.copy(
                    sdkInitialized = true,
                    isDevMode = Wearables.isDevMode,
                    lastStatusMessage = "DAT SDK initialized (devMode=${Wearables.isDevMode})",
                )
            }
            observeWearablesState()
        } else {
            val errorMsg = result.errorOrNull()?.toString()
                ?: result.exceptionOrNull()?.message
                ?: "Unknown initialization error"
            _uiState.update {
                it.copy(
                    sdkInitialized = false,
                    lastStatusMessage = "DAT SDK init failed: $errorMsg",
                )
            }
        }
    }

    private fun observeWearablesState() {
        scope.launch {
            Wearables.registrationState.collect { regState ->
                _uiState.update { it.copy(registrationState = regState) }
                if (regState == RegistrationState.REGISTERED) {
                    refreshGlassesCameraPermission()
                }
            }
        }

        scope.launch {
            Wearables.devices.collect { deviceIds ->
                deviceMetadataJobs.forEach { it.cancel() }
                deviceMetadataJobs.clear()

                val refreshDevices = {
                    val summaries = deviceIds.map { id -> buildDeviceSummary(id) }
                    _uiState.update { it.copy(devices = summaries) }
                }
                refreshDevices()

                deviceIds.forEach { id ->
                    Wearables.devicesMetadata[id]?.let { metadataFlow ->
                        val job = scope.launch {
                            metadataFlow.collect { refreshDevices() }
                        }
                        deviceMetadataJobs.add(job)
                    }
                }
            }
        }

        scope.launch {
            Wearables.registrationErrorStream.collect { error ->
                _uiState.update {
                    it.copy(lastStatusMessage = "Registration error: $error")
                }
            }
        }
    }

    private fun buildDeviceSummary(id: DeviceIdentifier): ConnectedDeviceSummary {
        val metadata = Wearables.devicesMetadata[id]?.value
        val extra = if (metadata != null) {
            "${metadata.linkState.name} | ${metadata.donState.name} | ${metadata.hingeState.name} | compat=${metadata.compatibility.name}"
        } else {
            "UNKNOWN"
        }
        return ConnectedDeviceSummary(
            id = id.toString(),
            name = metadata?.name ?: "Wearable Device",
            linkState = extra,
            deviceType = metadata?.deviceType?.name ?: "UNKNOWN",
        )
    }

    fun refreshGlassesCameraPermission() {
        if (!_uiState.value.sdkInitialized) return
        scope.launch {
            val result = Wearables.checkPermissionStatus(Permission.CAMERA)
            val granted = result.getOrNull() is PermissionStatus.Granted
            _uiState.update { it.copy(glassesCameraGranted = granted) }
            Log.d(TAG, "Glasses CAMERA permission granted=$granted")
        }
    }

    fun onGlassesCameraPermissionResult(result: DatResult<PermissionStatus, PermissionError>) {
        val status = result.getOrNull()
        if (status is PermissionStatus.Granted) {
            _uiState.update { it.copy(glassesCameraGranted = true) }
            updateStatus("Glasses camera permission granted.")
        } else {
            val err = result.errorOrNull()?.toString() ?: status?.toString() ?: "Denied"
            _uiState.update { it.copy(glassesCameraGranted = false) }
            updateStatus("Glasses camera permission denied: $err")
        }
    }

    fun startRegistration(activity: Activity) {
        if (!_uiState.value.sdkInitialized) {
            updateStatus("Initialize DAT SDK before registering.")
            return
        }
        Wearables.startRegistration(activity)
        updateStatus("Started Meta Wearables registration flow.")
    }

    fun startUnregistration(activity: Activity) {
        if (!_uiState.value.sdkInitialized) return
        Wearables.startUnregistration(activity)
        updateStatus("Started unregistration flow.")
    }

    fun handleCallbackIntent(intent: Intent?) {
        if (intent == null || !_uiState.value.sdkInitialized) return
        val result = Wearables.handleIntent(intent) { request ->
            updateStatus("Handled DAT callback: $request")
        }
        if (result.isFailure) {
            val error = result.errorOrNull()?.toString() ?: result.exceptionOrNull()?.message
            updateStatus("Callback intent error: $error")
        }
    }

    fun connectDisplaySession() {
        if (!_uiState.value.sdkInitialized) {
            updateStatus("DAT SDK not initialized.")
            return
        }
        if (deviceSession != null) {
            updateStatus("Display session already active.")
            return
        }

        val sessionResult = Wearables.createSession(AutoDeviceSelector())
        val session = sessionResult.getOrNull()
        if (session == null) {
            val err = sessionResult.errorOrNull()?.toString() ?: sessionResult.exceptionOrNull()?.message
            updateStatus("Failed to create DeviceSession: $err")
            return
        }

        deviceSession = session

        sessionObserverJob?.cancel()
        sessionObserverJob = scope.launch {
            session.state.collect { state ->
                Log.d(TAG, "DeviceSession state -> $state")
                _uiState.update { it.copy(sessionState = state) }
                if (state == DeviceSessionState.STARTED && display == null) {
                    attachDisplayCapability(session)
                } else if (state == DeviceSessionState.STOPPED) {
                    deviceSession = null
                    display = null
                    _uiState.update {
                        it.copy(
                            displayState = DisplayState.CLOSED,
                            hudState = ReaderHudState.Disconnected,
                        )
                    }
                }
            }
        }

        sessionErrorJob?.cancel()
        sessionErrorJob = scope.launch {
            session.errors.collect { err ->
                Log.e(TAG, "DeviceSession error: $err")
                updateStatus("DeviceSession error: $err")
            }
        }

        session.start()
        updateStatus("Starting DeviceSession (waiting for STARTED before attaching Display)...")
    }

    private fun attachDisplayCapability(session: DeviceSession) {
        val displayResult = session.addDisplay()
        val disp = displayResult.getOrNull()
        if (disp == null) {
            val err = displayResult.errorOrNull()?.toString() ?: displayResult.exceptionOrNull()?.message
            updateStatus("Failed to attach Display capability: $err")
            return
        }

        display = disp
        displayObserverJob?.cancel()
        displayObserverJob = scope.launch {
            disp.state.collect { dState ->
                _uiState.update { it.copy(displayState = dState) }
                if (dState == DisplayState.STARTED) {
                    transitionHud(ReaderHudState.Ready)
                } else if (dState == DisplayState.STOPPED || dState == DisplayState.CLOSED) {
                    _uiState.update { it.copy(hudState = ReaderHudState.Disconnected) }
                }
            }
        }
        updateStatus("Display capability attached; waiting for Display STARTED...")
    }

    fun disconnectDisplaySession() {
        captureFlowJob?.cancel()
        sessionObserverJob?.cancel()
        sessionErrorJob?.cancel()
        displayObserverJob?.cancel()

        val currentDisplay = display
        val currentSession = deviceSession
        display = null
        deviceSession = null

        currentDisplay?.stop()
        currentSession?.removeDisplay()
        currentSession?.stop()

        _uiState.update {
            it.copy(
                sessionState = DeviceSessionState.STOPPED,
                displayState = DisplayState.CLOSED,
                hudState = ReaderHudState.Disconnected,
                lastStatusMessage = "Display session disconnected.",
            )
        }
    }

    /**
     * Runs the capture-first camera flow on the active DeviceSession:
     *   HUD Capturing -> addCamera -> stream.start -> capturePhoto -> immediate stream close ->
     *   HUD Processing -> (Milestone 4 vision+OCR+dictionary hook) -> HUD Definition / Error.
     */
    fun triggerDefine() {
        val session = deviceSession
        if (session == null || _uiState.value.sessionState != DeviceSessionState.STARTED) {
            transitionHud(ReaderHudState.Error("Connect HUD session before capturing."))
            return
        }

        captureFlowJob?.cancel()
        captureFlowJob = scope.launch {
            val permCheck = Wearables.checkPermissionStatus(Permission.CAMERA)
            val isGranted = permCheck.getOrNull() is PermissionStatus.Granted
            _uiState.update { it.copy(glassesCameraGranted = isGranted) }
            if (!isGranted) {
                val msg = "Grant Glasses Camera permission in Card 3 first."
                updateStatus(msg)
                transitionHud(ReaderHudState.Error(msg))
                return@launch
            }

            transitionHud(ReaderHudState.Capturing)

            when (val outcome = cameraCaptureController.captureSinglePhoto(session)) {
                is CaptureOutcome.Success -> {
                    _uiState.update {
                        it.copy(
                            lastCapturedBitmap = outcome.bitmap,
                            lastCaptureDurationMs = outcome.captureDurationMs,
                            lastStatusMessage = "Captured ${outcome.bitmap.width}×${outcome.bitmap.height} photo in ${outcome.captureDurationMs}ms (stream closed, LED off).",
                        )
                    }
                    processCapturedBitmap(outcome.bitmap)
                }

                is CaptureOutcome.Failure -> {
                    updateStatus(outcome.reason)
                    transitionHud(ReaderHudState.Error(outcome.reason))
                }
            }
        }
    }

    /**
     * Milestone 4 hook: will run MediaPipe Hands fingertip detection -> ROI crop ->
     * ML Kit OCR -> Offline Dictionary lookup on [bitmap].
     */
    private suspend fun processCapturedBitmap(bitmap: Bitmap) {
        transitionHud(ReaderHudState.Processing)
        delay(300)
        transitionHud(
            ReaderHudState.Definition(
                word = "ephemeral",
                partOfSpeech = "adjective",
                summary = "Lasting for a very short time; transitory. (Captured ${bitmap.width}×${bitmap.height})",
            ),
        )
    }

    fun dismissToReady() {
        captureFlowJob?.cancel()
        transitionHud(ReaderHudState.Ready)
    }

    fun triggerVoiceFix() {
        captureFlowJob?.cancel()
        transitionHud(ReaderHudState.ListeningVoiceFix)
    }

    fun triggerRetry() {
        triggerDefine()
    }

    fun showSampleDefinition() {
        captureFlowJob?.cancel()
        transitionHud(
            ReaderHudState.Definition(
                word = "perspicacious",
                partOfSpeech = "adjective",
                summary = "Having a ready insight into and understanding of things.",
            ),
        )
    }

    fun showSampleError() {
        captureFlowJob?.cancel()
        transitionHud(ReaderHudState.Error("Point closer to a single word and hold steady."))
    }

    private fun transitionHud(newState: ReaderHudState) {
        _uiState.update { it.copy(hudState = newState) }
        val activeDisplay = display ?: return
        if (_uiState.value.displayState != DisplayState.STARTED) return

        scope.launch {
            val result = HudRenderer.render(activeDisplay, newState, hudActions)
            if (result.isSuccess) {
                updateStatus("HUD rendered: ${newState::class.simpleName}")
            } else {
                val err = result.errorOrNull()?.toString() ?: result.exceptionOrNull()?.message
                updateStatus("HUD sendContent failed: $err")
            }
        }
    }

    fun enableMockRayBanDisplay() {
        val kit = mockDeviceKit ?: MockDeviceKit.getInstance(appContext).also {
            mockDeviceKit = it
        }
        if (!kit.isEnabled) {
            kit.enable()
        }
        kit.setRegistrationResult(true)
        kit.permissions.set(Permission.CAMERA, PermissionStatus.Granted)
        kit.permissions.set(Permission.MICROPHONE, PermissionStatus.Granted)

        val pairResult = kit.pairGlasses(GlassesModel.META_RAYBAN_DISPLAY)
        val glasses = pairResult.getOrNull()
        if (glasses != null) {
            mockGlasses = glasses
            val sampleUri = SampleBookPhotoGenerator.ensureSampleBookPhotoUri(appContext)
            glasses.services.camera.setCapturedImage(sampleUri)
            glasses.powerOn()
            glasses.unfold()
            glasses.don()
            _uiState.update {
                it.copy(
                    mockEnabled = true,
                    mockPaired = true,
                    glassesCameraGranted = true,
                    mockPhotoSourceLabel = "Built-in sample book page",
                    lastStatusMessage = "Mock Meta Ray-Ban Display paired with sample book photo & camera permission granted.",
                )
            }
        } else {
            val err = pairResult.errorOrNull()?.toString() ?: pairResult.exceptionOrNull()?.message
            _uiState.update {
                it.copy(
                    mockEnabled = kit.isEnabled,
                    mockPaired = false,
                    lastStatusMessage = "Mock pair failed: $err",
                )
            }
        }
    }

    fun setMockCapturedPhoto(uri: Uri) {
        val glasses = mockGlasses
        if (glasses == null) {
            updateStatus("Pair Mock Ray-Ban Display first before injecting a photo.")
            return
        }
        glasses.services.camera.setCapturedImage(uri)
        val label = uri.lastPathSegment ?: "Gallery photo"
        _uiState.update {
            it.copy(
                mockPhotoSourceLabel = label,
                lastStatusMessage = "Injected gallery photo into MockCameraKit: $label",
            )
        }
    }

    fun disableMockDevice() {
        disconnectDisplaySession()
        val kit = mockDeviceKit ?: return
        mockGlasses?.let { glasses ->
            glasses.doff()
            glasses.powerOff()
            kit.unpairDevice(glasses)
        }
        mockGlasses = null
        kit.disable()
        _uiState.update {
            it.copy(
                mockEnabled = false,
                mockPaired = false,
                lastCapturedBitmap = null,
                lastCaptureDurationMs = null,
                lastStatusMessage = "MockDeviceKit disabled.",
            )
        }
    }

    fun setServiceRunning(running: Boolean) {
        _uiState.update {
            it.copy(
                serviceRunning = running,
                lastStatusMessage = if (running) {
                    "Foreground service running (locked-phone ready)."
                } else {
                    "Foreground service stopped."
                },
            )
        }
    }

    private fun updateStatus(message: String) {
        Log.i(TAG, message)
        _uiState.update { it.copy(lastStatusMessage = message) }
    }

    companion object {
        private const val TAG = "LensDefineDAT"
    }
}
