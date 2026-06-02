package com.facesdk.facekit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Biometric-grade face aligner using a 5-point similarity transform.
 *
 * Up to five landmarks are mapped to the insightface ArcFace canonical positions
 * for a 112×112 output:
 *   Left eye   : (38.29, 51.70)
 *   Right eye  : (73.53, 51.50)
 *   Nose tip   : (56.03, 71.74)
 *   Left mouth : (41.55, 92.37)
 *   Right mouth: (70.73, 92.20)
 *
 * The transform is a least-squares similarity (uniform scale + rotation +
 * translation, no shear) estimated from however many landmarks are available.
 * This is the same alignment used by ArcFace, CosFace, and AdaFace training
 * pipelines. Without it embedding accuracy degrades 5-10 %.
 *
 * A Laplacian-variance sharpness gate is also provided so that blurry / motion-
 * smeared frames are rejected before being added to the enrollment buffer.
 */
object FaceAligner {

    const val OUTPUT_SIZE = 112

    /**
     * Minimum Laplacian variance of the aligned 112×112 crop. Frames below
     * this threshold are too blurry to produce a reliable embedding.
     */
    const val MIN_SHARPNESS = 80f

    // ArcFace / InsightFace canonical reference points at 112×112.
    // Source: insightface/python-package/insightface/utils/face_align.py
    private val DST = arrayOf(
        floatArrayOf(38.2946f, 51.6963f),  // left eye
        floatArrayOf(73.5318f, 51.5014f),  // right eye
        floatArrayOf(56.0252f, 71.7366f),  // nose tip
        floatArrayOf(41.5493f, 92.3655f),  // left mouth
        floatArrayOf(70.7299f, 92.2041f)   // right mouth
    )

    // ─── Public API ────────────────────────────────────────────────────────────

    /**
     * Returns a 112×112 aligned face crop.  Uses as many of the five landmark
     * points as ML Kit detected; falls back to a padded bounding-box crop only
     * when zero landmarks are available (should not happen in practice).
     */
    fun alignAndCrop(bitmap: Bitmap, face: DetectedFace): Bitmap {
        val (srcPts, dstPts) = buildLandmarkCorrespondences(face)
        if (srcPts.size >= 2) {
            val matrix = estimateSimilarityTransform(srcPts, dstPts)
            if (matrix != null) return warpToCanvas(bitmap, matrix)
        }
        return cropByBoundingBox(bitmap, face.boundingBox)
    }

