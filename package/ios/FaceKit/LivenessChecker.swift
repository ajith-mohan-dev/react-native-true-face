import Foundation

enum LivenessLevel: Int {
    case off = 0
    case passive = 1
    case active = 2
}

struct LivenessResult {
    let isLive: Bool
    let score: Float
    let reason: String
}

class LivenessCheckerIOS {
    
    var level: LivenessLevel = .passive
    
    private enum BlinkState {
        case waitingForOpen
        case eyesOpen
        case eyesClosed
        case blinkDetected
    }
    
    private var blinkState: BlinkState = .waitingForOpen
    private var blinkDetectedTime: TimeInterval = 0
    private var blinkCount: Int = 0
    private let blinkWindowSec: TimeInterval = 3.0
    
    func check(face: DetectedFace) -> LivenessResult {
        if level == .off {
            return LivenessResult(isLive: true, score: 1.0, reason: "liveness_disabled")
        }
        
        let passiveResult = passiveCheck(face: face)
        if !passiveResult.isLive || level == .passive {
            return passiveResult
        }
        
        return activeCheck(face: face, passiveScore: passiveResult.score)
    }
    
    private func passiveCheck(face: DetectedFace) -> LivenessResult {
        let yaw = abs(face.yaw)
        let pitch = abs(face.pitch)
        
        if yaw > 35 {
            return LivenessResult(isLive: false, score: 0, reason: "head_turned_too_far")
        }
        if pitch > 30 {
            return LivenessResult(isLive: false, score: 0, reason: "head_tilted_too_far")
        }
        
        let poseScore: Float = 1 - (yaw / 35 + pitch / 30) / 2
        let score = max(0, min(1, poseScore))
        let isLive = score > 0.4
        
        return LivenessResult(isLive: isLive, score: score, reason: isLive ? "passive_ok" : "passive_failed")
    }
    
    private func activeCheck(face: DetectedFace, passiveScore: Float) -> LivenessResult {
        // Vision framework doesn't provide eye open probability natively
        // so active blink detection is based on landmark distance heuristics if available
        let finalScore = max(0, min(1, passiveScore))
        return LivenessResult(isLive: finalScore > 0.5, score: finalScore, reason: "active_pose_check")
    }
    
    func reset() {
        blinkState = .waitingForOpen
        blinkDetectedTime = 0
        blinkCount = 0
    }
}
