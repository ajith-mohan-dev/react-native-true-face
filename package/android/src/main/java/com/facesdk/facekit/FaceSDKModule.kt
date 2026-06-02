package com.facesdk.facekit

import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import com.facebook.react.bridge.*
import kotlinx.coroutines.*
import java.io.InputStream

class FaceSDKModule(private val reactContext: ReactApplicationContext) :
    ReactContextBaseJavaModule(reactContext) {

    companion object {
        const val NAME = "FaceSDKModule"
        private const val TAG = "FaceSDKModule"

        var faceDetector: FaceDetector? = null
            private set
        var faceEmbedding: FaceEmbedding? = null
            private set
        var faceAntiSpoof: FaceAntiSpoof? = null
            private set
        var faceMeshValidator: FaceMeshValidator? = null
            private set
        var reactCtx: ReactApplicationContext? = null
            private set
    }

    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    override fun getName(): String = NAME

    @ReactMethod
    fun initSDK(promise: Promise) {
        try {
            faceDetector = FaceDetector()
            faceEmbedding = FaceEmbedding(reactContext)
            faceAntiSpoof = FaceAntiSpoof(reactContext)
            faceMeshValidator = FaceMeshValidator(reactContext)
            reactCtx = reactContext
            promise.resolve(0)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize SDK", e)
            promise.reject("INIT_ERROR", "Failed to initialize Face SDK: ${e.message}", e)
        }
    }

    @ReactMethod
    fun extractFaces(imageUri: String, promise: Promise) {
        val detector = faceDetector
        val embedding = faceEmbedding

        if (detector == null || embedding == null) {
            promise.reject("NOT_INITIALIZED", "SDK not initialized. Call initSDK first.")
            return
        }

        scope.launch {
            try {
                val inputStream: InputStream? = if (imageUri.startsWith("content://") || imageUri.startsWith("file://")) {
                    reactContext.contentResolver.openInputStream(Uri.parse(imageUri))
                } else {
                    reactContext.contentResolver.openInputStream(Uri.parse("file://$imageUri"))
                }

                if (inputStream == null) {
                    withContext(Dispatchers.Main) {
                        promise.reject("FILE_ERROR", "Cannot open image: $imageUri")
                    }
                    return@launch
                }

                val bitmap = BitmapFactory.decodeStream(inputStream)
                inputStream.close()

                if (bitmap == null) {
                    withContext(Dispatchers.Main) {
                        promise.reject("DECODE_ERROR", "Cannot decode image: $imageUri")
                    }
                    return@launch
                }

                val faces = detector.detect(bitmap)
                val resultArray = Arguments.createArray()

                for (face in faces) {
                    if (!isValidForEnrollment(face, bitmap.width, bitmap.height)) continue
                    val alignedFace = FaceAligner.alignAndCrop(bitmap, face)
                    val embeddingVector = embedding.getEmbedding(alignedFace)
                    val embeddingBase64 = FaceEmbedding.embeddingToBase64(embeddingVector)

                    val faceJpgBase64 = bitmapToBase64Jpeg(alignedFace)
                    alignedFace.recycle()

                    val faceMap = Arguments.createMap().apply {
                        putInt("x1", face.boundingBox.left)
                        putInt("y1", face.boundingBox.top)
                        putInt("x2", face.boundingBox.right)
                        putInt("y2", face.boundingBox.bottom)
                        putDouble("yaw", face.yaw.toDouble())
                        putDouble("pitch", face.pitch.toDouble())
                        putDouble("roll", face.roll.toDouble())
                        putString("embedding", embeddingBase64)
                        putString("faceJpg", faceJpgBase64)
                        putInt("frameWidth", bitmap.width)
                        putInt("frameHeight", bitmap.height)
                        putDouble("leftEyeOpenProb", (face.leftEyeOpenProb ?: -1f).toDouble())
                        putDouble("rightEyeOpenProb", (face.rightEyeOpenProb ?: -1f).toDouble())
                    }
                    resultArray.pushMap(faceMap)
                }

                bitmap.recycle()

                withContext(Dispatchers.Main) {
                    promise.resolve(resultArray)
                }
            } catch (e: Exception) {
                Log.e(TAG, "extractFaces failed", e)
                withContext(Dispatchers.Main) {
                    promise.reject("EXTRACT_ERROR", "Failed to extract faces: ${e.message}", e)
                }
            }
        }
    }

    @ReactMethod
    fun similarityCalculation(template1: String, template2: String, promise: Promise) {
        try {
            val embedding1 = FaceEmbedding.base64ToEmbedding(template1)
            val embedding2 = FaceEmbedding.base64ToEmbedding(template2)
            val similarity = FaceEmbedding.cosineSimilarity(embedding1, embedding2)
            promise.resolve(similarity.toDouble())
        } catch (e: Exception) {
            Log.e(TAG, "similarityCalculation failed", e)
            promise.reject("SIMILARITY_ERROR", "Failed to calculate similarity: ${e.message}", e)
        }
    }

    @ReactMethod
    fun startCamera(promise: Promise) {
        promise.resolve(0)
    }

    @ReactMethod
    fun stopCamera(promise: Promise) {
        FaceCameraView.activeView?.stopCamera()
        promise.resolve(0)
    }

    @ReactMethod
    fun setLivenessLevel(level: Int, promise: Promise) {
        FaceCameraView.activeView?.livenessLevel = level
        promise.resolve(0)
    }

    /**
     * Validates and captures the face currently visible in the camera.
     * Runs strict enrollment checks (pose, eye-open, face size, occlusion geometry)
     * at the moment the user taps the register/capture button.
     *
     * Resolves with the face map (same shape as onFaceDetected events) on success.
     * Rejects with code "ENROLLMENT_REJECTED" and one of these reason strings:
     *   lower_face_occluded, eyes_not_detected, face_turned_left/right,
     *   face_tilted_up/down, head_leaning, eyes_not_open, eye_state_unknown,
     *   face_too_small, face_too_close_to_edge
     */
    @ReactMethod
    fun captureEnrollmentFrame(promise: Promise) {
        val view = FaceCameraView.activeView
        if (view == null) {
            promise.reject("NO_CAMERA", "Camera is not active")
            return
        }
        val snap = view.peekEnrollmentSnapshot()
        if (snap == null) {
            promise.reject("NO_FACE", "No face detected yet. Point the camera at your face.")
            return
        }
        // Re-validate against the most recent face data
        val reason = validateForEnrollment(snap.face, snap.frameWidth, snap.frameHeight)
        if (reason != null) {
            promise.reject("ENROLLMENT_REJECTED", reason)
            return
        }
        // Require liveness (anti-spoof) pass unless liveness is explicitly disabled.
        // Use a higher threshold (0.80) for enrollment than live streaming (0.50)
        // so a hand/partial face covering that scores borderline is rejected.
        val livenessRequired = FaceCameraView.activeView?.livenessLevel != 0
        if (livenessRequired && (!snap.isLive || snap.livenessScore < 0.80f)) {
            promise.reject("ENROLLMENT_REJECTED", "liveness_check_failed")
            return
        }
        // Snapshot passes NOW (on the main thread). If we read it after the async face mesh
        // completes (~200ms), the frame loop may have already reset the counter → spurious "hold_still".
        val passes = view.enrollmentPassCount()
        // Run face mesh off the main thread so occlusion errors take priority over "hold_still".
        scope.launch {
            val meshResult: FaceMeshValidator.ValidationResult? = faceMeshValidator?.let { validator ->
                val bytes = android.util.Base64.decode(
                    snap.enrollBitmapJpgB64, android.util.Base64.DEFAULT
                )
                val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                val result = if (bmp != null) validator.validate(bmp) else null
                bmp?.recycle()
                result
            }
            val meshRejection = meshResult?.rejectionReason
            if (meshRejection != null) {
                withContext(Dispatchers.Main) {
                    promise.reject("ENROLLMENT_REJECTED", meshRejection)
                }
                return@launch
            }
            // Face mesh passed — enforce consecutive-frames gate using pre-captured count
            if (passes < FaceCameraView.ENROLLMENT_REQUIRED_FRAMES) {
                withContext(Dispatchers.Main) {
                    promise.reject("ENROLLMENT_REJECTED", "hold_still")
                }
                return@launch
            }
            // Use the L2-normalised centroid of the enrollment embedding buffer as the
            // identity template.  Averaging multiple frames from different poses within
            // the allowed range dramatically reduces intra-person variance.
            val centroid = view.getEnrollmentCentroid()
            if (centroid == null) {
                withContext(Dispatchers.Main) {
                    promise.reject("ENROLLMENT_REJECTED", "hold_still")
                }
                return@launch
            }

            // High-quality FaceMesh-based alignment pass.
            // The FaceMesh 5-point landmarks in the 256×256 enrollment crop are
            // sub-pixel accurate 3D-aware positions (contour-averaged) vs. ML Kit's
            // single-pass 2D estimates from the live frame.  Run the similarity
            // transform again on the higher-resolution crop to get a premium embedding.
            val highQualityEmb: FloatArray? = meshResult?.fivePtLandmarks?.let { pts ->
                val embeddingModel = faceEmbedding ?: return@let null
                val bytes = android.util.Base64.decode(
                    snap.enrollBitmapJpgB64, android.util.Base64.DEFAULT
                )
                val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (bmp == null) return@let null
                // Build a synthetic DetectedFace using FaceMesh landmark positions.
                // boundingBox / pose / probabilities are kept from the live snap; only
                // the five alignment anchors are replaced with FaceMesh values.
                val syntheticFace = snap.face.copy(
                    leftEye    = pts.leftEye,
                    rightEye   = pts.rightEye,
                    noseTip    = pts.noseTip,
                    mouthLeft  = pts.leftMouth,
                    mouthRight = pts.rightMouth
                )
                val aligned = FaceAligner.alignAndCrop(bmp, syntheticFace)
                val emb = embeddingModel.getEmbedding(aligned)
                aligned.recycle(); bmp.recycle()
                Log.d(NAME, "High-quality FaceMesh embedding computed from 256×256 crop")
                emb
            }

            // Final template: L2-normalised blend of centroid (pose robustness) and
            // FaceMesh-aligned embedding (landmark precision).  When only one is
            // available, it is used alone.
            val finalEmbedding: FloatArray = when {
                highQualityEmb != null -> {
                    // Equal-weight blend: sum then L2-normalise.
                    val blended = FloatArray(centroid.size) { i -> centroid[i] + highQualityEmb[i] }
                    var norm = 0f
                    for (v in blended) norm += v * v
                    norm = kotlin.math.sqrt(norm)
                    if (norm > 1e-6f) for (i in blended.indices) blended[i] /= norm
                    blended
                }
                else -> centroid
            }
            val finalEmbB64 = FaceEmbedding.embeddingToBase64(finalEmbedding)
            val faceMap = Arguments.createMap().apply {
                putInt("x1", snap.face.boundingBox.left)
                putInt("y1", snap.face.boundingBox.top)
                putInt("x2", snap.face.boundingBox.right)
                putInt("y2", snap.face.boundingBox.bottom)
                putDouble("yaw",   snap.face.yaw.toDouble())
                putDouble("pitch", snap.face.pitch.toDouble())
                putDouble("roll",  snap.face.roll.toDouble())
                putString("embedding", finalEmbB64)   // blend of centroid + FaceMesh-aligned
                putString("faceJpg",   snap.faceJpgB64)
                putInt("frameWidth",  snap.frameWidth)
                putInt("frameHeight", snap.frameHeight)
                putDouble("leftEyeOpenProb",  (snap.face.leftEyeOpenProb  ?: -1f).toDouble())
                putDouble("rightEyeOpenProb", (snap.face.rightEyeOpenProb ?: -1f).toDouble())
                // 468×3 float32 LE array of FaceMesh 3D points in 256×256 crop space.
                // Null when FaceMesh was unavailable (fail-open path).
                meshResult?.meshBlobB64?.let { putString("meshData", it) }
            }
            withContext(Dispatchers.Main) {
                promise.resolve(faceMap)
            }
        }
    }

    @ReactMethod
    fun addListener(eventName: String) {}

    @ReactMethod
    fun removeListeners(count: Int) {}

    private fun bitmapToBase64Jpeg(bitmap: android.graphics.Bitmap): String {
        val outputStream = java.io.ByteArrayOutputStream()
        bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, outputStream)
        val bytes = outputStream.toByteArray()
        return android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
    }

    override fun onCatalystInstanceDestroy() {
        scope.cancel()
        faceDetector?.close()
        faceEmbedding?.close()
        faceMeshValidator?.close()
        faceDetector = null
        faceEmbedding = null
        faceMeshValidator = null
        reactCtx = null
    }
}
