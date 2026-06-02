package com.facesdk.facekit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PointF
import android.util.Base64
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.facemesh.FaceMeshDetection
import com.google.mlkit.vision.facemesh.FaceMeshDetectorOptions
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Validates that the full face is visible in the enrollment crop using
 * ML Kit Face Mesh Detection (478 3D landmark points).
 *
 * Strategy:
 *   1. If face mesh detection fails entirely → face is too occluded to fit
 *      a mesh model → reject. This is the primary occlusion gate.
 *   2. Silhouette clipping check: face oval points near crop edges → partial face.
 *   3. Symmetry check: nose-bridge vs ear distance ratio → profile/turned view.
 *   4. Lower-face Z-variance: on a real unoccluded face the lower landmarks
 *      (nose tip, lips, chin) form a curved 3D surface with meaningful depth
 *      variation. When occluded by a flat object (hand palm, mask, paper) the
 *      fitting collapses → low Z variance → reject.
 *
 * No model file download required — ML Kit bundles the face mesh model.
 */
class FaceMeshValidator(@Suppress("UNUSED_PARAMETER") context: Context) {

    /**
     * Result returned by [validate].
     *
     * @param rejectionReason  null = face accepted; non-null = rejection code string.
     * @param fivePtLandmarks  The 5 ArcFace anchor points in bitmap-pixel coordinates
     *                          extracted from the FaceMesh result.  null on rejection or
     *                          when the mesh is unavailable.
     * @param meshBlobB64      Base64-encoded little-endian float32 array of all 468×3
     *                          mesh coordinates [x0,y0,z0, x1,y1,z1, …] in the
     *                          256×256 enrollment crop coordinate space (~7.5 KB).
     *                          null on rejection or when the mesh is unavailable.
     */
    data class ValidationResult(
        val rejectionReason: String?,
        val fivePtLandmarks: FivePtLandmarks?,
        val meshBlobB64: String?
    )

    /**
     * The 5 facial anchor points for the ArcFace similarity transform,
     * derived from MediaPipe FaceMesh 3D positions for superior sub-pixel
     * landmark accuracy compared to ML Kit's 2D estimates.
     */
    data class FivePtLandmarks(
        val leftEye:    PointF,
        val rightEye:   PointF,
        val noseTip:    PointF,
        val leftMouth:  PointF,
        val rightMouth: PointF
    )

    companion object {
        private const val TAG = "FaceMeshValidator"

        // Face Oval / silhouette indices (canonical 468-point topology)
        private val SILHOUETTE_INDICES = intArrayOf(
            10, 338, 297, 332, 284, 251, 389, 356, 454, 323, 361, 288,
            397, 365, 379, 378, 400, 377, 152, 148, 176, 149, 150, 136,
            172, 58, 132, 93, 234, 127, 162, 21, 54, 103, 67, 109
        )

        // Lower-face landmark indices for Z-depth variance check
        // (nose, lips, chin, philtrum — the region most commonly occluded)
        private val LOWER_FACE_Z_INDICES = intArrayOf(
            0, 267, 269, 270, 409, 291, 375, 321, 405, 314,
            17, 84, 181, 91, 146, 61, 185, 40, 39, 37,
            1, 2, 5, 4, 94, 97
        )

        // A real face in a 256×256 crop shows ≥ 50 variance units across lower
        // landmarks. A flat occluder collapses Z to near-zero variance.
        private const val MIN_LOWER_Z_VARIANCE = 50f

        // ── MediaPipe 468-point indices for ArcFace 5-point alignment ──────────────
        // Averaging multiple contour points per landmark gives sub-pixel accuracy
        // vs. using a single point index.
        //
        // Convention (same as ML Kit): "left" = person's anatomical left = camera right.
        // MediaPipe canonical topology ref:
        //   https://github.com/google/mediapipe/blob/master/mediapipe/modules/face_geometry/data/canonical_face_model_uv_visualization.png
        //
        private val LEFT_EYE_INDICES  = intArrayOf(33, 133, 160, 159, 158, 144, 153, 145)
        private val RIGHT_EYE_INDICES = intArrayOf(263, 362, 387, 386, 385, 373, 380, 374)
        private const val NOSE_TIP_IDX    = 4
        private const val LEFT_MOUTH_IDX  = 61
        private const val RIGHT_MOUTH_IDX = 291
    }

