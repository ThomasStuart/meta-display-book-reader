package com.lensdefine.reader.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.ArrayDeque
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

data class WordCandidate(
    val text: String,
    val normalized: String,
    val box: Rect,
)

data class FingerDetection(
    val tip: PointF,
    val dip: PointF,
    val method: String,
)

data class WordDetectionResult(
    val selectedWord: String?,
    val rawWordText: String?,
    val handDetected: Boolean,
    val candidateCount: Int,
    val superZoomBitmap: Bitmap?,
    val summaryText: String,
)

/**
 * Hybrid fingertip + OCR word detector:
 *   1. Stage A: MediaPipe HandLandmarker (best when full hand/palm is visible).
 *   2. Stage B: Border-connected YCrCb finger contour detector (handles POV close-ups where
 *      the palm/wrist is cropped off the bottom/side edge of the frame).
 *   3. Runs ML Kit OCR on a 2x-upscaled tight crop around the fingertip for sharp book text,
 *      with full-frame fallback.
 *   4. Renders a super-zoomed debug crop highlighting the chosen word, neighbors, and fingertip.
 */
class PointedWordDetector(
    private val appContext: Context,
) {
    private val textRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    @Volatile
    private var handLandmarker: HandLandmarker? = null
    private val landmarkerLock = Any()

    suspend fun detect(bitmap: Bitmap): WordDetectionResult = withContext(Dispatchers.Default) {
        val workingBitmap = if (bitmap.config == Bitmap.Config.ARGB_8888) {
            bitmap
        } else {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)
        }

        // 1. Hybrid fingertip detection (MediaPipe Hands -> partial-hand skin contour fallback)
        val finger = detectIndexFingerMediaPipe(workingBitmap)
            ?: detectPartialFingerContour(workingBitmap)

        val aimPoint = if (finger != null) {
            computeAimPoint(finger.tip, finger.dip, workingBitmap.width, workingBitmap.height)
        } else {
            PointF(workingBitmap.width / 2f, workingBitmap.height / 2f)
        }

        // 2. Run upscaled ROI OCR around fingertip (far sharper on small book print), with full-frame fallback
        val candidates = if (finger != null) {
            val roiWords = extractOcrWordsInRoi(workingBitmap, aimPoint)
            if (roiWords.isNotEmpty()) roiWords else extractOcrWordsFullFrame(workingBitmap)
        } else {
            extractOcrWordsFullFrame(workingBitmap)
        }

        if (candidates.isEmpty()) {
            val zoom = finger?.let {
                renderSuperZoomBitmap(
                    source = workingBitmap,
                    selected = null,
                    allCandidates = emptyList(),
                    fingerTip = it.tip,
                    fingerDip = it.dip,
                    aimPoint = aimPoint,
                )
            }
            return@withContext WordDetectionResult(
                selectedWord = null,
                rawWordText = null,
                handDetected = finger != null,
                candidateCount = 0,
                superZoomBitmap = zoom,
                summaryText = if (finger != null) {
                    "${finger.method} detected finger, but no readable text found."
                } else {
                    "No finger or readable text found."
                },
            )
        }

        // 3. Pick the word closest to the aim point (slightly above/ahead of fingertip)
        val selected = selectBestWord(
            candidates = candidates,
            aimPoint = aimPoint,
            fingerTip = finger?.tip,
        )

        val superZoom = renderSuperZoomBitmap(
            source = workingBitmap,
            selected = selected,
            allCandidates = candidates,
            fingerTip = finger?.tip,
            fingerDip = finger?.dip,
            aimPoint = aimPoint,
        )

        val summary = buildString {
            append(finger?.let { "Finger (${it.method})" } ?: "No finger (center fallback)")
            append(" • ")
            if (selected != null) {
                append("Selected \"${selected.normalized}\"")
            } else {
                append("No word near fingertip")
            }
            append(" (${candidates.size} OCR words)")
        }

        WordDetectionResult(
            selectedWord = selected?.normalized,
            rawWordText = selected?.text,
            handDetected = finger != null,
            candidateCount = candidates.size,
            superZoomBitmap = superZoom,
            summaryText = summary,
        )
    }

    private fun getOrCreateLandmarker(): HandLandmarker? {
        handLandmarker?.let { return it }
        synchronized(landmarkerLock) {
            handLandmarker?.let { return it }
            return try {
                val baseOptions = BaseOptions.builder()
                    .setModelAssetPath(HAND_MODEL_ASSET)
                    .build()
                val options = HandLandmarker.HandLandmarkerOptions.builder()
                    .setBaseOptions(baseOptions)
                    .setRunningMode(RunningMode.IMAGE)
                    .setNumHands(1)
                    .setMinHandDetectionConfidence(0.2f)
                    .setMinHandPresenceConfidence(0.2f)
                    .build()
                HandLandmarker.createFromOptions(appContext, options).also {
                    handLandmarker = it
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to init MediaPipe HandLandmarker", t)
                null
            }
        }
    }

    /** Stage A: MediaPipe HandLandmarker (landmarks 8 & 7). */
    private fun detectIndexFingerMediaPipe(bitmap: Bitmap): FingerDetection? {
        val landmarker = getOrCreateLandmarker() ?: return null
        return try {
            val maxDim = max(bitmap.width, bitmap.height)
            val mpBitmap = if (maxDim > 1024) {
                val scale = 1024f / maxDim.toFloat()
                Bitmap.createScaledBitmap(
                    bitmap,
                    max(1, (bitmap.width * scale).toInt()),
                    max(1, (bitmap.height * scale).toInt()),
                    true,
                )
            } else {
                bitmap
            }

            val mpImage = BitmapImageBuilder(mpBitmap).build()
            val result = landmarker.detect(mpImage)
            if (mpBitmap !== bitmap) mpBitmap.recycle()

            val landmarks = result.landmarks().firstOrNull() ?: return null
            if (landmarks.size <= INDEX_FINGER_TIP) return null

            val tipLm = landmarks[INDEX_FINGER_TIP]
            val dipLm = landmarks[INDEX_FINGER_DIP]
            val tip = PointF(tipLm.x() * bitmap.width, tipLm.y() * bitmap.height)
            val dip = PointF(dipLm.x() * bitmap.width, dipLm.y() * bitmap.height)
            Log.i(TAG, "MediaPipe hand detected: tip=(${tip.x.toInt()},${tip.y.toInt()})")
            FingerDetection(tip = tip, dip = dip, method = "MediaPipe")
        } catch (t: Throwable) {
            Log.e(TAG, "MediaPipe hand detection failed", t)
            null
        }
    }

    /**
     * Stage B: Border-connected YCrCb skin-contour fingertip detector.
     * Reliably locates an index finger entering from the bottom/left/right edge of the photo
     * even when the palm and wrist are cropped off-screen (where MediaPipe's palm detector misses).
     */
    private fun detectPartialFingerContour(bitmap: Bitmap): FingerDetection? {
        val w = bitmap.width
        val h = bitmap.height
        val scale = 320f / max(w, h).toFloat()
        val sw = max(1, (w * scale).toInt())
        val sh = max(1, (h * scale).toInt())

        val small = Bitmap.createScaledBitmap(bitmap, sw, sh, true)
        val pixels = IntArray(sw * sh)
        small.getPixels(pixels, 0, sw, 0, 0, sw, sh)
        if (small !== bitmap) small.recycle()

        // 1. Skin-tone mask in YCrCb rejecting neutral book paper
        val mask = BooleanArray(sw * sh)
        for (i in pixels.indices) {
            val rgb = pixels[i]
            val r = (rgb shr 16) and 0xFF
            val g = (rgb shr 8) and 0xFF
            val b = rgb and 0xFF
            val yv = 0.299 * r + 0.587 * g + 0.114 * b
            val cb = 128.0 - 0.168736 * r - 0.331264 * g + 0.5 * b
            val cr = 128.0 + 0.5 * r - 0.418688 * g - 0.081312 * b
            if (yv > 45.0 && cr in 136.0..178.0 && cb in 75.0..125.0 && (r - b) >= 22 && (r - g) >= 8) {
                mask[i] = true
            }
        }

        // 2. Morphological open (erode then dilate) to drop tiny warm background noise
        val eroded = BooleanArray(sw * sh)
        for (y in 1 until sh - 1) {
            val row = y * sw
            for (x in 1 until sw - 1) {
                val idx = row + x
                eroded[idx] = mask[idx] && mask[idx - 1] && mask[idx + 1] && mask[idx - sw] && mask[idx + sw]
            }
        }
        val clean = BooleanArray(sw * sh)
        for (y in 1 until sh - 1) {
            val row = y * sw
            for (x in 1 until sw - 1) {
                val idx = row + x
                clean[idx] = eroded[idx] || eroded[idx - 1] || eroded[idx + 1] || eroded[idx - sw] || eroded[idx + sw]
            }
        }

        // 3. Largest connected component touching the bottom, right, or left border (lower 75% of image)
        val visited = BooleanArray(sw * sh)
        var bestComp: IntArray? = null
        var bestBorder: IntArray? = null
        val queue = ArrayDeque<Int>()
        val tempComp = ArrayList<Int>(4096)
        val tempBorder = ArrayList<Int>(256)

        for (sy in (sh / 4) until sh) {
            for (sx in 0 until sw) {
                val isBorder = sy >= sh - 3 || sx <= 2 || sx >= sw - 3
                val startIdx = sy * sw + sx
                if (!isBorder || !clean[startIdx] || visited[startIdx]) continue

                tempComp.clear()
                tempBorder.clear()
                queue.add(startIdx)
                visited[startIdx] = true

                while (queue.isNotEmpty()) {
                    val idx = queue.removeFirst()
                    tempComp.add(idx)
                    val cx = idx % sw
                    val cy = idx / sw
                    if (cy >= sh - 3 || cx <= 2 || cx >= sw - 3) {
                        tempBorder.add(idx)
                    }
                    if (cx + 1 < sw) {
                        val n = idx + 1
                        if (clean[n] && !visited[n]) { visited[n] = true; queue.add(n) }
                    }
                    if (cx - 1 >= 0) {
                        val n = idx - 1
                        if (clean[n] && !visited[n]) { visited[n] = true; queue.add(n) }
                    }
                    if (cy + 1 < sh) {
                        val n = idx + sw
                        if (clean[n] && !visited[n]) { visited[n] = true; queue.add(n) }
                    }
                    if (cy - 1 >= 0) {
                        val n = idx - sw
                        if (clean[n] && !visited[n]) { visited[n] = true; queue.add(n) }
                    }
                }

                if (bestComp == null || tempComp.size > bestComp.size) {
                    bestComp = tempComp.toIntArray()
                    bestBorder = tempBorder.toIntArray()
                }
            }
        }

        // Require at least 0.8% of image pixels so small warm desk objects aren't treated as a hand
        val minBlobPx = (sw * sh * 0.008f).toInt()
        val comp = bestComp ?: return null
        val border = bestBorder ?: return null
        if (comp.size < minBlobPx || border.isEmpty()) return null

        // 4. Find border centroid and furthest apex point (the index fingertip)
        var bx = 0f
        var by = 0f
        for (idx in border) {
            bx += (idx % sw)
            by += (idx / sw)
        }
        bx /= border.size
        by /= border.size

        var tipIdx = comp[0]
        var maxDist = -1f
        for (idx in comp) {
            val d = hypot((idx % sw) - bx, (idx / sw) - by)
            if (d > maxDist) {
                maxDist = d
                tipIdx = idx
            }
        }

        val tipSx = (tipIdx % sw).toFloat()
        val tipSy = (tipIdx / sw).toFloat()

        // 5. Compute local finger shaft centroid 10..32px behind the tip for pointing direction
        var dipSx = 0f
        var dipSy = 0f
        var dipCount = 0
        for (idx in comp) {
            val x = (idx % sw).toFloat()
            val y = (idx / sw).toFloat()
            val d = hypot(x - tipSx, y - tipSy)
            if (d in 10f..32f) {
                dipSx += x
                dipSy += y
                dipCount++
            }
        }
        if (dipCount > 0) {
            dipSx /= dipCount
            dipSy /= dipCount
        } else {
            dipSx = bx
            dipSy = by
        }

        val tip = PointF(tipSx / scale, tipSy / scale)
        val dip = PointF(dipSx / scale, dipSy / scale)
        Log.i(TAG, "Contour finger detected (${comp.size}px): tip=(${tip.x.toInt()},${tip.y.toInt()})")
        return FingerDetection(tip = tip, dip = dip, method = "Contour")
    }

    /**
     * Aim slightly past/above the fingertip along the pointing axis, since readers normally
     * rest their fingertip right underneath (or slightly below-right of) the target word.
     */
    private fun computeAimPoint(tip: PointF, dip: PointF, width: Int, height: Int): PointF {
        val dx = tip.x - dip.x
        val dy = tip.y - dip.y
        val len = hypot(dx, dy).coerceAtLeast(1f)
        // Project ~2% of image height forward along the finger axis (gentle nudge right onto/above the tip)
        val step = min(len * 0.35f, height * 0.022f)
        val aimX = (tip.x + (dx / len) * step).coerceIn(0f, width.toFloat())
        val aimY = (tip.y + (dy / len) * step).coerceIn(0f, height.toFloat())
        return PointF(aimX, aimY)
    }

    /**
     * Crops a focused reading region around [aimPoint], upscales it 2x if small, runs ML Kit OCR,
     * and maps word bounding boxes back to original full-image coordinates.
     */
    private suspend fun extractOcrWordsInRoi(
        bitmap: Bitmap,
        aimPoint: PointF,
    ): List<WordCandidate> {
        val roiHalfW = (bitmap.width * 0.24f).toInt().coerceAtLeast(180)
        val roiHalfH = (bitmap.height * 0.16f).toInt().coerceAtLeast(140)

        val left = (aimPoint.x.toInt() - roiHalfW).coerceIn(0, bitmap.width - 1)
        val top = (aimPoint.y.toInt() - roiHalfH).coerceIn(0, bitmap.height - 1)
        val right = (aimPoint.x.toInt() + roiHalfW).coerceIn(left + 1, bitmap.width)
        val bottom = (aimPoint.y.toInt() + roiHalfH).coerceIn(top + 1, bitmap.height)

        val cropW = right - left
        val cropH = bottom - top
        val crop = Bitmap.createBitmap(bitmap, left, top, cropW, cropH)

        // Upscale small crops 2x so ML Kit reads tiny book serif glyphs much more accurately
        val upscale = if (cropW < 1000) 2f else 1f
        val ocrBitmap = if (upscale > 1f) {
            Bitmap.createScaledBitmap(crop, (cropW * upscale).toInt(), (cropH * upscale).toInt(), true)
        } else {
            crop
        }

        return try {
            val inputImage = InputImage.fromBitmap(ocrBitmap, 0)
            val visionText = textRecognizer.process(inputImage).await()
            val words = mutableListOf<WordCandidate>()
            for (block in visionText.textBlocks) {
                for (line in block.lines) {
                    for (element in line.elements) {
                        val b = element.boundingBox ?: continue
                        val normalized = element.text.trim().trim { !it.isLetter() }.lowercase()
                        if (normalized.length >= 2) {
                            val mappedBox = Rect(
                                left + (b.left / upscale).toInt(),
                                top + (b.top / upscale).toInt(),
                                left + (b.right / upscale).toInt(),
                                top + (b.bottom / upscale).toInt(),
                            )
                            words.add(WordCandidate(text = element.text, normalized = normalized, box = mappedBox))
                        }
                    }
                }
            }
            words
        } finally {
            if (ocrBitmap !== crop) ocrBitmap.recycle()
            crop.recycle()
        }
    }

    private suspend fun extractOcrWordsFullFrame(bitmap: Bitmap): List<WordCandidate> {
        val inputImage = InputImage.fromBitmap(bitmap, 0)
        val visionText = textRecognizer.process(inputImage).await()
        val words = mutableListOf<WordCandidate>()

        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                for (element in line.elements) {
                    val box = element.boundingBox ?: continue
                    val normalized = element.text.trim().trim { !it.isLetter() }.lowercase()
                    if (normalized.length >= 2) {
                        words.add(WordCandidate(text = element.text, normalized = normalized, box = box))
                    }
                }
            }
        }
        return words
    }

    private fun selectBestWord(
        candidates: List<WordCandidate>,
        aimPoint: PointF,
        fingerTip: PointF?,
    ): WordCandidate? {
        candidates.firstOrNull { it.box.contains(aimPoint.x.toInt(), aimPoint.y.toInt()) }?.let {
            return it
        }
        if (fingerTip != null) {
            candidates.firstOrNull { it.box.contains(fingerTip.x.toInt(), fingerTip.y.toInt()) }?.let {
                return it
            }
        }

        return candidates.minByOrNull { candidate ->
            distanceToRect(aimPoint.x, aimPoint.y, candidate.box)
        }
    }

    private fun distanceToRect(px: Float, py: Float, rect: Rect): Float {
        val dx = when {
            px < rect.left -> rect.left - px
            px > rect.right -> px - rect.right
            else -> 0f
        }
        val dy = when {
            py < rect.top -> rect.top - py
            py > rect.bottom -> py - rect.bottom
            else -> 0f
        }
        return hypot(dx, dy)
    }

    private fun renderSuperZoomBitmap(
        source: Bitmap,
        selected: WordCandidate?,
        allCandidates: List<WordCandidate>,
        fingerTip: PointF?,
        fingerDip: PointF?,
        aimPoint: PointF,
    ): Bitmap {
        val focusRect = RectF()
        if (selected != null) {
            focusRect.set(selected.box)
        } else {
            focusRect.set(aimPoint.x - 120f, aimPoint.y - 80f, aimPoint.x + 120f, aimPoint.y + 80f)
        }
        if (fingerTip != null) {
            focusRect.union(fingerTip.x, fingerTip.y)
        }

        val padX = max(focusRect.width() * 1.1f, source.width * 0.12f)
        val padY = max(focusRect.height() * 1.8f, source.height * 0.09f)

        val cropLeft = (focusRect.left - padX).toInt().coerceIn(0, source.width - 1)
        val cropTop = (focusRect.top - padY).toInt().coerceIn(0, source.height - 1)
        val cropRight = (focusRect.right + padX).toInt().coerceIn(cropLeft + 1, source.width)
        val cropBottom = (focusRect.bottom + padY).toInt().coerceIn(cropTop + 1, source.height)

        val cropWidth = cropRight - cropLeft
        val cropHeight = cropBottom - cropTop

        val cropped = Bitmap.createBitmap(source, cropLeft, cropTop, cropWidth, cropHeight)

        val targetWidth = 960
        val scale = targetWidth.toFloat() / cropWidth.toFloat()
        val targetHeight = max(1, (cropHeight * scale).toInt())
        val zoomed = Bitmap.createScaledBitmap(cropped, targetWidth, targetHeight, true)
        if (cropped !== zoomed) cropped.recycle()

        val canvas = Canvas(zoomed)

        fun mapX(x: Float): Float = (x - cropLeft) * scale
        fun mapY(y: Float): Float = (y - cropTop) * scale

        val neighborPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(120, 255, 220, 80)
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        for (candidate in allCandidates) {
            if (candidate == selected) continue
            if (candidate.box.right < cropLeft || candidate.box.left > cropRight ||
                candidate.box.bottom < cropTop || candidate.box.top > cropBottom
            ) continue
            canvas.drawRect(
                mapX(candidate.box.left.toFloat()),
                mapY(candidate.box.top.toFloat()),
                mapX(candidate.box.right.toFloat()),
                mapY(candidate.box.bottom.toFloat()),
                neighborPaint,
            )
        }

        if (selected != null) {
            val selRect = RectF(
                mapX(selected.box.left.toFloat()) - 6f,
                mapY(selected.box.top.toFloat()) - 6f,
                mapX(selected.box.right.toFloat()) + 6f,
                mapY(selected.box.bottom.toFloat()) + 6f,
            )
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(75, 0, 230, 118)
                style = Paint.Style.FILL
            }
            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(0, 230, 118)
                style = Paint.Style.STROKE
                strokeWidth = 8f
            }
            canvas.drawRoundRect(selRect, 12f, 12f, fillPaint)
            canvas.drawRoundRect(selRect, 12f, 12f, strokePaint)
        }

        if (fingerTip != null) {
            val tipX = mapX(fingerTip.x)
            val tipY = mapY(fingerTip.y)
            val aimX = mapX(aimPoint.x)
            val aimY = mapY(aimPoint.y)

            if (fingerDip != null) {
                val vectorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.CYAN
                    strokeWidth = 6f
                }
                canvas.drawLine(mapX(fingerDip.x), mapY(fingerDip.y), tipX, tipY, vectorPaint)
                canvas.drawLine(tipX, tipY, aimX, aimY, vectorPaint)
            }

            val tipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(255, 64, 64)
                style = Paint.Style.FILL
            }
            val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.STROKE
                strokeWidth = 4f
            }
            canvas.drawCircle(tipX, tipY, 14f, tipPaint)
            canvas.drawCircle(tipX, tipY, 14f, ringPaint)

            val aimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.CYAN
                style = Paint.Style.FILL
            }
            canvas.drawCircle(aimX, aimY, 9f, aimPaint)
        }

        return zoomed
    }

    companion object {
        private const val TAG = "PointedWordDetector"
        private const val HAND_MODEL_ASSET = "hand_landmarker.task"
        private const val INDEX_FINGER_DIP = 7
        private const val INDEX_FINGER_TIP = 8
    }
}
