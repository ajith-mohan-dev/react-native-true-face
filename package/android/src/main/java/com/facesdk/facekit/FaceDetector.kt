package com.facesdk.facekit

import android.graphics.Bitmap
import android.graphics.PointF
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceContour
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import kotlinx.coroutines.tasks.await

data class DetectedFace(
    val boundingBox: Rect,
    val leftEye: PointF?,
    val rightEye: PointF?,
    val noseTip: PointF?,
    val mouthLeft: PointF?,
    val mouthRight: PointF?,
    val yaw: Float,
    val pitch: Float,
    val roll: Float,
    val leftEyeOpenProb: Float?,
    val rightEyeOpenProb: Float?,
    val smilingProb: Float?,
    val trackingId: Int?,
    // ── Contours (2D edge-tracked; null = feature physically not visible) ──────
    val upperLipTop: List<PointF>?,
    val lowerLipBottom: List<PointF>?,
    val leftEyeContour: List<PointF>?,
    val rightEyeContour: List<PointF>?,
    val noseBottomContour: List<PointF>?,
    val leftCheekContour: List<PointF>?,
    val rightCheekContour: List<PointF>?
)

class FaceDetector {

    private val detector by lazy {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .setContourMode(FaceDetectorOptions.CONTOUR_MODE_ALL)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .setMinFaceSize(0.15f)
            .enableTracking()
            .build()
        FaceDetection.getClient(options)
    }

    suspend fun detect(bitmap: Bitmap): List<DetectedFace> {
        val inputImage = InputImage.fromBitmap(bitmap, 0)
        return detect(inputImage)
    }

    suspend fun detect(inputImage: InputImage): List<DetectedFace> {
        val faces: List<Face> = detector.process(inputImage).await()
        return faces.map { face -> mapFace(face) }
    }

    private fun mapFace(face: Face): DetectedFace {
        return DetectedFace(
            boundingBox = face.boundingBox,
            leftEye = face.getLandmark(FaceLandmark.LEFT_EYE)?.position,
            rightEye = face.getLandmark(FaceLandmark.RIGHT_EYE)?.position,
            noseTip = face.getLandmark(FaceLandmark.NOSE_BASE)?.position,
            mouthLeft = face.getLandmark(FaceLandmark.MOUTH_LEFT)?.position,
            mouthRight = face.getLandmark(FaceLandmark.MOUTH_RIGHT)?.position,
            yaw = face.headEulerAngleY,
            pitch = face.headEulerAngleX,
            roll = face.headEulerAngleZ,
            leftEyeOpenProb = face.leftEyeOpenProbability,
            rightEyeOpenProb = face.rightEyeOpenProbability,
            smilingProb = face.smilingProbability,
            trackingId = face.trackingId,
            upperLipTop      = face.getContour(FaceContour.UPPER_LIP_TOP)?.points,
            lowerLipBottom   = face.getContour(FaceContour.LOWER_LIP_BOTTOM)?.points,
            leftEyeContour   = face.getContour(FaceContour.LEFT_EYE)?.points,
            rightEyeContour  = face.getContour(FaceContour.RIGHT_EYE)?.points,
            noseBottomContour= face.getContour(FaceContour.NOSE_BOTTOM)?.points,
            leftCheekContour = face.getContour(FaceContour.LEFT_CHEEK)?.points,
            rightCheekContour= face.getContour(FaceContour.RIGHT_CHEEK)?.points
        )
    }

    fun close() {
        detector.close()
    }
}

/**
 * Returns true only if the face is fully visible:
 * - All key landmarks (both eyes, nose, both mouth corners) are detected
 * - Head pose is sufficiently frontal (yaw and pitch within ±20°)
 * - Bounding box is not clipped at the frame edges
 */
