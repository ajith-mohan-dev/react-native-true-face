package com.facesdk.facekit

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Biometric face quality scorer based on a simplified ISO/IEC 29794-5 profile.
 *
 * Produces a single quality value in [0, 1] from three orthogonal components:
 *
 *   Component      Weight  What it measures
 *   ─────────────  ──────  ──────────────────────────────────────────────────
 *   Pose           40 %    Frontalness: penalises yaw, pitch, roll deviation.
 *   Sharpness      40 %    Laplacian variance of the 112×112 aligned crop.
 *   Face size      20 %    Inter-ocular distance (IOD) relative to frame width.
 *                          Larger face → less compression artefact → better.
 *
 * Frames whose combined score is below [MIN_QUALITY] are rejected from the
 * enrollment centroid buffer — they would only add noise to the template.
 *
 * The quality value is also used as the per-frame *weight* in the quality-
 * weighted centroid computation, so sharper, more frontal frames contribute
 * proportionally more to the final biometric identity template.
 */
object FaceQualityScorer {

    /**
     * Minimum combined quality score for a frame to be accepted into the
     * enrollment embedding buffer.  Frames below this threshold are skipped
     * without clearing the buffer (unlike a liveness failure which clears it).
     */
    const val MIN_QUALITY = 0.45f

    // ── Pose component ─────────────────────────────────────────────────────────
    // Must be at least as permissive as validateForEnrollment's limits.
    private const val MAX_YAW   = 20f   // ° to score 0.0  (validated max is 20°)
    private const val MAX_PITCH = 15f   // °
    private const val MAX_ROLL  = 20f   // °

    // ── Sharpness component ────────────────────────────────────────────────────
    // FaceAligner.computeSharpness() returns Laplacian variance on a 64×64 grey
    // downsample.  Empirical range on typical phone cameras:
    //   < 80    → clearly blurred / in motion  (FaceAligner.MIN_SHARPNESS)
    //   80–600  → acceptable to good
    //   > 600   → full weight (sharp, static face, studio-grade lighting)
    private const val SHARP_LOW  = FaceAligner.MIN_SHARPNESS   // 0 % weight
    private const val SHARP_HIGH = 600f                         // 100 % weight

    // ── Face-size component ────────────────────────────────────────────────────
    // IOD measured as fraction of frame width.
    //   < 0.10  → face too small, embedding quality degrades
    //   ≥ 0.25  → full weight
    private const val IOD_MIN  = 0.10f
    private const val IOD_FULL = 0.25f

    // ── Component weights (must sum to 1.0) ────────────────────────────────────
    private const val W_POSE  = 0.40f
    private const val W_SHARP = 0.40f
    private const val W_SIZE  = 0.20f

    // ─── Public API ─────────────────────────────────────────────────────────────

    /**
     * Returns a quality score in [0, 1] for the given face.
     *
     * @param face        Detected face with pose and landmark data.
     * @param alignedCrop 112×112 aligned face bitmap (used for sharpness).
     * @param frameWidth  Width of the source camera frame (used for IOD ratio).
     */
    fun score(face: DetectedFace, alignedCrop: Bitmap, frameWidth: Int): Float {
        val pose  = poseComponent(face)
        val sharp = sharpnessComponent(alignedCrop)
        val size  = sizeComponent(face, frameWidth)
        return W_POSE * pose + W_SHARP * sharp + W_SIZE * size
    }

    // ─── Private components ──────────────────────────────────────────────────────

    /**
     * Pose frontalness in [0, 1].
     * Uses the *maximum* single-axis deviation rather than a sum so a face
     * strongly turned on one axis still scores near zero even when the other
     * axes are perfect.
     */
    private fun poseComponent(face: DetectedFace): Float {
        val yawFrac   = (abs(face.yaw)   / MAX_YAW).coerceIn(0f, 1f)
        val pitchFrac = (abs(face.pitch) / MAX_PITCH).coerceIn(0f, 1f)
        val rollFrac  = (abs(face.roll)  / MAX_ROLL).coerceIn(0f, 1f)
        return 1f - max(yawFrac, max(pitchFrac, rollFrac))
    }

    /**
     * Sharpness score in [0, 1] derived from the Laplacian variance of the
     * aligned crop (computed by [FaceAligner.computeSharpness]).
     */
    private fun sharpnessComponent(aligned: Bitmap): Float {
        val lap = FaceAligner.computeSharpness(aligned)
        return ((lap - SHARP_LOW) / (SHARP_HIGH - SHARP_LOW)).coerceIn(0f, 1f)
    }

    /**
     * Face-size score in [0, 1] based on inter-ocular distance (IOD).
     * Returns a neutral 0.5 when eye landmarks are unavailable (spectacles).
     */
    private fun sizeComponent(face: DetectedFace, frameWidth: Int): Float {
        val leftEye  = face.leftEye  ?: return 0.5f
        val rightEye = face.rightEye ?: return 0.5f
        val dx  = rightEye.x - leftEye.x
        val dy  = rightEye.y - leftEye.y
        val iod = sqrt(dx * dx + dy * dy) / frameWidth.toFloat()
        return ((iod - IOD_MIN) / (IOD_FULL - IOD_MIN)).coerceIn(0f, 1f)
    }
}