    private val detector = FaceMeshDetection.getClient(
        FaceMeshDetectorOptions.Builder()
            .setUseCase(FaceMeshDetectorOptions.FACE_MESH)
            .build()
    )

    val isAvailable: Boolean get() = true

    /**
     * Runs face mesh detection on [bitmap] (expected 256×256 padded face crop).
     * Blocks the calling thread — must be called from a non-main thread.
     * @return [ValidationResult] with rejectionReason=null when the face is
     *         fully visible, otherwise a non-null rejection code.
     *         [ValidationResult.fivePtLandmarks] and [ValidationResult.meshBlobB64]
     *         are populated on acceptance so the caller can perform a high-quality
     *         FaceMesh-based similarity-transform alignment.
     */
    fun validate(bitmap: Bitmap): ValidationResult {
        val image = InputImage.fromBitmap(bitmap, 0)
        val meshes = try {
            Tasks.await(detector.process(image))
        } catch (e: Exception) {
            Log.e(TAG, "face mesh detection error: ${e.message}")
            return ValidationResult(null, null, null)  // fail-open on error
        }

        // Primary gate: mesh fitting failed → face is too occluded / not visible
        if (meshes.isEmpty()) {
            Log.d(TAG, "no face mesh returned — face occluded or not fully visible")
            return ValidationResult("face_not_fully_visible", null, null)
        }

        val points = meshes[0].allPoints
        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()
        val margin = w * 0.08f  // 8 % of 256 px ≈ 20 px

        // 1. Silhouette clipping: any face-oval point near the crop edge
        for (idx in SILHOUETTE_INDICES) {
            if (idx >= points.size) continue
            val p = points[idx].position
            if (p.x < margin || p.x > w - margin ||
                p.y < margin || p.y > h - margin) {
                Log.d(TAG, "silhouette pt $idx clipped: x=${p.x} y=${p.y}")
                return ValidationResult("partial_face", null, null)
            }
        }

        // 2. Symmetry: nose-bridge (168) to left-ear (234) vs right-ear (454)
        if (168 < points.size && 234 < points.size && 454 < points.size) {
            val noseX     = points[168].position.x
            val leftDist  = kotlin.math.abs(noseX - points[234].position.x)
            val rightDist = kotlin.math.abs(noseX - points[454].position.x)
            if (leftDist > 1f && rightDist > 1f) {
                val ratio = maxOf(leftDist, rightDist) / minOf(leftDist, rightDist)
                Log.d(TAG, "symmetry ratio=%.2f".format(ratio))
                if (ratio > 1.6f) return ValidationResult("face_turned", null, null)
            }
        }

        // 3. Lower-face Z-variance: real face → curved surface → high variance.
        //    Flat occluder (hand palm, paper, mask) → collapsed surface → low variance.
        val zValues = mutableListOf<Float>()
        for (idx in LOWER_FACE_Z_INDICES) {
            if (idx < points.size) zValues.add(points[idx].position.z)
        }
        if (zValues.size >= 10) {
            var sum = 0f
            for (z in zValues) sum += z
            val mean = sum / zValues.size
            var varSum = 0f
            for (z in zValues) { val d = z - mean; varSum += d * d }
            val variance = varSum / zValues.size
            Log.d(TAG, "lower-face Z variance=%.1f mean=%.1f".format(variance, mean))
            if (variance < MIN_LOWER_Z_VARIANCE) {
                return ValidationResult("lower_face_occluded", null, null)
            }
        }

        // 4. Vertical proportion check (2D Y coordinates).
        //    ML Kit face mesh is a generative model — it will fit landmarks to whatever
        //    is in the lower face, including fingers. The model's strong 3D prior keeps
        //    landmarks plausible-looking even on occluded faces. However, when fingers
        //    sit across the mouth, the fitted mouth corners get pushed UP toward the
        //    nose (fingers are higher than real lips), so the mouth-fraction drops.
        //    Similarly, fingers covering the chin compress the nose-to-chin span.
        //    These proportion checks catch BOTH scenarios.
        if (4 < points.size && 152 < points.size) {
            val noseTipY  = points[4].position.y
            val chinY     = points[152].position.y
            val noseToChin = chinY - noseTipY

            // Nose-to-chin must span at least 18 % of the crop height.
            // Fingers crushing/replacing the chin region collapse this distance.
            val minSpan = bitmap.height * 0.18f
            Log.d(TAG, "nose-to-chin span=%.1f minSpan=%.1f".format(noseToChin, minSpan))
            if (noseToChin < minSpan) {
                return ValidationResult("lower_face_occluded", null, null)
            }

            // Mouth corners (61 = left, 291 = right) must sit at 25–70 % of the
            // way from nose tip to chin. Fingers sitting just below the nose pull
            // the fitted "mouth" up → fraction < 0.25.
            if (61 < points.size && 291 < points.size) {
                val mouthY = (points[61].position.y + points[291].position.y) / 2f
                val mouthFraction = (mouthY - noseTipY) / noseToChin
                Log.d(TAG, "mouth fraction=%.2f (nose=%.1f mouth=%.1f chin=%.1f)"
                    .format(mouthFraction, noseTipY, mouthY, chinY))
                if (mouthFraction < 0.25f || mouthFraction > 0.72f) {
                    return ValidationResult("lower_face_occluded", null, null)
                }
            }
        }

        // All checks passed — extract 5-point landmarks and mesh BLOB.
        val fivePt = extractFivePtLandmarks(points)
        val meshBlob = buildMeshBlob(points)
        Log.d(TAG, "face mesh accepted: 5pt extracted, blob=${meshBlob.length} chars")
        return ValidationResult(null, fivePt, meshBlob)
    }

