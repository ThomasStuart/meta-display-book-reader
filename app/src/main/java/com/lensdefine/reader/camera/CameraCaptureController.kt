package com.lensdefine.reader.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.os.SystemClock
import android.util.Log
import com.meta.wearable.dat.camera.Camera
import com.meta.wearable.dat.camera.addCamera
import com.meta.wearable.dat.camera.photo.Photo
import com.meta.wearable.dat.camera.photo.types.PhotoQuality
import com.meta.wearable.dat.camera.photo.types.PhotoResolution
import com.meta.wearable.dat.camera.photo.types.PhotoState
import com.meta.wearable.dat.camera.removeCamera
import com.meta.wearable.dat.camera.types.CameraState
import com.meta.wearable.dat.camera.types.PhotoData
import com.meta.wearable.dat.camera.types.StreamConfiguration
import com.meta.wearable.dat.camera.types.StreamState
import com.meta.wearable.dat.camera.types.VideoQuality
import com.meta.wearable.dat.core.session.DeviceSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayInputStream

sealed interface CaptureOutcome {
    data class Success(
        val bitmap: Bitmap,
        val captureDurationMs: Long,
        val source: String,
    ) : CaptureOutcome

    data class Failure(val reason: String) : CaptureOutcome
}

/**
 * Implements the Meta Ray-Ban Display capture-first camera flow:
 *   1. Attach camera capability (`DeviceSession.addCamera`)
 *   2. Start camera stream (`Camera.stream.start`) -> wait for STREAMING -> `capturePhoto()`
 *   3. ALWAYS stop stream, stop camera, & remove camera capability in `finally` so the privacy LED
 *      turns off immediately and glasses battery is preserved.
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
            var addResult = session.addCamera(
                StreamConfiguration(videoQuality = VideoQuality.HIGH),
            )
            // If a previous camera capability wasn't fully cleared on the glasses, remove and retry once
            if (addResult.isFailure) {
                Log.w(TAG, "First addCamera failed (${addResult.errorOrNull()}); clearing and retrying once")
                runCatching { session.removeCamera() }
                delay(350)
                addResult = session.addCamera(
                    StreamConfiguration(videoQuality = VideoQuality.HIGH),
                )
            }
            val cam = addResult.getOrNull()
                ?: return CaptureOutcome.Failure(
                    "Camera attach failed: ${addResult.errorOrNull() ?: addResult.exceptionOrNull()?.message}",
                )
            camera = cam

            withTimeout(CAMERA_START_TIMEOUT_MS) {
                cam.state.first { it == CameraState.STARTED }
            }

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
                source = "Stream Capture",
            )
        } catch (t: Throwable) {
            CaptureOutcome.Failure("Capture error: ${t.message ?: t::class.simpleName}")
        } finally {
            // Immediately close stream & remove camera capability so privacy LED turns off,
            // then allow a brief settle window so rapid Retry captures don't collide with BT link switch.
            runCatching { camera?.stream?.stop() }
            runCatching { camera?.stop() }
            runCatching { session.removeCamera() }
            delay(300)
            captureMutex.unlock()
        }
    }

    @Suppress("OPT_IN_USAGE")
    private suspend fun tryCaptureHighResPhoto(
        cam: Camera,
        onPhotoAcquired: (Photo) -> Unit,
    ): Bitmap? {
        return try {
            val photo = cam.photo
            onPhotoAcquired(photo)

            val ready = withTimeoutOrNull(PHOTO_START_TIMEOUT_MS) {
                photo.state.first { it == PhotoState.STARTED }
            }
            if (ready == null) {
                Log.w(TAG, "High-res Photo capability did not reach STARTED (state=${photo.state.value})")
                return null
            }

            val capturedBytes = withTimeoutOrNull(HIGH_RES_CAPTURE_TIMEOUT_MS) {
                coroutineScope {
                    val resultDeferred = CompletableDeferred<ByteArray?>()

                    val photoJob = launch {
                        photo.photoStream.collect { data ->
                            Log.i(TAG, "High-res Photo received: ${data.imageData.size} bytes")
                            resultDeferred.complete(data.imageData)
                        }
                    }
                    val errJob = launch {
                        photo.errors.collect { err ->
                            Log.w(TAG, "High-res Photo error: $err")
                            resultDeferred.complete(null)
                        }
                    }

                    photo.capturePhoto(PhotoResolution.LARGE, PhotoQuality.HIGH)

                    val bytes = resultDeferred.await()
                    photoJob.cancel()
                    errJob.cancel()
                    bytes
                }
            } ?: return null

            decodeEncodedBytes(capturedBytes, label = "HighResPhoto")
        } catch (t: Throwable) {
            Log.w(TAG, "High-res Photo capture unavailable: ${t.message}")
            null
        }
    }

    private suspend fun decodePhotoData(photoData: PhotoData): Bitmap? = withContext(Dispatchers.Default) {
        when (photoData) {
            is PhotoData.Bitmap -> {
                Log.i(TAG, "PhotoData.Bitmap received: ${photoData.bitmap.width}x${photoData.bitmap.height}")
                photoData.bitmap
            }
            is PhotoData.HEIC -> {
                val buffer = photoData.data.duplicate()
                buffer.rewind()
                val bytes = ByteArray(buffer.remaining())
                buffer.get(bytes)
                decodeEncodedBytes(bytes, label = "PhotoData.HEIC")
            }
        }
    }

    private suspend fun decodeEncodedBytes(bytes: ByteArray, label: String): Bitmap? =
        withContext(Dispatchers.Default) {
            val rotationDegrees = readExifRotationDegrees(bytes)
            val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@withContext null
            Log.i(TAG, "$label decoded: ${raw.width}x${raw.height}, exifRotation=$rotationDegrees")
            rotateBitmapIfNeeded(raw, rotationDegrees)
        }

    private fun readExifRotationDegrees(bytes: ByteArray): Float {
        return try {
            val exif = ExifInterface(ByteArrayInputStream(bytes))
            when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Could not read EXIF orientation", t)
            0f
        }
    }

    private fun rotateBitmapIfNeeded(bitmap: Bitmap, degrees: Float): Bitmap {
        if (degrees == 0f) return bitmap
        val matrix = Matrix().apply { postRotate(degrees) }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }

    companion object {
        private const val TAG = "CameraCaptureController"
        private const val CAMERA_START_TIMEOUT_MS = 5_000L
        private const val PHOTO_START_TIMEOUT_MS = 3_500L
        private const val HIGH_RES_CAPTURE_TIMEOUT_MS = 10_000L
        private const val STREAM_START_TIMEOUT_MS = 6_000L
        private const val CAPTURE_TIMEOUT_MS = 8_000L
    }
}
