package com.facesdk.facekit

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.roundToInt

/**
 * Dual-model face anti-spoofing — MiniFASNetV2 (scale 2.7) + MiniFASNetV1SE (scale 4.0) [M6]
 * plus MobileNetV3-small [M8] via ONNX Runtime.
 * Reference: github.com/minivision-ai/Silent-Face-Anti-Spoofing
 *
 * M6 Input: 80×80, BGR, raw float32 [0, 255], NO normalization.
 *           Output: [1,3] logits → softmax → index 1 = P(real).
 *
 * M8 Input: 256×256, RGB, float32 [0, 1] (divide by 255).
 *           Output: [1,2] logits → softmax → index 1 = P(real).
 *           ONNX class order: [fake=0, real=1] (from n.onnx.txt).
 */
class FaceAntiSpoof(context: Context) {

    companion object {
        // M6 — MiniFASNet (TFLite)
        private const val MODEL_2_7       = "spoof_model_scale_2_7.tflite"
        private const val MODEL_4_0       = "spoof_model_scale_4_0.tflite"
        private const val SCALE_2_7       = 2.7f
        private const val SCALE_4_0       = 4.0f
        private const val M6_INPUT_SIZE   = 80
        // M8 — MobileNetV3-small (ONNX)
        private const val MODEL_M8        = "spoof_model_m8.onnx"
        private const val M8_INPUT_SIZE   = 256
        private const val M8_SCALE        = 1.5f   // bbox margin from reference (margin_w_left/right/h = 1.5)

        private const val PIXEL_SIZE      = 3
        // MiniFASNet 3-class convention: [spoof_print=0, real=1, unknown=2]
        private const val M6_REAL_IDX     = 1
        // M8 ONNX class order (n.onnx.txt): [fake=0, real=1]
        private const val M8_REAL_IDX     = 1
        const val DEFAULT_THRESHOLD       = 0.5f
    }

    // M6 TFLite models
    private data class TFLiteModelInfo(val interp: Interpreter, val outputClasses: Int)
    private var model27: TFLiteModelInfo? = null
    private var model40: TFLiteModelInfo? = null

    // M8 ONNX model
    private val ortEnv: OrtEnvironment = OrtEnvironment.getEnvironment()
    private var ortSession: OrtSession? = null

    var lastNNScore: Float = 0f; private set

    val isAvailable: Boolean get() = model27 != null || model40 != null

    init {
        model27   = tryLoadTFLite(context, MODEL_2_7)
        model40   = tryLoadTFLite(context, MODEL_4_0)
        ortSession = tryLoadONNX(context, MODEL_M8)
        if (!isAvailable) android.util.Log.w("FaceAntiSpoof", "No M6 models found")
        if (ortSession == null) android.util.Log.w("FaceAntiSpoof", "M8 ONNX model not loaded")
    }

    private fun tryLoadTFLite(context: Context, file: String): TFLiteModelInfo? {
        return try {
            val afd = context.assets.openFd(file)
            val buf = FileInputStream(afd.fileDescriptor).channel
                .map(FileChannel.MapMode.READ_ONLY, afd.startOffset, afd.declaredLength)
            val interp = Interpreter(buf, Interpreter.Options().apply { setNumThreads(2) })
            val outShape = interp.getOutputTensor(0).shape()
            val nClasses = if (outShape.size >= 2) outShape[1] else outShape[0]
            android.util.Log.w("FaceAntiSpoof", "Loaded $file classes=$nClasses")
            TFLiteModelInfo(interp, nClasses)
        } catch (e: Exception) {
            android.util.Log.e("FaceAntiSpoof", "Failed to load $file: ${e.message}")
            null
        }
    }

    private fun tryLoadONNX(context: Context, file: String): OrtSession? {
        return try {
            val bytes = context.assets.open(file).readBytes()
            val opts  = OrtSession.SessionOptions().apply { setIntraOpNumThreads(2) }
            val session = ortEnv.createSession(bytes, opts)
            android.util.Log.w("FaceAntiSpoof", "Loaded M8 ONNX: $file " +
                "in=${session.inputNames} out=${session.outputNames}")
            session
        } catch (e: Exception) {
            android.util.Log.e("FaceAntiSpoof", "Failed to load M8 ONNX $file: ${e.message}")
            null
        }
    }

