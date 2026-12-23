package com.lensdefine.reader.vision

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.lensdefine.reader.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

data class GeminiLookupResult(
    val word: String?,
    val partOfSpeech: String,
    val definition: String?,
    val handDetected: Boolean,
    val superZoomBitmap: Bitmap?,
    val summaryText: String,
    val latencyMs: Long,
    val errorMessage: String? = null,
)

/**
 * Vision-Language Model lookup client powered by the Gemini API.
 * Sends the captured book photo in a single structured-JSON request to:
 *   1. Locate the user's pointing fingertip (even when palm/wrist is cropped off-frame)
 *   2. Read the exact pointed word using surrounding sentence context
 *   3. Return a concise HUD-ready definition + normalized [0..1000] coordinates for Card 7 Super-Zoom
 */
class GeminiWordLookupClient(
    private val apiKey: String = BuildConfig.GEMINI_API_KEY,
    private val model: String = BuildConfig.GEMINI_MODEL,
) {
    private val textRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    val isConfigured: Boolean
        get() = apiKey.isNotBlank()

    suspend fun lookupPointedWord(bitmap: Bitmap): GeminiLookupResult = withContext(Dispatchers.IO) {
        val startMs = SystemClock.elapsedRealtime()
        if (!isConfigured) {
            return@withContext GeminiLookupResult(
                word = null,
                partOfSpeech = "",
                definition = null,
                handDetected = false,
                superZoomBitmap = null,
                summaryText = "Gemini API key not configured",
                latencyMs = 0L,
                errorMessage = "GEMINI_API_KEY missing in local.properties",
            )
        }

        try {
            val jpegBytes = compressForGemini(bitmap)
            val base64Image = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)

            val requestBody = buildRequestJson(base64Image)
            val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
            val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 12_000
                readTimeout = 20_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }

            connection.outputStream.use { out ->
                out.write(requestBody.toString().toByteArray(Charsets.UTF_8))
            }

            val code = connection.responseCode
            val responseText = if (code in 200..299) {
                connection.inputStream.bufferedReader().use { it.readText() }
            } else {
                val errBody = connection.errorStream?.bufferedReader()?.use { it.readText() } ?: "HTTP $code"
                Log.e(TAG, "Gemini HTTP $code: $errBody")
                return@withContext GeminiLookupResult(
                    word = null,
                    partOfSpeech = "",
                    definition = null,
                    handDetected = false,
                    superZoomBitmap = null,
                    summaryText = "Gemini API error (HTTP $code)",
                    latencyMs = SystemClock.elapsedRealtime() - startMs,
                    errorMessage = "Gemini API HTTP $code",
                )
            }

            val latencyMs = SystemClock.elapsedRealtime() - startMs
            parseGeminiResponse(bitmap, responseText, latencyMs)
        } catch (t: Throwable) {
            Log.e(TAG, "Gemini lookup failed", t)
            GeminiLookupResult(
                word = null,
                partOfSpeech = "",
                definition = null,
                handDetected = false,
                superZoomBitmap = null,
                summaryText = "Gemini error: ${t.message}",
                latencyMs = SystemClock.elapsedRealtime() - startMs,
                errorMessage = t.message ?: t::class.simpleName,
            )
        }
    }

    private fun compressForGemini(bitmap: Bitmap): ByteArray {
        val maxDim = max(bitmap.width, bitmap.height)
        val scaled = if (maxDim > 1600) {
            val scale = 1600f / maxDim.toFloat()
            Bitmap.createScaledBitmap(
                bitmap,
                max(1, (bitmap.width * scale).toInt()),
                max(1, (bitmap.height * scale).toInt()),
                true,
            )
        } else {
            bitmap
        }
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 88, out)
        if (scaled !== bitmap) scaled.recycle()
        return out.toByteArray()
    }

    private fun buildRequestJson(base64Image: String): JSONObject {
        val prompt = """
            You are assisting a reader wearing AR smart glasses. They are pointing a finger underneath a specific word on a printed book page.
            
            1. Locate the top-center tip of the user's pointing index fingernail in the image as `fingertip`: [y, x] (even if their palm or wrist is cut off at the edge of the frame).
            2. Identify the SINGLE word sitting IMMEDIATELY STRAIGHT ABOVE that fingernail tip (`fingertip` x must fall horizontally within or directly beneath that word, and the word must be on the line directly above or touching the top edge of the fingernail — NEVER pick a word to the left, to the right, or below the fingernail). Use surrounding sentence context to accurately read slightly blurry or partially covered letters.
            3. Provide a concise 1-2 line definition tailored to how the word is used in that sentence (max ~140 characters, optimized for a tiny AR HUD).
            4. Return normalized 0..1000 coordinates for `fingertip` [y, x] and the target word's tight bounding box `wordBox` [ymin, xmin, ymax, xmax] where 0 is top/left and 1000 is bottom/right. Ensure `wordBox` tightly wraps ONLY that single word directly above `fingertip` (xmin <= x <= xmax and ymax <= y + 10).
            
            Return ONLY valid JSON matching this exact schema:
            {
              "handDetected": true,
              "word": "exact word",
              "partOfSpeech": "noun/verb/adjective/etc",
              "definition": "Concise 1-2 line contextual definition.",
              "fingertip": [y, x],
              "wordBox": [ymin, xmin, ymax, xmax],
              "error": null
            }
            If no pointing finger or no readable word near the finger is visible, set "handDetected": false or "word": null and put a short helpful reason in "error".
        """.trimIndent()

        val inlineData = JSONObject()
            .put("mime_type", "image/jpeg")
            .put("data", base64Image)

        val parts = JSONArray()
            .put(JSONObject().put("text", prompt))
            .put(JSONObject().put("inline_data", inlineData))

        val content = JSONObject().put("parts", parts)

        val generationConfig = JSONObject()
            .put("responseMimeType", "application/json")
            .put("temperature", 0.1)
            .put("thinkingConfig", JSONObject().put("thinkingBudget", 0))

        return JSONObject()
            .put("contents", JSONArray().put(content))
            .put("generationConfig", generationConfig)
    }

    private suspend fun parseGeminiResponse(
        bitmap: Bitmap,
        rawResponse: String,
        latencyMs: Long,
    ): GeminiLookupResult {
        val root = JSONObject(rawResponse)
        val candidates = root.optJSONArray("candidates")
        val text = candidates
            ?.optJSONObject(0)
            ?.optJSONObject("content")
            ?.optJSONArray("parts")
            ?.optJSONObject(0)
            ?.optString("text")
            ?.trim()
            ?: return GeminiLookupResult(
                word = null,
                partOfSpeech = "",
                definition = null,
                handDetected = false,
                superZoomBitmap = null,
                summaryText = "Empty Gemini response",
                latencyMs = latencyMs,
                errorMessage = "Empty response from Gemini",
            )

        // Strip optional markdown code fences if present
        val jsonText = text
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()

        val payload = JSONObject(jsonText)
        val handDetected = payload.optBoolean("handDetected", false)
        val word = payload.optString("word", "").takeIf { it.isNotBlank() && it != "null" }
        val pos = payload.optString("partOfSpeech", "").takeIf { it != "null" } ?: ""
        val definition = payload.optString("definition", "").takeIf { it.isNotBlank() && it != "null" }
        val error = payload.optString("error", "").takeIf { it.isNotBlank() && it != "null" }

        val fingertip = payload.optJSONArray("fingertip")?.takeIf { it.length() >= 2 }?.let { arr ->
            val yNorm = arr.optDouble(0, -1.0)
            val xNorm = arr.optDouble(1, -1.0)
            if (yNorm in 0.0..1000.0 && xNorm in 0.0..1000.0) {
                PointF((xNorm / 1000.0 * bitmap.width).toFloat(), (yNorm / 1000.0 * bitmap.height).toFloat())
            } else {
                null
            }
        }

        val wordBox = payload.optJSONArray("wordBox")?.takeIf { it.length() >= 4 }?.let { arr ->
            val yMin = arr.optDouble(0, -1.0)
            val xMin = arr.optDouble(1, -1.0)
            val yMax = arr.optDouble(2, -1.0)
            val xMax = arr.optDouble(3, -1.0)
            if (yMin in 0.0..1000.0 && xMin in 0.0..1000.0 && yMax > yMin && xMax > xMin) {
                RectF(
                    (xMin / 1000.0 * bitmap.width).toFloat(),
                    (yMin / 1000.0 * bitmap.height).toFloat(),
                    (xMax / 1000.0 * bitmap.width).toFloat(),
                    (yMax / 1000.0 * bitmap.height).toFloat(),
                )
            } else {
                null
            }
        }

        val snappedWordBox = if (word != null && (wordBox != null || fingertip != null)) {
            resolveWordBoxAboveFingertip(bitmap, word, wordBox, fingertip)
        } else {
            wordBox
        }

        val zoomBitmap = if (snappedWordBox != null || fingertip != null) {
            renderSuperZoom(bitmap, snappedWordBox, fingertip)
        } else {
            null
        }

        val summary = buildString {
            append("$model (${latencyMs}ms)")
            append(" • ")
            if (word != null) {
                append("Pointed word: \"$word\"")
            } else {
                append(error ?: "No pointed word detected")
            }
        }

        Log.i(TAG, "Gemini result: $summary | def=$definition")
        return GeminiLookupResult(
            word = word,
            partOfSpeech = pos,
            definition = definition,
            handDetected = handDetected,
            superZoomBitmap = zoomBitmap,
            summaryText = summary,
            latencyMs = latencyMs,
            errorMessage = error,
        )
    }

    private fun renderSuperZoom(
        source: Bitmap,
        wordBox: RectF?,
        fingertip: PointF?,
    ): Bitmap {
        val focusRect = RectF()
        when {
            wordBox != null -> focusRect.set(wordBox)
            fingertip != null -> focusRect.set(
                fingertip.x - 100f,
                fingertip.y - 70f,
                fingertip.x + 100f,
                fingertip.y + 70f,
            )
            else -> focusRect.set(0f, 0f, source.width.toFloat(), source.height.toFloat())
        }
        if (fingertip != null) {
            focusRect.union(fingertip.x, fingertip.y)
        }

        val padX = max(focusRect.width() * 1.2f, source.width * 0.11f)
        val padY = max(focusRect.height() * 2.0f, source.height * 0.08f)

        val cropLeft = (focusRect.left - padX).toInt().coerceIn(0, source.width - 1)
        val cropTop = (focusRect.top - padY).toInt().coerceIn(0, source.height - 1)
        val cropRight = (focusRect.right + padX).toInt().coerceIn(cropLeft + 1, source.width)
        val cropBottom = (focusRect.bottom + padY).toInt().coerceIn(cropTop + 1, source.height)

        val cropW = cropRight - cropLeft
        val cropH = cropBottom - cropTop
        val cropped = Bitmap.createBitmap(source, cropLeft, cropTop, cropW, cropH)

        val targetW = 960
        val scale = targetW.toFloat() / cropW.toFloat()
        val targetH = max(1, (cropH * scale).toInt())
        val zoomed = Bitmap.createScaledBitmap(cropped, targetW, targetH, true)
        if (cropped !== zoomed) cropped.recycle()

        val canvas = Canvas(zoomed)
        fun mapX(x: Float): Float = (x - cropLeft) * scale
        fun mapY(y: Float): Float = (y - cropTop) * scale

        if (wordBox != null) {
            val selRect = RectF(
                mapX(wordBox.left) - 6f,
                mapY(wordBox.top) - 6f,
                mapX(wordBox.right) + 6f,
                mapY(wordBox.bottom) + 6f,
            )
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(70, 0, 230, 118)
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

        if (fingertip != null) {
            val tx = mapX(fingertip.x)
            val ty = mapY(fingertip.y)
            val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(255, 64, 64)
                style = Paint.Style.FILL
            }
            val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.STROKE
                strokeWidth = 4f
            }
            canvas.drawCircle(tx, ty, 14f, dotPaint)
            canvas.drawCircle(tx, ty, 14f, ringPaint)
        }

        return zoomed
    }

    /**
     * Anchors the green highlight box strictly above the accurate red [fingertip] dot so it never
     * jumps to an adjacent word on the left/right or drifts below the finger:
     *   1. Searches a 2x-upscaled OCR crop centered right above [fingertip] for a word box above
     *      the fingernail matching [targetWord] by edit distance (no loose substring matching).
     *   2. If OCR misread blurry glyphs, falls back to the OCR word box horizontally straddling
     *      `fingertip.x` on the text line immediately above `fingertip.y`.
     *   3. If OCR has no box there, validates Gemini's [approxBox] and clamps/places the box
     *      directly above [fingertip] if Gemini's box drifted left, right, or downward.
     */
    private suspend fun resolveWordBoxAboveFingertip(
        source: Bitmap,
        targetWord: String,
        approxBox: RectF?,
        fingertip: PointF?,
    ): RectF? {
        if (fingertip == null) return approxBox

        val tipX = fingertip.x
        val tipY = fingertip.y

        // Anchor the OCR search directly on & above the accurate fingertip (not Gemini's drifted box)
        val roiHalfW = (source.width * 0.14f).toInt().coerceAtLeast(120)
        val roiUpH = (source.height * 0.09f).toInt().coerceAtLeast(90)
        val roiDownH = (source.height * 0.025f).toInt().coerceAtLeast(24)

        val left = (tipX.toInt() - roiHalfW).coerceIn(0, source.width - 1)
        val top = (tipY.toInt() - roiUpH).coerceIn(0, source.height - 1)
        val right = (tipX.toInt() + roiHalfW).coerceIn(left + 1, source.width)
        val bottom = (tipY.toInt() + roiDownH).coerceIn(top + 1, source.height)

        val cropW = right - left
        val cropH = bottom - top
        val crop = Bitmap.createBitmap(source, left, top, cropW, cropH)
        val upscale = if (cropW < 900) 2f else 1f
        val ocrBitmap = if (upscale > 1f) {
            Bitmap.createScaledBitmap(crop, (cropW * upscale).toInt(), (cropH * upscale).toInt(), true)
        } else {
            crop
        }

        val normTarget = targetWord.trim().trim { !it.isLetter() }.lowercase()
        val maxEditDist = when {
            normTarget.length <= 2 -> 0
            normTarget.length <= 5 -> 1
            else -> 2
        }
        // Maximum vertical & horizontal reach from the red dot so we never jump to wrong words
        val maxAbovePx = source.height * 0.055f
        val maxBelowCenterPx = source.height * 0.008f
        val maxHorizGapPx = source.width * 0.035f

        try {
            val visionText = textRecognizer.process(InputImage.fromBitmap(ocrBitmap, 0)).await()
            var bestTextMatch: RectF? = null
            var bestTextScore = Float.MAX_VALUE

            var bestGeometricAbove: RectF? = null
            var bestGeometricScore = Float.MAX_VALUE

            for (block in visionText.textBlocks) {
                for (line in block.lines) {
                    for (element in line.elements) {
                        val b = element.boundingBox ?: continue
                        val normEl = element.text.trim().trim { !it.isLetter() }.lowercase()
                        if (normEl.isBlank()) continue

                        val mapped = RectF(
                            left + b.left / upscale,
                            top + b.top / upscale,
                            left + b.right / upscale,
                            top + b.bottom / upscale,
                        )

                        // Must sit at or above the fingernail (never on a line below the red dot)
                        if (mapped.centerY() > tipY + maxBelowCenterPx) continue
                        val verticalGapAbove = (tipY - mapped.bottom).coerceAtLeast(0f)
                        if (verticalGapAbove > maxAbovePx) continue

                        // Horizontal distance from tipX to the word box's [left..right] span (0 if straddling tipX!)
                        val horizGap = when {
                            tipX < mapped.left -> mapped.left - tipX
                            tipX > mapped.right -> tipX - mapped.right
                            else -> 0f
                        }
                        if (horizGap > maxHorizGapPx) continue

                        // Candidate A: matches Gemini's word by strict Levenshtein distance & sits right above tip
                        if (normTarget.length >= 2) {
                            val editDist = levenshtein(normEl, normTarget)
                            if (editDist <= maxEditDist) {
                                // Heavily weight horizontal alignment with tipX so a duplicate word left/right never wins
                                val score = horizGap * 3.0f + verticalGapAbove * 1.2f + editDist * 18f
                                if (score < bestTextScore) {
                                    bestTextScore = score
                                    bestTextMatch = mapped
                                }
                            }
                        }

                        // Candidate B: purely geometric — word horizontally straddling tipX right above tipY
                        if (horizGap <= 10f && abs(normEl.length - normTarget.length) <= 3) {
                            val geoScore = horizGap * 4.0f + verticalGapAbove * 1.5f + abs(mapped.centerX() - tipX) * 0.4f
                            if (geoScore < bestGeometricScore) {
                                bestGeometricScore = geoScore
                                bestGeometricAbove = mapped
                            }
                        }
                    }
                }
            }

            if (bestTextMatch != null) return bestTextMatch
            if (bestGeometricAbove != null) return bestGeometricAbove
        } catch (t: Throwable) {
            Log.w(TAG, "OCR box snap failed; checking geometric fallback", t)
        } finally {
            if (ocrBitmap !== crop) ocrBitmap.recycle()
            crop.recycle()
        }

        // Validate Gemini's box: only keep it if it actually sits directly above fingertip without drifting left/right/down
        if (approxBox != null) {
            val horizGap = when {
                tipX < approxBox.left -> approxBox.left - tipX
                tipX > approxBox.right -> tipX - approxBox.right
                else -> 0f
            }
            val isAbove = approxBox.centerY() <= tipY + maxBelowCenterPx &&
                (tipY - approxBox.bottom) <= maxAbovePx
            if (horizGap <= 16f && isAbove) {
                return approxBox
            }
        }

        // Synthesize a clean box immediately straight above the red fingernail dot
        val estLineH = (approxBox?.height()?.takeIf { it in 10f..(source.height * 0.05f) })
            ?: (source.height * 0.018f).coerceAtLeast(18f)
        val estCharW = estLineH * 0.55f
        val estW = (normTarget.length.coerceIn(2, 16) * estCharW).coerceAtLeast(estLineH * 1.4f)
        val boxBottom = (tipY - 2f).coerceAtLeast(estLineH)
        val boxTop = (boxBottom - estLineH).coerceAtLeast(0f)
        val boxLeft = (tipX - estW / 2f).coerceIn(0f, (source.width - 2).toFloat())
        val boxRight = (tipX + estW / 2f).coerceIn(boxLeft + 2f, source.width.toFloat())
        return RectF(boxLeft, boxTop, boxRight, boxBottom)
    }

    private fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)
        for (i in a.indices) {
            curr[0] = i + 1
            for (j in b.indices) {
                val cost = if (a[i] == b[j]) 0 else 1
                curr[j + 1] = min(min(curr[j] + 1, prev[j + 1] + 1), prev[j] + cost)
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[b.length]
    }

    companion object {
        private const val TAG = "GeminiWordLookup"
    }
}
