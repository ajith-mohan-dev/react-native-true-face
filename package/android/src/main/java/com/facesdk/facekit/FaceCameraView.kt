package com.facesdk.facekit

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.util.Log
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.ReactContext
import com.facebook.react.bridge.WritableArray
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class FaceCameraView(context: Context) : FrameLayout(context) {

    companion object {
        private const val TAG = "FaceCameraView"
        var activeView: FaceCameraView? = null
        /** Number of consecutive passing frames required before capture is allowed (~0.25 s at 20 fps). */
        const val ENROLLMENT_REQUIRED_FRAMES = 5
        /**
         * Number of sharp, enrollment-valid frames whose embeddings are averaged to
         * produce the biometric identity template (centroid enrollment).
         * More frames → lower intra-class variance → more robust recognition.
         */
        const val ENROLL_EMBEDDING_BUFFER_SIZE = 5
        /**
         * Minimum anti-spoof P(real) score required before a frame is admitted to
         * the enrollment embedding buffer.  Stricter than the live-streaming gate
         * ([FaceAntiSpoof.DEFAULT_THRESHOLD] = 0.50) to prevent borderline spoof
         * frames from polluting the stored biometric template.
         */
        const val ENROLL_LIVENESS_THRESHOLD = 0.80f
    }

    private val previewView: PreviewView
    private val overlayView: FaceOverlayView
    private var cameraProvider: ProcessCameraProvider? = null
    private val cameraExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val processingScope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    private val isProcessing = AtomicBoolean(false)
    private var isCameraRunning = false

    /**
     * Counts consecutive frames where the face passes [validateForEnrollment].
     * Reset to 0 as soon as any frame fails or no face is seen.
     * [captureEnrollmentFrame] requires this to reach [ENROLLMENT_REQUIRED_FRAMES].
     */
    @Volatile private var consecutiveEnrollmentPasses: Int = 0

    /** Lightweight snapshot of the latest successfully processed face (no bitmap — data already computed). */
    data class FrameSnapshot(
        val face: DetectedFace,
        val embeddingB64: String,
        val faceJpgB64: String,
        /** 256×256 JPEG of the padded face bbox crop — fed to Mediapipe FaceMeshValidator. */
        val enrollBitmapJpgB64: String,
        val frameWidth: Int,
        val frameHeight: Int,
        val isLive: Boolean,
        val livenessScore: Float
    )

    private val snapshotLock = Any()
    private var latestSnapshot: FrameSnapshot? = null

    /**
     * Rolling buffer of (qualityScore, L2-normalised embedding) pairs from the
     * most recent [ENROLL_EMBEDDING_BUFFER_SIZE] high-quality, liveness-passing
     * enrollment frames.  Quality is used as a per-frame weight in the centroid
     * so sharper / more frontal frames contribute proportionally more to the
     * final biometric identity template.
     */
    private val enrollEmbeddings = ArrayDeque<Pair<Float, FloatArray>>(ENROLL_EMBEDDING_BUFFER_SIZE)

    /** Returns the most recent snapshot without consuming it. Returns null if no face seen yet. */
    fun peekEnrollmentSnapshot(): FrameSnapshot? = synchronized(snapshotLock) { latestSnapshot }

    /** How many consecutive frames have passed the strict enrollment check. Used by captureEnrollmentFrame. */
    fun enrollmentPassCount(): Int = consecutiveEnrollmentPasses

    /**
     * Returns the quality-weighted, L2-normalised centroid of all embeddings in
     * [enrollEmbeddings], or null if the buffer is empty.
     *
     * Each embedding is scaled by its quality score before summing so that
     * sharper, more frontal frames contribute proportionally more to the final
     * biometric identity template.  The result is L2-normalised so cosine
     * similarity stays in [−1, 1].
     */
    fun getEnrollmentCentroid(): FloatArray? = synchronized(snapshotLock) {
        if (enrollEmbeddings.isEmpty()) return@synchronized null
        val size  = enrollEmbeddings.first().second.size
        val centroid = FloatArray(size)
        var totalWeight = 0f
        for ((quality, emb) in enrollEmbeddings) {
            totalWeight += quality
            for (i in emb.indices) centroid[i] += quality * emb[i]
        }
        if (totalWeight > 1e-6f) for (i in centroid.indices) centroid[i] /= totalWeight
        var norm = 0f
        for (v in centroid) norm += v * v
        norm = kotlin.math.sqrt(norm)
        if (norm > 1e-6f) for (i in centroid.indices) centroid[i] /= norm
        centroid
    }

    var cameraLens: Int = 0
    var livenessLevel: Int = 1

    init {
        previewView = PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        overlayView = FaceOverlayView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        addView(previewView)
        addView(overlayView)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        activeView = this
        Log.d(TAG, "onAttachedToWindow — starting camera")
        post { startCamera() }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        stopCamera()
        if (activeView == this) activeView = null
        Log.d(TAG, "onDetachedFromWindow — camera stopped")
    }

    override fun requestLayout() {
        super.requestLayout()
        post(measureAndLayout)
    }

    private val measureAndLayout = Runnable {
        measure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY)
        )
        layout(left, top, right, bottom)
    }

    fun startCamera() {
        if (isCameraRunning) return
        val activity = getActivity() ?: run {
            Log.e(TAG, "startCamera: no activity found")
            return
        }
        Log.d(TAG, "startCamera: getting CameraProvider...")
        val future = ProcessCameraProvider.getInstance(activity)
        future.addListener({
            try {
                cameraProvider = future.get()
                bindCamera(activity)
            } catch (e: Exception) {
                Log.e(TAG, "CameraProvider failed", e)
            }
        }, ContextCompat.getMainExecutor(activity))
    }

    fun stopCamera() {
        isCameraRunning = false
        cameraProvider?.unbindAll()
        synchronized(snapshotLock) {
            enrollEmbeddings.clear()
            latestSnapshot = null
        }
        consecutiveEnrollmentPasses = 0
    }

    private fun bindCamera(activity: Activity) {
        val provider = cameraProvider ?: return
        val lifecycleOwner = activity as? LifecycleOwner ?: run {
            Log.e(TAG, "Activity is not a LifecycleOwner")
            return
        }

        provider.unbindAll()

        val lensFacing = if (cameraLens == 0)
            CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK

        val selector = CameraSelector.Builder()
            .requireLensFacing(lensFacing)
            .build()

        val preview = Preview.Builder().build().also {
            it.surfaceProvider = previewView.surfaceProvider
        }

        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()

        analysis.setAnalyzer(cameraExecutor) { proxy -> processFrame(proxy) }

        try {
            provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
            isCameraRunning = true
            Log.d(TAG, "Camera bound successfully, preview=${previewView.width}x${previewView.height}")
        } catch (e: Exception) {
            Log.e(TAG, "bindToLifecycle failed", e)
        }
    }

    private fun processFrame(imageProxy: ImageProxy) {
        if (!isProcessing.compareAndSet(false, true)) {
            imageProxy.close()
            return
        }

        val detector = FaceSDKModule.faceDetector
        val embeddingModel = FaceSDKModule.faceEmbedding

        if (detector == null || embeddingModel == null) {
            imageProxy.close()
            isProcessing.set(false)
            return
        }

        val bitmap = imageProxyToBitmap(imageProxy)
        val rotation = imageProxy.imageInfo.rotationDegrees
        imageProxy.close()

        if (bitmap == null) {
            isProcessing.set(false)
            return
        }

        val rotated = rotateBitmap(bitmap, rotation)
        val finalBmp = if (cameraLens == 0) mirrorBitmap(rotated) else rotated

        processingScope.launch {
            try {
                val faces = detector.detect(finalBmp)
                val arr = Arguments.createArray()
                var firstFullFace: DetectedFace? = null
                var firstLiveness: LivenessResult? = null

                val antiSpoof = FaceSDKModule.faceAntiSpoof

                for (face in faces) {
                    if (!isFullFace(face, finalBmp.width, finalBmp.height)) continue
                    if (firstFullFace == null) firstFullFace = face

                    val aligned = FaceAligner.alignAndCrop(finalBmp, face)

                    // MiniFASNet is the sole liveness authority.
                    // Pass full frame + bbox (not the aligned crop) so MiniFASNet
                    // can apply its 2.7× / 4.0× expansion internally.
                    val liveness: LivenessResult = when {
                        livenessLevel == 0 ->
                            LivenessResult(true, 1.0f, "liveness_disabled")
                        antiSpoof == null || !antiSpoof.isAvailable ->
                            LivenessResult(false, 0f, "antispoof_model_unavailable")
                        else -> {
                            val pReal = try {
                                antiSpoof.realProbability(finalBmp, face.boundingBox)
                            } catch (e: Exception) {
                                Log.e(TAG, "Anti-spoof inference error: ${e.message}")
                                -1f
                            }
                            if (pReal < 0f) {
                                LivenessResult(false, 0f, "antispoof_inference_error")
                            } else {
                                val isLive = pReal >= FaceAntiSpoof.DEFAULT_THRESHOLD
                                val pct = (pReal * 100).toInt()
                                LivenessResult(isLive, pReal, if (isLive) "live($pct%)" else "spoof_detected($pct%)")
                            }
                        }
                    }

                    if (firstLiveness == null) firstLiveness = liveness

                    val emb = embeddingModel.getEmbedding(aligned)
                    val embB64 = FaceEmbedding.embeddingToBase64(emb)
                    val jpgB64 = bitmapToBase64Jpeg(aligned)

                    // Snapshot block — generate enrollment bitmap BEFORE aligned.recycle()
                    if (face === firstFullFace) {
                        val enrollReason = validateForEnrollment(face, finalBmp.width, finalBmp.height)
                        if (enrollReason == null) {
                            consecutiveEnrollmentPasses++
                            // Crop a padded 256×256 region from the full frame for Mediapipe
                            val enrollBmp = cropEnrollmentRegion(finalBmp, face.boundingBox)
                            val enrollJpgB64 = bitmapToBase64Jpeg(enrollBmp)
                            enrollBmp.recycle()
                            // Three-gate enrollment buffer admission:
                            //   1. Passive liveness (anti-spoof) — spoof detection clears
                            //      the entire buffer so an attacker cannot intersperse real
                            //      frames to build a mixed template.
                            //   2. Combined face quality (ISO 29794-5) — rejects blurry or
                            //      off-angle frames; the quality score also weights the frame
                            //      in the centroid computation.
                            //   3. Buffer management — eject the lowest-quality frame when
                            //      the buffer is full so the template always reflects the
                            //      best N observed frames, not just the most recent N.
                            val enrollLivenessOk = when {
                                livenessLevel == 0 -> true
                                antiSpoof == null || !antiSpoof.isAvailable -> true
                                else -> liveness.score >= ENROLL_LIVENESS_THRESHOLD
                            }
                            val quality = FaceQualityScorer.score(face, aligned, finalBmp.width)
                            synchronized(snapshotLock) {
                                latestSnapshot = FrameSnapshot(
                                    face, embB64, jpgB64, enrollJpgB64,
                                    finalBmp.width, finalBmp.height,
                                    liveness.isLive, liveness.score
                                )
                                when {
                                    !enrollLivenessOk -> {
                                        enrollEmbeddings.clear()
                                        Log.w(TAG, "Enrollment buffer cleared — liveness failed (score=${liveness.score})")
                                    }
                                    quality < FaceQualityScorer.MIN_QUALITY -> {
                                        Log.d(TAG, "Enrollment frame rejected by quality scorer (q=${"%.2f".format(quality)}, min=${FaceQualityScorer.MIN_QUALITY})")
                                    }
                                    else -> {
                                        if (enrollEmbeddings.size >= ENROLL_EMBEDDING_BUFFER_SIZE) {
                                            // Eject lowest-quality frame so the buffer always
                                            // holds the best observed frames, not the most recent.
                                            val worstIdx = enrollEmbeddings.indices
                                                .minByOrNull { enrollEmbeddings[it].first } ?: 0
                                            if (enrollEmbeddings[worstIdx].first < quality) {
                                                enrollEmbeddings.removeAt(worstIdx)
                                            } else {
                                                // New frame is worse than everything already stored
                                                Log.d(TAG, "Enrollment frame quality (${"%.2f".format(quality)}) below all buffered frames — skipped")
                                                return@synchronized
                                            }
                                        }
                                        enrollEmbeddings.addLast(Pair(quality, emb.copyOf()))
                                        Log.d(TAG, "Enrollment buffer: ${enrollEmbeddings.size}/$ENROLL_EMBEDDING_BUFFER_SIZE q=${"%.2f".format(quality)} liveness=${"%.2f".format(liveness.score)}")
                                    }
                                }
                            }
                        } else {
                            consecutiveEnrollmentPasses = 0
                            synchronized(snapshotLock) { enrollEmbeddings.clear() }
                            Log.d(TAG, "Enrollment frame rejected: $enrollReason")
                        }
                    }

                    aligned.recycle()

                    arr.pushMap(Arguments.createMap().apply {
                        putInt("x1", face.boundingBox.left)
                        putInt("y1", face.boundingBox.top)
                        putInt("x2", face.boundingBox.right)
                        putInt("y2", face.boundingBox.bottom)
                        putDouble("liveness", liveness.score.toDouble())
                        putBoolean("isLive", liveness.isLive)
                        putString("livenessStatus", liveness.reason)
                        putDouble("antiSpoofScore", liveness.score.toDouble())
                        putDouble("yaw", face.yaw.toDouble())
                        putDouble("pitch", face.pitch.toDouble())
                        putDouble("roll", face.roll.toDouble())
                        putString("embedding", embB64)
                        putString("faceJpg", jpgB64)
                        putInt("frameWidth", finalBmp.width)
                        putInt("frameHeight", finalBmp.height)
                    })
                }

                // Update overlay on main thread
                val detectedFace = firstFullFace
                val overlayLiveness = firstLiveness
                val bmpW = finalBmp.width
                val bmpH = finalBmp.height
                if (detectedFace != null && overlayLiveness != null) {
                    post {
                        overlayView.updateFace(
                            detectedFace.boundingBox.left,
                            detectedFace.boundingBox.top,
                            detectedFace.boundingBox.right,
                            detectedFace.boundingBox.bottom,
                            bmpW, bmpH,
                            overlayLiveness.isLive, overlayLiveness.reason
                        )
                    }
                } else {
                    post { overlayView.clearFace() }
                }

                if (arr.size() > 0) emitEvent(arr)
                // Reset counter when no full face was seen this frame
                if (firstFullFace == null) {
                    consecutiveEnrollmentPasses = 0
                    synchronized(snapshotLock) { enrollEmbeddings.clear() }
                }
            } catch (e: Exception) {
                Log.e(TAG, "processFrame error", e)
            } finally {
                if (finalBmp != bitmap) finalBmp.recycle()
                if (rotated != bitmap && rotated != finalBmp) rotated.recycle()
                bitmap.recycle()
                isProcessing.set(false)
            }
        }
    }

    private fun emitEvent(faces: WritableArray) {
        val ctx = FaceSDKModule.reactCtx ?: run {
            Log.e(TAG, "emitEvent: reactCtx is null!")
            return
        }
        try {
            Log.d(TAG, "emitEvent: Emitting ${faces.size()} faces")
            val params = Arguments.createMap()
            params.putArray("faces", faces)
            ctx.emitDeviceEvent("onFaceDetected", params)
            Log.d(TAG, "emitEvent: Event emitted successfully")
        } catch (e: Exception) {
            Log.e(TAG, "emitEvent failed", e)
        }
    }

    /**
     * Crops the face bounding box from [src] with 30 % padding on each side,
     * then scales to 256×256 for input to [FaceMeshValidator].
     */
    private fun cropEnrollmentRegion(src: Bitmap, box: android.graphics.Rect): Bitmap {
        val pad    = (maxOf(box.width(), box.height()) * 0.30f).toInt()
        val left   = maxOf(0, box.left   - pad)
        val top    = maxOf(0, box.top    - pad)
        val right  = minOf(src.width,  box.right  + pad)
        val bottom = minOf(src.height, box.bottom + pad)
        val cropped = Bitmap.createBitmap(src, left, top, right - left, bottom - top)
        val scaled  = Bitmap.createScaledBitmap(cropped, 256, 256, true)
        if (scaled !== cropped) cropped.recycle()
        return scaled
    }

    private fun getActivity(): Activity? {
        val ctx = context
        if (ctx is ReactContext) return ctx.currentActivity
        if (ctx is Activity) return ctx
        var wrapped = ctx
        while (wrapped is android.content.ContextWrapper) {
            if (wrapped is Activity) return wrapped
            wrapped = wrapped.baseContext
        }
        return null
    }

    private fun imageProxyToBitmap(proxy: ImageProxy): Bitmap? {
        return try {
            val y = proxy.planes[0].buffer
            val u = proxy.planes[1].buffer
            val v = proxy.planes[2].buffer
            val nv21 = ByteArray(y.remaining() + u.remaining() + v.remaining())
            y.get(nv21, 0, y.remaining())
            v.get(nv21, y.capacity(), v.remaining())
            u.get(nv21, y.capacity() + v.capacity(), u.remaining())
            val yuv = YuvImage(nv21, ImageFormat.NV21, proxy.width, proxy.height, null)
            val out = ByteArrayOutputStream()
            yuv.compressToJpeg(Rect(0, 0, proxy.width, proxy.height), 90, out)
            BitmapFactory.decodeByteArray(out.toByteArray(), 0, out.size())
        } catch (e: Exception) {
            Log.e(TAG, "imageProxyToBitmap failed", e)
            null
        }
    }

    private fun rotateBitmap(bmp: Bitmap, deg: Int): Bitmap {
        if (deg == 0) return bmp
        val m = Matrix().apply { postRotate(deg.toFloat()) }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    }

    private fun mirrorBitmap(bmp: Bitmap): Bitmap {
        val m = Matrix().apply { preScale(-1f, 1f) }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    }

    private fun bitmapToBase64Jpeg(bmp: Bitmap): String {
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
        return android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
    }

    fun cleanup() {
        stopCamera()
        processingScope.cancel()
        cameraExecutor.shutdown()
    }
}
