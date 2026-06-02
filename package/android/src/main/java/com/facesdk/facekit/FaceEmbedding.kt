package com.facesdk.facekit

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import kotlin.math.sqrt

class FaceEmbedding(context: Context) {

    companion object {
        private const val MODEL_FILE = "mobilefacenet.tflite"
        const val INPUT_SIZE = 112
        const val EMBEDDING_SIZE = 192
        private const val PIXEL_SIZE = 3
        private const val IMAGE_MEAN = 127.5f
        private const val IMAGE_STD = 128.0f

        fun cosineSimilarity(embedding1: FloatArray, embedding2: FloatArray): Float {
            var dotProduct = 0f
            var norm1 = 0f
            var norm2 = 0f
            for (i in embedding1.indices) {
                dotProduct += embedding1[i] * embedding2[i]
                norm1 += embedding1[i] * embedding1[i]
                norm2 += embedding2[i] * embedding2[i]
            }
            val denominator = sqrt(norm1) * sqrt(norm2)
            return if (denominator > 0f) dotProduct / denominator else 0f
        }

        fun embeddingToBase64(embedding: FloatArray): String {
            val buffer = ByteBuffer.allocate(embedding.size * 4)
            buffer.order(ByteOrder.LITTLE_ENDIAN)
            for (v in embedding) {
                buffer.putFloat(v)
            }
            return Base64.encodeToString(buffer.array(), Base64.NO_WRAP)
        }

        fun base64ToEmbedding(base64Str: String): FloatArray {
            val bytes = Base64.decode(base64Str, Base64.NO_WRAP)
            val buffer = ByteBuffer.wrap(bytes)
            buffer.order(ByteOrder.LITTLE_ENDIAN)
            val embedding = FloatArray(bytes.size / 4)
            for (i in embedding.indices) {
                embedding[i] = buffer.getFloat()
            }
            return embedding
        }
    }

    private val interpreter: Interpreter

    /**
     * Actual batch size and embedding dimension as declared by the loaded model.
     * The bundled MobileFaceNet was exported with batchSize=2; a standard
     * ArcFace batch=1 model is also handled transparently.
     */
    private val modelBatchSize: Int
    private val modelEmbeddingSize: Int

    init {
        val model = loadModelFile(context)
        val options = Interpreter.Options().apply {
            setNumThreads(4)
        }
        interpreter = Interpreter(model, options)

        // Introspect input tensor: expected shape is [batch, H, W, C]
        val inputShape  = interpreter.getInputTensor(0).shape()
        val outputShape = interpreter.getOutputTensor(0).shape()

        // shape can be [batch, embedDim] or just [embedDim] depending on export
        modelBatchSize    = if (inputShape.isNotEmpty()) inputShape[0].coerceAtLeast(1) else 1
        modelEmbeddingSize = when {
            outputShape.size >= 2 -> outputShape[outputShape.size - 1]
            outputShape.isNotEmpty() -> outputShape[0]
            else -> EMBEDDING_SIZE
        }

        android.util.Log.d("FaceEmbedding",
            "Model ready: batchSize=$modelBatchSize embeddingSize=$modelEmbeddingSize" +
            " (static EMBEDDING_SIZE=$EMBEDDING_SIZE)")
    }

    private fun loadModelFile(context: Context): MappedByteBuffer {
        val assetFileDescriptor = context.assets.openFd(MODEL_FILE)
        val inputStream = FileInputStream(assetFileDescriptor.fileDescriptor)
        val fileChannel = inputStream.channel
        val startOffset = assetFileDescriptor.startOffset
        val declaredLength = assetFileDescriptor.declaredLength
        return fileChannel.map(FileChannel.MapMode.READ_ONLY, startOffset, declaredLength)
    }

    fun getEmbedding(alignedFace: Bitmap): FloatArray {
        val scaledBitmap = if (alignedFace.width != INPUT_SIZE || alignedFace.height != INPUT_SIZE) {
            Bitmap.createScaledBitmap(alignedFace, INPUT_SIZE, INPUT_SIZE, true)
        } else {
            alignedFace
        }

        val inputBuffer = bitmapToByteBuffer(scaledBitmap)

        // Allocate output to match actual model output shape
        val outputArray = Array(modelBatchSize) { FloatArray(modelEmbeddingSize) }
        interpreter.run(inputBuffer, outputArray)

        if (scaledBitmap != alignedFace) scaledBitmap.recycle()

        // Return the first batch slot, L2-normalised
        return l2Normalize(outputArray[0])
    }

    fun getEmbeddingAsBase64(alignedFace: Bitmap): String {
        val embedding = getEmbedding(alignedFace)
        return embeddingToBase64(embedding)
    }

    private fun bitmapToByteBuffer(bitmap: Bitmap): ByteBuffer {
        // Allocate for the actual batch size the model declares
        val byteBuffer = ByteBuffer.allocateDirect(4 * modelBatchSize * INPUT_SIZE * INPUT_SIZE * PIXEL_SIZE)
        byteBuffer.order(ByteOrder.nativeOrder())
        val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)
        bitmap.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
        // Fill each batch slot with the same image
        for (batch in 0 until modelBatchSize) {
            for (pixel in pixels) {
                val r = ((pixel shr 16) and 0xFF).toFloat()
                val g = ((pixel shr 8)  and 0xFF).toFloat()
                val b = ( pixel         and 0xFF).toFloat()
                byteBuffer.putFloat((r - IMAGE_MEAN) / IMAGE_STD)
                byteBuffer.putFloat((g - IMAGE_MEAN) / IMAGE_STD)
                byteBuffer.putFloat((b - IMAGE_MEAN) / IMAGE_STD)
            }
        }
        return byteBuffer
    }

    private fun l2Normalize(embedding: FloatArray): FloatArray {
        var sum = 0f
        for (v in embedding) {
            sum += v * v
        }
        val norm = sqrt(sum)
        if (norm > 0f) {
            for (i in embedding.indices) {
                embedding[i] /= norm
            }
        }
        return embedding
    }

    fun close() {
        interpreter.close()
    }
}