    fun realProbability(frame: Bitmap, bbox: Rect): Float {
        var sum   = 0f
        var count = 0

        // M6: two TFLite models averaged
        fun addM6(m: TFLiteModelInfo?, scale: Float, tag: String) {
            m ?: return
            val p = runM6Model(m, frame, bbox, scale, tag)
            if (p >= 0f) { sum += p; count++ }
        }
        addM6(model27, SCALE_2_7, "27")
        addM6(model40, SCALE_4_0, "40")

        // M8: ONNX model
        ortSession?.let { sess ->
            val p = runM8Model(sess, frame, bbox)
            if (p >= 0f) { sum += p; count++ }
        }

        val avg = if (count > 0) sum / count else 1.0f
        lastNNScore = avg
        android.util.Log.w("FaceAntiSpoof", "combined avg=$avg live=${avg >= DEFAULT_THRESHOLD}")
        return avg
    }

    // ─── M6 inference ────────────────────────────────────────────────────────

    private fun runM6Model(m: TFLiteModelInfo, frame: Bitmap, bbox: Rect, scale: Float, tag: String): Float {
        return try {
            val crop = faceCrop(frame, bbox, scale, M6_INPUT_SIZE)
            val buf  = m6ToByteBuffer(crop)
            crop.recycle()

            val out = Array(1) { FloatArray(m.outputClasses) }
            m.interp.run(buf, out)

            val probs = softmax(out[0])
            android.util.Log.w("FaceAntiSpoof",
                "M6-$tag raw=[${out[0].joinToString()}] prob=[${probs.joinToString()}]")
            probs[M6_REAL_IDX.coerceAtMost(m.outputClasses - 1)]
        } catch (e: Exception) {
            android.util.Log.e("FaceAntiSpoof", "M6-$tag error: ${e.message}")
            -1f
        }
    }

    /** M6 preprocessing: 80×80 crop, BGR channel order, raw float [0, 255], NO normalization. */
    private fun m6ToByteBuffer(bitmap: Bitmap): ByteBuffer {
        val buf = ByteBuffer.allocateDirect(4 * M6_INPUT_SIZE * M6_INPUT_SIZE * PIXEL_SIZE)
        buf.order(ByteOrder.nativeOrder())
        val pixels = IntArray(M6_INPUT_SIZE * M6_INPUT_SIZE)
        bitmap.getPixels(pixels, 0, M6_INPUT_SIZE, 0, 0, M6_INPUT_SIZE, M6_INPUT_SIZE)
        for (px in pixels) {
            buf.putFloat(( px         and 0xFF).toFloat())   // B
            buf.putFloat(((px shr 8)  and 0xFF).toFloat())   // G
            buf.putFloat(((px shr 16) and 0xFF).toFloat())   // R
        }
        return buf
    }

    // ─── M8 inference ────────────────────────────────────────────────────────

    private fun runM8Model(sess: OrtSession, frame: Bitmap, bbox: Rect): Float {
        return try {
            val crop = m8Crop(frame, bbox)
            val arr  = m8ToFloatArray(crop)
            crop.recycle()

            // ORT expects [1, 3, 256, 256] NCHW float32
            val floatBuf = java.nio.FloatBuffer.wrap(arr)
            val shape = longArrayOf(1, 3, M8_INPUT_SIZE.toLong(), M8_INPUT_SIZE.toLong())
            val tensor = OnnxTensor.createTensor(ortEnv, floatBuf, shape)
            val inputName = sess.inputNames.iterator().next()
            val result = sess.run(mapOf(inputName to tensor))
            val outputName = sess.outputNames.iterator().next()
            @Suppress("UNCHECKED_CAST")
            val logits = (result[outputName].get().value as Array<FloatArray>)[0]
            tensor.close(); result.close()

            val probs = softmax(logits)
            android.util.Log.w("FaceAntiSpoof",
                "M8 raw=[${logits.joinToString()}] prob=[${probs.joinToString()}]")
            probs[M8_REAL_IDX.coerceAtMost(probs.size - 1)]
        } catch (e: Exception) {
            android.util.Log.e("FaceAntiSpoof", "M8 error: ${e.message}")
            -1f
        }
    }

