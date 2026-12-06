package com.sarotech.lteditor.editor

import android.graphics.Bitmap
import android.graphics.Color
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.nio.ByteBuffer
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class EdgeAwarePortraitSegmenter {

    private val options = SelfieSegmenterOptions.Builder()
        .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
        .enableRawSizeMask()
        .build()

    private val segmenter = Segmentation.getClient(options)

    suspend fun generateMask(source: Bitmap): Bitmap = suspendCancellableCoroutine { cont ->
        val inputImage = InputImage.fromBitmap(source, 0)
        segmenter.process(inputImage)
            .addOnSuccessListener { mask ->
                val width = mask.width
                val height = mask.height
                val buffer: ByteBuffer = mask.buffer
                buffer.rewind()

                val pixels = IntArray(width * height)
                for (i in 0 until width * height) {
                    val confidence = buffer.float.coerceIn(0f, 1f)
                    val alpha = (confidence * 255f).toInt()
                    pixels[i] = Color.argb(255, alpha, alpha, alpha)
                }

                val maskBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                maskBitmap.setPixels(pixels, 0, width, 0, 0, width, height)
                cont.resume(maskBitmap)
            }
            .addOnFailureListener { e ->
                cont.resumeWithException(e)
            }
    }

    fun close() {
        segmenter.close()
    }
}
