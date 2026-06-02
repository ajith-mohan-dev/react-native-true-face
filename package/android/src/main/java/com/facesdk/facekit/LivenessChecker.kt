package com.facesdk.facekit

data class LivenessResult(
    val isLive: Boolean,
    val score: Float,
    val reason: String
)
