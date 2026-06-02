package com.facesdk.facekit

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.max

class FaceOverlayView(context: Context) : View(context) {

    // Scaled bounding box in view coordinates (null = no face)
    private var faceRect: RectF? = null
    private var isLive: Boolean = false
    private var livenessStatus: String = ""

    // Frame dims from the last detection — used to map bbox → view coords
    private var frameWidth: Int = 0
    private var frameHeight: Int = 0

    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }
    private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6f
        strokeCap = Paint.Cap.ROUND
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        textSize = 38f
    }
    private val labelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    // Pulse animation for the "waiting" state
    private var pulseAlpha = 255
    private val pulseAnimator = ValueAnimator.ofInt(60, 255).apply {
        duration = 800
        repeatCount = ValueAnimator.INFINITE
        repeatMode = ValueAnimator.REVERSE
        interpolator = LinearInterpolator()
        addUpdateListener { a ->
            pulseAlpha = a.animatedValue as Int
            invalidate()
        }
    }

    fun updateFace(
        bboxLeft: Int, bboxTop: Int, bboxRight: Int, bboxBottom: Int,
        framW: Int, framH: Int,
        live: Boolean, status: String
    ) {
        frameWidth = framW
        frameHeight = framH
        isLive = live
        livenessStatus = status

        // Scale bbox from bitmap coords → view coords (FILL_CENTER, same as PreviewView default)
        val scaleX = width.toFloat() / framW
        val scaleY = height.toFloat() / framH
        val scale = max(scaleX, scaleY)
        val dx = (width - framW * scale) / 2f
        val dy = (height - framH * scale) / 2f

        faceRect = RectF(
            bboxLeft * scale + dx,
            bboxTop  * scale + dy,
            bboxRight * scale + dx,
            bboxBottom * scale + dy
        )

        if (!live && !pulseAnimator.isRunning) pulseAnimator.start()
        if (live && pulseAnimator.isRunning) {
            pulseAnimator.cancel()
            pulseAlpha = 255
        }

        invalidate()
    }

    fun clearFace() {
        faceRect = null
        if (pulseAnimator.isRunning) pulseAnimator.cancel()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val rect = faceRect ?: return

        val boxColor = when {
            isLive                               -> Color.argb(pulseAlpha, 0x16, 0xc7, 0x9a) // green
            livenessStatus == "waiting_for_blink" -> Color.argb(pulseAlpha, 0xff, 0xd7, 0x00) // yellow
            livenessStatus == "no_motion_detected"-> Color.argb(pulseAlpha, 0xe9, 0x45, 0x60) // red
            else                                 -> Color.argb(pulseAlpha, 0x64, 0xb5, 0xf6) // blue
        }

        // Faint fill
        canvas.drawRoundRect(rect, 16f, 16f,
            Paint().apply {
                style = Paint.Style.FILL
                color = Color.argb(30, Color.red(boxColor), Color.green(boxColor), Color.blue(boxColor))
            })

        // Dashed bounding box
        boxPaint.color = boxColor
        boxPaint.alpha = pulseAlpha
        canvas.drawRoundRect(rect, 16f, 16f, boxPaint)

        // Corner accents
        val cLen = (rect.width() * 0.2f).coerceAtMost(40f)
        cornerPaint.color = boxColor
        cornerPaint.alpha = 255
        // top-left
        canvas.drawLine(rect.left, rect.top + cLen, rect.left, rect.top, cornerPaint)
        canvas.drawLine(rect.left, rect.top, rect.left + cLen, rect.top, cornerPaint)
        // top-right
        canvas.drawLine(rect.right - cLen, rect.top, rect.right, rect.top, cornerPaint)
        canvas.drawLine(rect.right, rect.top, rect.right, rect.top + cLen, cornerPaint)
        // bottom-left
        canvas.drawLine(rect.left, rect.bottom - cLen, rect.left, rect.bottom, cornerPaint)
        canvas.drawLine(rect.left, rect.bottom, rect.left + cLen, rect.bottom, cornerPaint)
        // bottom-right
        canvas.drawLine(rect.right - cLen, rect.bottom, rect.right, rect.bottom, cornerPaint)
        canvas.drawLine(rect.right, rect.bottom, rect.right, rect.bottom - cLen, cornerPaint)

        // Status label
        val label = when (livenessStatus) {
            "passive_ok", "active_blink_ok" -> "✓ VERIFIED"
            "waiting_for_blink"             -> "Please blink"
            "no_motion_detected"            -> "Not a real face"
            "head_turned_too_far"           -> "Face forward"
            "head_tilted_too_far"           -> "Keep head straight"
            "passive_failed"                -> "Look at camera"
            else                            -> livenessStatus
        }
        val textW = labelPaint.measureText(label)
        val labelX = rect.centerX() - textW / 2f
        val labelY = rect.bottom + 50f
        val pad = 12f
        labelBgPaint.color = Color.argb(180, 0, 0, 0)
        canvas.drawRoundRect(
            labelX - pad, labelY - 38f - pad,
            labelX + textW + pad, labelY + pad,
            8f, 8f, labelBgPaint
        )
        labelPaint.color = boxColor
        canvas.drawText(label, labelX, labelY, labelPaint)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        pulseAnimator.cancel()
    }
}