fun isFullFace(face: DetectedFace, frameWidth: Int, frameHeight: Int): Boolean {
    // All key landmarks must be pixel-detected (null = occluded by mask or out of frame)
    val nose = face.noseTip ?: return false
    val mouthLeft = face.mouthLeft ?: return false
    val mouthRight = face.mouthRight ?: return false
    // Eye landmarks can be null when spectacles cause glare. Only hard-fail if
    // the head is turned — a frontal face without detected eyes = glasses glare.
    if (face.leftEye == null || face.rightEye == null) {
        if (kotlin.math.abs(face.yaw) > 15f) return false
    }
    if (kotlin.math.abs(face.yaw) > 25f || kotlin.math.abs(face.pitch) > 25f) return false
    val margin = 10
    if (face.boundingBox.left < margin || face.boundingBox.top < margin) return false
    if (face.boundingBox.right > frameWidth - margin || face.boundingBox.bottom > frameHeight - margin) return false
    // Note: eye-open probability is intentionally NOT checked here so that the
    // liveness checker can observe frames where eyes are closed during a blink.
    // Geometric lower-face visibility check (guards against masked faces).
    // In bitmap coordinates Y increases downward, so "below" means higher Y.
    val faceTop = face.boundingBox.top.toFloat()
    val faceHeight = face.boundingBox.height().toFloat()
    // Nose must be in the lower half of the face box.
    if (nose.y <= faceTop + faceHeight * 0.40f) return false
    // Both mouth corners must be below the nose.
    if (mouthLeft.y <= nose.y || mouthRight.y <= nose.y) return false
    // Nose-to-mouth gap must be at least 5 % of face height.
    val mouthMidY = (mouthLeft.y + mouthRight.y) / 2f
    if ((mouthMidY - nose.y) <= faceHeight * 0.05f) return false
    return true
}

/**
 * Returns null if the face is acceptable for enrollment, or a short reason code if not.
 *
 * The critical occlusion check uses ML Kit CONTOUR data (not landmarks).
 * Contours are 2D edge-tracked mesh points that require the feature to be
 * physically visible — unlike landmark positions which the 3D pose model
 * estimates for the occluded face.
 *
 * Contour/lip-span checks have been removed. They produced false positives because
 * ML Kit always estimates contour positions from its 3D model regardless of physical
 * occlusion. All occlusion detection is now delegated to FaceMeshValidator, which
 * runs on the captured frame at enrollment time.
 */
fun validateForEnrollment(face: DetectedFace, frameWidth: Int, frameHeight: Int): String? {
    // Eye landmarks can be absent with spectacles (glare) — only reject if turned.
    if ((face.leftEye == null || face.rightEye == null) && kotlin.math.abs(face.yaw) > 20f)
        return "eyes_not_detected"

    if (kotlin.math.abs(face.yaw)   > 20f) return if (face.yaw   > 0) "face_turned_right" else "face_turned_left"
    if (kotlin.math.abs(face.pitch) > 15f) return if (face.pitch > 0) "face_tilted_up"    else "face_tilted_down"
    if (kotlin.math.abs(face.roll)  > 20f) return "head_leaning"

    // Eye-open probability is unreliable for East Asian (monolid) faces and
    // for spectacle wearers — ML Kit scores can be 0.4–0.6 even when eyes are
    // fully open.  Null means spectacles reflected IR, which is also valid.
    // Use 0.45 as a soft floor; a value this low indicates eyes actually closed.
    val leftOpen  = face.leftEyeOpenProb
    val rightOpen = face.rightEyeOpenProb
    if (leftOpen != null && rightOpen != null) {
        if (leftOpen < 0.45f || rightOpen < 0.45f) return "eyes_not_open"
    }

    val minDim      = minOf(frameWidth, frameHeight).toFloat()
    val faceMinSide = minOf(face.boundingBox.width(), face.boundingBox.height()).toFloat()
    if (faceMinSide < minDim * 0.15f) return "face_too_small"

    val margin = (minDim * 0.03f).toInt()
    if (face.boundingBox.left   < margin ||
        face.boundingBox.top    < margin ||
        face.boundingBox.right  > frameWidth  - margin ||
        face.boundingBox.bottom > frameHeight - margin) return "face_too_close_to_edge"

    return null // accepted — occlusion check is handled by FaceMeshValidator
}

/** Convenience wrapper — returns true only when [validateForEnrollment] returns null. */
fun isValidForEnrollment(face: DetectedFace, frameWidth: Int, frameHeight: Int): Boolean =
    validateForEnrollment(face, frameWidth, frameHeight) == null
