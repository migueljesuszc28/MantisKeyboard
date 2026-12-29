package com.example.mantiskeyboard.ui.settings.themes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.media.ExifInterface
import android.net.Uri
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import androidx.core.graphics.toColorInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

class CropImageView(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    private var bitmap: Bitmap? = null
    private val matrix = Matrix()
    private val matrixValues = FloatArray(9)
    private val mappedImageRect = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val dimOverlayColor = "#AA000000".toColorInt()

    private var cropRect = RectF()

    private val scaleDetector =
        ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val b = bitmap ?: return false
                if (b.isRecycled || cropRect.isEmpty) return false
                val minScale = max(cropRect.width() / b.width, cropRect.height() / b.height)
                val maxScale = minScale * 6f
                matrix.getValues(matrixValues)
                val currentScale = matrixValues[Matrix.MSCALE_X].coerceAtLeast(0.0001f)
                val targetScale = (currentScale * detector.scaleFactor).coerceIn(minScale, maxScale)
                val clampedFactor = targetScale / currentScale
                matrix.postScale(clampedFactor, clampedFactor, detector.focusX, detector.focusY)
                clampTranslationToCropRect()
                invalidate()
                return true
            }
        })

    private val gestureDetector =
        GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onScroll(
                e1: MotionEvent?,
                e2: MotionEvent,
                distanceX: Float,
                distanceY: Float
            ): Boolean {
                matrix.postTranslate(-distanceX, -distanceY)
                clampTranslationToCropRect()
                invalidate()
                return true
            }

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                performClick()
                return true
            }
        })

    fun setImageBitmap(newBitmap: Bitmap?) {
        // En API 26+, soltar la referencia permite al GC liberar sin carreras contra createCroppedBitmapAsync
        bitmap = newBitmap
        centerImage()
        invalidate()
    }

    fun setImageUri(uri: Uri) {
        val decoded = decodeSampledBitmap(context, uri)
        if (decoded != null) {
            setImageBitmap(decoded)
        }
    }

    fun setCropRect(rect: RectF) {
        if (cropRect == rect) return
        cropRect = RectF(rect)
        centerImage()
        invalidate()
    }

    private fun centerImage() {
        val b = bitmap ?: return
        if (b.isRecycled || width == 0 || height == 0 || cropRect.isEmpty) return

        matrix.reset()
        val scale = max(cropRect.width() / b.width, cropRect.height() / b.height)
        matrix.postScale(scale, scale)
        val dx = cropRect.left + (cropRect.width() - b.width * scale) / 2f
        val dy = cropRect.top + (cropRect.height() - b.height * scale) / 2f
        matrix.postTranslate(dx, dy)
        clampTranslationToCropRect()
    }

    private fun clampTranslationToCropRect() {
        val b = bitmap ?: return
        if (b.isRecycled || cropRect.isEmpty) return
        mappedImageRect.set(0f, 0f, b.width.toFloat(), b.height.toFloat())
        matrix.mapRect(mappedImageRect)
        var dx = 0f
        var dy = 0f
        if (mappedImageRect.left > cropRect.left) {
            dx = cropRect.left - mappedImageRect.left
        } else if (mappedImageRect.right < cropRect.right) {
            dx = cropRect.right - mappedImageRect.right
        }
        if (mappedImageRect.top > cropRect.top) {
            dy = cropRect.top - mappedImageRect.top
        } else if (mappedImageRect.bottom < cropRect.bottom) {
            dy = cropRect.bottom - mappedImageRect.bottom
        }
        if (dx != 0f || dy != 0f) {
            matrix.postTranslate(dx, dy)
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (changed) centerImage()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        // No reciclar explícitamente aquí: una coroutine createCroppedBitmapAsync() en curso podría estar leyendo el bitmap.
        bitmap = null
    }

    override fun onDraw(canvas: Canvas) {
        val b = bitmap ?: return
        if (b.isRecycled) return
        canvas.drawBitmap(b, matrix, paint)

        if (!cropRect.isEmpty) {
            val oldColor = paint.color
            val oldStyle = paint.style

            // Draw dim overlay (Darker as in GBoard)
            paint.color = dimOverlayColor
            paint.style = Paint.Style.FILL

            // Top
            canvas.drawRect(0f, 0f, width.toFloat(), cropRect.top, paint)
            // Bottom
            canvas.drawRect(0f, cropRect.bottom, width.toFloat(), height.toFloat(), paint)
            // Left
            canvas.drawRect(0f, cropRect.top, cropRect.left, cropRect.bottom, paint)
            // Right
            canvas.drawRect(cropRect.right, cropRect.top, width.toFloat(), cropRect.bottom, paint)

            paint.color = oldColor
            paint.style = oldStyle
        }
    }

    companion object {
        fun decodeSampledBitmap(context: Context, uri: Uri, maxDim: Int = 2048): Bitmap? {
            return try {
                val boundsOptions = BitmapFactory.Options().apply {
                    inJustDecodeBounds = true
                }
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, boundsOptions)
                }

                var sampleSize = 1
                while ((boundsOptions.outWidth / sampleSize) > maxDim ||
                    (boundsOptions.outHeight / sampleSize) > maxDim
                ) {
                    sampleSize *= 2
                }

                val decodeOptions = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, decodeOptions)
                } ?: return null

                val orientation = try {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        ExifInterface(stream).getAttributeInt(
                            ExifInterface.TAG_ORIENTATION,
                            ExifInterface.ORIENTATION_NORMAL
                        )
                    } ?: ExifInterface.ORIENTATION_NORMAL
                } catch (_: Exception) {
                    ExifInterface.ORIENTATION_NORMAL
                }

                val exifMatrix = Matrix()
                when (orientation) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> exifMatrix.postRotate(90f)
                    ExifInterface.ORIENTATION_ROTATE_180 -> exifMatrix.postRotate(180f)
                    ExifInterface.ORIENTATION_ROTATE_270 -> exifMatrix.postRotate(270f)
                    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> exifMatrix.postScale(-1f, 1f)
                    ExifInterface.ORIENTATION_FLIP_VERTICAL -> exifMatrix.postScale(1f, -1f)
                    ExifInterface.ORIENTATION_TRANSPOSE -> {
                        exifMatrix.postRotate(90f)
                        exifMatrix.postScale(-1f, 1f)
                    }
                    ExifInterface.ORIENTATION_TRANSVERSE -> {
                        exifMatrix.postRotate(270f)
                        exifMatrix.postScale(-1f, 1f)
                    }
                    else -> return decoded
                }

                Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, exifMatrix, true)
            } catch (e: Exception) {
                e.printStackTrace()
                null
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    suspend fun createCroppedBitmapAsync(): Bitmap? {
        val b = bitmap ?: return null
        if (b.isRecycled || cropRect.isEmpty) return null
        val matrixCopy = Matrix(matrix)
        val cropCopy = RectF(cropRect)
        return withContext(Dispatchers.Default) {
            if (b.isRecycled) return@withContext null
            val inv = Matrix()
            if (!matrixCopy.invert(inv)) return@withContext null
            val mappedRect = RectF()
            inv.mapRect(mappedRect, cropCopy)
            val left = max(0f, mappedRect.left).toInt()
            val top = max(0f, mappedRect.top).toInt()
            val right = min(b.width.toFloat(), mappedRect.right).toInt()
            val bottom = min(b.height.toFloat(), mappedRect.bottom).toInt()
            if (right <= left || bottom <= top) return@withContext null
            Bitmap.createBitmap(b, left, top, right - left, bottom - top)
        }
    }
}