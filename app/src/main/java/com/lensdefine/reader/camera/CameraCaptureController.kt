package com.lensdefine.reader.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import com.meta.wearable.dat.camera.Camera
import com.meta.wearable.dat.camera.addCamera
import com.meta.wearable.dat.camera.removeCamera
import com.meta.wearable.dat.camera.types.CameraState
import com.meta.wearable.dat.camera.types.PhotoData
import com.meta.wearable.dat.camera.types.StreamConfiguration
import com.meta.wearable.dat.camera.types.StreamState
import com.meta.wearable.dat.camera.types.VideoQuality
import com.meta.wearable.dat.core.session.DeviceSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

sealed interface CaptureOutcome {
    data class Success(
        val bitmap: Bitmap,
        val captureDurationMs: Long,
    ) : CaptureOutcome

    data class Failure(val reason: String) : CaptureOutcome
}

/**
 * Implements the Meta Ray-Ban Display capture-first camera flow:
 *   1. Attach camera capability (`DeviceSession.addCamera`)
 *   2. Start camera stream (`Camera.stream.start`)
 *   3. Wait for active stream, then call `capturePhoto()`
 *   4. ALWAYS stop stream & remove camera capability in `finally` so the privacy LED turns off
 *      immediately and glasses battery is preserved.
 */
class CameraCaptureController {
    private val captureMutex = Mutex()

    suspend fun captureSinglePhoto(session: DeviceSession): CaptureOutcome {
        if (!captureMutex.tryLock()) {
            return CaptureOutcome.Failure("Capture already in progress.")
        }

        val startMs = SystemClock.elapsedRealtime()
        var camera: Camera? = null

        return try {
            val addResult = session.addCamera(
                StreamConfiguration(videoQuality = VideoQuality.HIGH),
            )
            val cam = addResult.getOrNull()
                ?: return CaptureOutcome.Failure(
                    "Camera attach failed: ${addResult.errorOrNull() ?: addResult.exceptionOrNull()?.message}",
                )
            camera = cam

            // Wait for camera capability to enter STARTED
            withTimeout(CAMERA_START_TIMEOUT_MS) {
                cam.state.first { it == CameraState.STARTED }
            }

            // Start stream (required before capturePhoto())
            val streamStart = cam.stream.start()
            if (streamStart.isFailure) {
                return CaptureOutcome.Failure(
                    "Camera stream failed: ${streamStart.errorOrNull() ?: streamStart.exceptionOrNull()?.message}",
                )
            }

            withTimeout(STREAM_START_TIMEOUT_MS) {
                cam.stream.state.first { it == StreamState.STREAMING }
            }

            val photoResult = withTimeout(CAPTURE_TIMEOUT_MS) {
                cam.stream.capturePhoto()
            }
            val photoData = photoResult.getOrNull()
                ?: return CaptureOutcome.Failure(
                    "Photo capture failed: ${photoResult.errorOrNull() ?: photoResult.exceptionOrNull()?.message}",
                )

            val bitmap = decodePhotoData(photoData)
                ?: return CaptureOutcome.Failure("Failed to decode captured photo data.")

            CaptureOutcome.Success(
                bitmap = bitmap,
                captureDurationMs = SystemClock.elapsedRealtime() - startMs,
            )
        } catch (t: Throwable) {
            CaptureOutcome.Failure("Capture error: ${t.message ?: t::class.simpleName}")
        } finally {
            // Immediately close stream & remove camera capability so privacy LED turns off
            runCatching { camera?.stream?.stop() }
            runCatching { camera?.stop() }
            runCatching { session.removeCamera() }
            captureMutex.unlock()
        }
    }

    private suspend fun decodePhotoData(photoData: PhotoData): Bitmap? = withContext(Dispatchers.Default) {
        when (photoData) {
            is PhotoData.Bitmap -> photoData.bitmap
            is PhotoData.HEIC -> {
                val buffer = photoData.data.duplicate()
                buffer.rewind()
                val bytes = ByteArray(buffer.remaining())
                buffer.get(bytes)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }
        }
    }

    companion object {
        private const val CAMERA_START_TIMEOUT_MS = 5_000L
        private const val STREAM_START_TIMEOUT_MS = 6_000L
        private const val CAPTURE_TIMEOUT_MS = 8_000L
    }
}