    // ─── Private helpers ──────────────────────────────────────────────────────

    /**
     * Averages MediaPipe FaceMesh contour indices to produce sub-pixel
     * accurate centre points for the 5 ArcFace landmark anchors.
     *
     * All coordinates are in the 256×256 enrollment-crop pixel space.
     */
    private fun extractFivePtLandmarks(
        points: List<com.google.mlkit.vision.facemesh.FaceMeshPoint>
    ): FivePtLandmarks? {
        fun meanPt(indices: IntArray): PointF? {
            var sx = 0f; var sy = 0f; var n = 0
            for (i in indices) {
                if (i >= points.size) continue
                sx += points[i].position.x
                sy += points[i].position.y
                n++
            }
            return if (n > 0) PointF(sx / n, sy / n) else null
        }
        val leftEye   = meanPt(LEFT_EYE_INDICES)  ?: return null
        val rightEye  = meanPt(RIGHT_EYE_INDICES) ?: return null
        if (NOSE_TIP_IDX    >= points.size) return null
        if (LEFT_MOUTH_IDX  >= points.size) return null
        if (RIGHT_MOUTH_IDX >= points.size) return null
        return FivePtLandmarks(
            leftEye   = leftEye,
            rightEye  = rightEye,
            noseTip   = PointF(points[NOSE_TIP_IDX].position.x,    points[NOSE_TIP_IDX].position.y),
            leftMouth = PointF(points[LEFT_MOUTH_IDX].position.x,  points[LEFT_MOUTH_IDX].position.y),
            rightMouth= PointF(points[RIGHT_MOUTH_IDX].position.x, points[RIGHT_MOUTH_IDX].position.y)
        )
    }

    /**
     * Serialises all 468 mesh points as a flat little-endian float32 array
     * [x0, y0, z0, x1, y1, z1, …] and returns it as a base64 string.
     *
     * Size: 468 × 3 × 4 = 5,616 bytes raw → ~7,488 chars base64.
     * Coordinates are in the 256×256 enrollment-crop pixel space.
     */
    private fun buildMeshBlob(
        points: List<com.google.mlkit.vision.facemesh.FaceMeshPoint>
    ): String {
        val n   = points.size          // should be 468
        val buf = ByteBuffer.allocate(n * 3 * 4)
        buf.order(ByteOrder.LITTLE_ENDIAN)
        for (pt in points) {
            buf.putFloat(pt.position.x)
            buf.putFloat(pt.position.y)
            buf.putFloat(pt.position.z)
        }
        return Base64.encodeToString(buf.array(), Base64.NO_WRAP)
    }

    fun close() {
        try { detector.close() } catch (_: Exception) {}
    }
}