    /**
     * M8 crop: expand bbox by 1.5× margin on all sides (matching reference get_bbox_with_margin),
     * pad to square, resize to 256×256.
     */
    private fun m8Crop(bitmap: Bitmap, bbox: Rect): Bitmap {
        val bw = bbox.width()
        val bh = bbox.height()
        var x  = bbox.left   - (bw * M8_SCALE).toInt()
        var y  = bbox.top    - (bh * M8_SCALE).toInt()
        var w  = (bw + bw * M8_SCALE * 2).toInt()
        var h  = (bh + bh * M8_SCALE * 2).toInt()
        x = x.coerceAtLeast(0); y = y.coerceAtLeast(0)
        w = w.coerceAtMost(bitmap.width  - x)
        h = h.coerceAtMost(bitmap.height - y)
        w = w.coerceAtLeast(1); h = h.coerceAtLeast(1)

        val cropped = Bitmap.createBitmap(bitmap, x, y, w, h)

        // Pad shorter side to make it square (black padding)
        val side   = maxOf(w, h)
        val square = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(square)
        val offX   = (side - w) / 2
        val offY   = (side - h) / 2
        canvas.drawBitmap(cropped, offX.toFloat(), offY.toFloat(), null)
        if (cropped !== square) cropped.recycle()

        val scaled = Bitmap.createScaledBitmap(square, M8_INPUT_SIZE, M8_INPUT_SIZE, true)
        if (square !== scaled) square.recycle()
        return scaled
    }

    /** M8 preprocessing: 256×256 RGB float [0, 1]. Returns NCHW float array. */
    private fun m8ToFloatArray(bitmap: Bitmap): FloatArray {
        val pixels = IntArray(M8_INPUT_SIZE * M8_INPUT_SIZE)
        bitmap.getPixels(pixels, 0, M8_INPUT_SIZE, 0, 0, M8_INPUT_SIZE, M8_INPUT_SIZE)
        val n = M8_INPUT_SIZE * M8_INPUT_SIZE
        val arr = FloatArray(3 * n)
        // NCHW layout: channel R first, then G, then B (RGB, normalized to [0,1])
        for (i in 0 until n) {
            val px = pixels[i]
            arr[i]         = ((px shr 16) and 0xFF) / 255.0f   // R channel
            arr[n     + i] = ((px shr 8)  and 0xFF) / 255.0f   // G channel
            arr[2 * n + i] = ( px         and 0xFF) / 255.0f   // B channel
        }
        return arr
    }

    // ─── Shared helpers ───────────────────────────────────────────────────────

    private fun softmax(logits: FloatArray): FloatArray {
        val max = logits.max()
        val exp = FloatArray(logits.size) { kotlin.math.exp((logits[it] - max).toDouble()).toFloat() }
        val sum = exp.sum()
        return FloatArray(exp.size) { exp[it] / sum }
    }

    /**
     * Scale-limited crop matching Python generate_patches.py:
     * limits scale so the expanded box fits within the image (preserving square aspect ratio),
     * then shifts box to stay within bounds rather than clamping edges.
     */
    private fun faceCrop(bitmap: Bitmap, bbox: Rect, scale: Float, outSize: Int): Bitmap {
        val bboxW = bbox.width().toFloat()
        val bboxH = bbox.height().toFloat()
        val scaleLimited = minOf(scale,
            (bitmap.width  - 1) / bboxW,
            (bitmap.height - 1) / bboxH)
        val cx = bbox.left + bboxW / 2f
        val cy = bbox.top  + bboxH / 2f
        val halfW = bboxW * scaleLimited / 2f
        val halfH = bboxH * scaleLimited / 2f
        var left   = (cx - halfW).roundToInt()
        var top    = (cy - halfH).roundToInt()
        var right  = (cx + halfW).roundToInt()
        var bottom = (cy + halfH).roundToInt()
        if (left  < 0)              { right  -= left;                  left   = 0 }
        if (top   < 0)              { bottom -= top;                   top    = 0 }
        if (right  > bitmap.width)  { left   -= (right - bitmap.width);  right  = bitmap.width }
        if (bottom > bitmap.height) { top    -= (bottom - bitmap.height); bottom = bitmap.height }
        left   = left.coerceAtLeast(0)
        top    = top.coerceAtLeast(0)
        right  = right.coerceAtMost(bitmap.width)
        bottom = bottom.coerceAtMost(bitmap.height)
        val w = (right - left).coerceAtLeast(1)
        val h = (bottom - top).coerceAtLeast(1)
        val cropped = Bitmap.createBitmap(bitmap, left, top, w, h)
        val scaled  = Bitmap.createScaledBitmap(cropped, outSize, outSize, true)
        if (cropped !== scaled) cropped.recycle()
        return scaled
    }

    fun close() {
        model27?.interp?.close(); model27 = null
        model40?.interp?.close(); model40 = null
        ortSession?.close(); ortSession = null
        ortEnv.close()
    }
}