    /**
     * Computes the Laplacian variance of [bmp] as a sharpness score.
     * Values below [MIN_SHARPNESS] indicate motion blur or out-of-focus.
     * The bitmap is downsampled to 64×64 before processing for speed.
     */
    fun computeSharpness(bmp: Bitmap): Float {
        val small = Bitmap.createScaledBitmap(bmp, 64, 64, true)
        val w = small.width; val h = small.height
        val pixels = IntArray(w * h)
        small.getPixels(pixels, 0, w, 0, 0, w, h)
        if (small !== bmp) small.recycle()

        fun grey(p: Int): Float {
            val r = (p shr 16 and 0xFF).toFloat()
            val g = (p shr 8  and 0xFF).toFloat()
            val b = (p        and 0xFF).toFloat()
            return 0.299f * r + 0.587f * g + 0.114f * b
        }
        fun px(x: Int, y: Int) = grey(pixels[y * w + x])

        var sum = 0f; var sumSq = 0f; var n = 0
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val lap = 4f * px(x, y) - px(x - 1, y) - px(x + 1, y) - px(x, y - 1) - px(x, y + 1)
                sum += lap; sumSq += lap * lap; n++
            }
        }
        if (n == 0) return 0f
        val mean = sum / n
        return sumSq / n - mean * mean   // variance of Laplacian
    }

    // ─── Private helpers ───────────────────────────────────────────────────────

    /**
     * Pairs each detected (non-null) landmark with its canonical DST position.
     * The ordering is: left eye, right eye, nose tip, left mouth, right mouth.
     */
    private fun buildLandmarkCorrespondences(
        face: DetectedFace
    ): Pair<List<FloatArray>, List<FloatArray>> {
        val detected = listOf(
            face.leftEye, face.rightEye, face.noseTip, face.mouthLeft, face.mouthRight
        )
        val srcList = mutableListOf<FloatArray>()
        val dstList = mutableListOf<FloatArray>()
        for (i in detected.indices) {
            val lm = detected[i] ?: continue
            srcList.add(floatArrayOf(lm.x, lm.y))
            dstList.add(DST[i])
        }
        return Pair(srcList, dstList)
    }

    /**
     * Least-squares similarity transform (uniform scale + rotation + translation).
     *
     * Solves for coefficients [a, b, tx, ty] such that for each correspondence i:
     *   u_i = a·x_i − b·y_i + tx
     *   v_i = b·x_i + a·y_i + ty
     * where a = s·cos θ, b = s·sin θ.
     *
     * The closed-form solution is:
     *   a  = Σ(uᵢxᵢ + vᵢyᵢ) / Σ(xᵢ² + yᵢ²)      (in mean-centred coords)
     *   b  = Σ(vᵢxᵢ − uᵢyᵢ) / Σ(xᵢ² + yᵢ²)
     *   tx = ū − a·x̄ + b·ȳ
     *   ty = v̄ − b·x̄ − a·ȳ
     *
     * @return Android [Matrix] encoding the transform, or null on degenerate input.
     */
    private fun estimateSimilarityTransform(
        src: List<FloatArray>,
        dst: List<FloatArray>
    ): Matrix? {
        val n = src.size
        if (n < 2) return null

        var xBar = 0f; var yBar = 0f; var uBar = 0f; var vBar = 0f
        for (i in 0 until n) {
            xBar += src[i][0]; yBar += src[i][1]
            uBar += dst[i][0]; vBar += dst[i][1]
        }
        xBar /= n; yBar /= n; uBar /= n; vBar /= n

        var num1 = 0f; var num2 = 0f; var denom = 0f
        for (i in 0 until n) {
            val xi = src[i][0] - xBar; val yi = src[i][1] - yBar
            val ui = dst[i][0] - uBar; val vi = dst[i][1] - vBar
            num1  += ui * xi + vi * yi
            num2  += vi * xi - ui * yi
            denom += xi * xi + yi * yi
        }
        if (denom < 1e-6f) return null

        val a  = num1 / denom   // s·cos θ
        val b  = num2 / denom   // s·sin θ
        val tx = uBar - a * xBar + b * yBar
        val ty = vBar - b * xBar - a * yBar

        // Android Matrix row-major layout:
        //   [MSCALE_X, MSKEW_X,  MTRANS_X,
        //    MSKEW_Y,  MSCALE_Y, MTRANS_Y,
        //    MPERSP_0, MPERSP_1, MPERSP_2]
        // x' = MSCALE_X·x + MSKEW_X·y + MTRANS_X  →  a·x − b·y + tx  ✓
        // y' = MSKEW_Y·x  + MSCALE_Y·y + MTRANS_Y  →  b·x + a·y + ty  ✓
        val m = Matrix()
        m.setValues(floatArrayOf(a, -b, tx, b, a, ty, 0f, 0f, 1f))
        return m
    }

    /** Renders [src] through [matrix] onto a fresh [OUTPUT_SIZE]×[OUTPUT_SIZE] bitmap. */
    private fun warpToCanvas(src: Bitmap, matrix: Matrix): Bitmap {
        val out = Bitmap.createBitmap(OUTPUT_SIZE, OUTPUT_SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint().apply { isFilterBitmap = true; isAntiAlias = true }
        canvas.drawBitmap(src, matrix, paint)
        return out
    }

    private fun cropByBoundingBox(bitmap: Bitmap, box: Rect): Bitmap {
        val padX = (box.width()  * 0.3f).toInt()
        val padY = (box.height() * 0.3f).toInt()
        val cropLeft  = max(0, box.left   - padX)
        val cropTop   = max(0, box.top    - padY)
        val cropRight = min(bitmap.width,  box.right  + padX)
        val cropBot   = min(bitmap.height, box.bottom + padY)
        val cw = cropRight - cropLeft; val ch = cropBot - cropTop
        if (cw <= 0 || ch <= 0) return Bitmap.createScaledBitmap(bitmap, OUTPUT_SIZE, OUTPUT_SIZE, true)
        val cropped = Bitmap.createBitmap(bitmap, cropLeft, cropTop, cw, ch)
        val scaled  = Bitmap.createScaledBitmap(cropped, OUTPUT_SIZE, OUTPUT_SIZE, true)
        if (cropped !== scaled) cropped.recycle()
        return scaled
    }
}
