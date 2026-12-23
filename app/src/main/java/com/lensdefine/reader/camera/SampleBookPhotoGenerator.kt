package com.lensdefine.reader.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import java.io.File
import java.io.FileOutputStream

/**
 * Generates a crisp synthetic book page image in cacheDir so MockDeviceKit has a valid
 * photo ready for end-to-end camera capture testing without requiring manual gallery setup.
 */
object SampleBookPhotoGenerator {

    fun ensureSampleBookPhotoUri(context: Context): Uri {
        val file = File(context.cacheDir, "mock_book_page.png")
        if (!file.exists()) {
            val bitmap = createSampleBookBitmap()
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            bitmap.recycle()
        }
        return Uri.fromFile(file)
    }

    private fun createSampleBookBitmap(): Bitmap {
        val width = 1080
        val height = 720
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // Warm paper background
        canvas.drawColor(Color.rgb(248, 244, 232))

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(30, 30, 30)
            textSize = 44f
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(42, 42, 42)
            textSize = 38f
            typeface = Typeface.SERIF
        }
        val markerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(210, 80, 60)
            style = Paint.Style.STROKE
            strokeWidth = 6f
        }

        canvas.drawText("CHAPTER IV — NOTES ON TIME", 80f, 120f, titlePaint)

        val lines = listOf(
            "The morning light across the valley was",
            "brief and ephemeral, vanishing almost as",
            "soon as the travelers noticed its glow",
            "upon the distant ridge.",
        )
        var y = 240f
        lines.forEach { line ->
            canvas.drawText(line, 80f, y, bodyPaint)
            y += 72f
        }

        // Visual indicator under the word "ephemeral"
        canvas.drawLine(285f, 330f, 475f, 330f, markerPaint)

        return bitmap
    }
}
