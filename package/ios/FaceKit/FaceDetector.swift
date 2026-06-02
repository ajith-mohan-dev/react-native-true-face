import UIKit
import MLKitFaceDetection
import MLKitVision

struct DetectedFace {
    let boundingBox: CGRect
    let leftEye: CGPoint?
    let rightEye: CGPoint?
    let noseTip: CGPoint?
    let mouthLeft: CGPoint?
    let mouthRight: CGPoint?
    let yaw: Float
    let pitch: Float
    let roll: Float
    let leftEyeOpenProb: Float?
    let rightEyeOpenProb: Float?
}

class FaceDetectorIOS {

    private let detector: FaceDetector

    init() {
        let options = FaceDetectorOptions()
        options.performanceMode = .fast
        options.landmarkMode = .all
        options.classificationMode = .all
        options.minFaceSize = 0.15
        self.detector = FaceDetector.faceDetector(options: options)
    }

    // MARK: - Public detection methods

    func detect(in image: UIImage, completion: @escaping ([DetectedFace]) -> Void) {
        let visionImage = VisionImage(image: image)
        visionImage.orientation = image.imageOrientation
        process(visionImage, imageSize: image.size, completion: completion)
    }

    func detect(in cgImage: CGImage, orientation: CGImagePropertyOrientation, imageSize: CGSize, completion: @escaping ([DetectedFace]) -> Void) {
        let uiImage = UIImage(cgImage: cgImage, scale: 1.0, orientation: uiOrientation(from: orientation))
        detect(in: uiImage, completion: completion)
    }

    func detect(in pixelBuffer: CVPixelBuffer, orientation: CGImagePropertyOrientation, completion: @escaping ([DetectedFace]) -> Void) {
        let visionImage = VisionImage(buffer: pixelBuffer)
        visionImage.orientation = uiOrientation(from: orientation)
        let width = CVPixelBufferGetWidth(pixelBuffer)
        let height = CVPixelBufferGetHeight(pixelBuffer)
        process(visionImage, imageSize: CGSize(width: width, height: height), completion: completion)
    }

    // MARK: - Private helpers

    private func process(_ visionImage: VisionImage, imageSize: CGSize, completion: @escaping ([DetectedFace]) -> Void) {
        detector.process(visionImage) { mlKitFaces, error in
            guard error == nil, let mlKitFaces = mlKitFaces else {
                completion([])
                return
            }
            completion(mlKitFaces.map { self.mapFace($0) })
        }
    }

    private func mapFace(_ face: Face) -> DetectedFace {
        func point(_ type: FaceLandmarkType) -> CGPoint? {
            guard let lm = face.landmark(ofType: type) else { return nil }
            return CGPoint(x: CGFloat(lm.position.x), y: CGFloat(lm.position.y))
        }
        // leftEyeOpenProbability / rightEyeOpenProbability are Float; negative means unavailable
        let leftProb: Float? = face.leftEyeOpenProbability >= 0 ? face.leftEyeOpenProbability : nil
        let rightProb: Float? = face.rightEyeOpenProbability >= 0 ? face.rightEyeOpenProbability : nil

        return DetectedFace(
            boundingBox: face.frame,
            leftEye: point(.leftEye),
            rightEye: point(.rightEye),
            noseTip: point(.noseBase),
            mouthLeft: point(.mouthLeft),
            mouthRight: point(.mouthRight),
            yaw: Float(face.headEulerAngleY),
            pitch: Float(face.headEulerAngleX),
            roll: Float(face.headEulerAngleZ),
            leftEyeOpenProb: leftProb,
            rightEyeOpenProb: rightProb
        )
    }

    private func uiOrientation(from cgOrientation: CGImagePropertyOrientation) -> UIImage.Orientation {
        switch cgOrientation {
        case .up:           return .up
        case .upMirrored:   return .upMirrored
        case .down:         return .down
        case .downMirrored: return .downMirrored
        case .left:         return .left
        case .leftMirrored: return .leftMirrored
        case .right:        return .right
        case .rightMirrored: return .rightMirrored
        @unknown default:   return .up
        }
    }

    // MARK: - Face quality gate

    func isFullFace(_ face: DetectedFace, frameSize: CGSize) -> Bool {
        // All key landmarks must be pixel-detected (nil = occluded by mask or out of frame)
        guard let leftEye = face.leftEye,
              let rightEye = face.rightEye,
              let nose = face.noseTip,
              let mouthLeft = face.mouthLeft,
              let mouthRight = face.mouthRight else { return false }
        guard abs(face.yaw) <= 20.0, abs(face.pitch) <= 20.0 else { return false }
        let margin: CGFloat = 10
        guard face.boundingBox.origin.x >= margin,
              face.boundingBox.origin.y >= margin,
              face.boundingBox.maxX <= frameSize.width - margin,
              face.boundingBox.maxY <= frameSize.height - margin else { return false }
        // Face must be large enough (at least 15 % of the shorter frame dimension)
        let minSize = min(frameSize.width, frameSize.height) * 0.15
        guard face.boundingBox.width >= minSize, face.boundingBox.height >= minSize else { return false }
        // Both eyes must be open — native MLKit probabilities (0 = closed, 1 = open)
        if let leftOpen = face.leftEyeOpenProb, let rightOpen = face.rightEyeOpenProb {
            guard leftOpen >= 0.5, rightOpen >= 0.5 else { return false }
        }
        // Geometric lower-face visibility check (guards against masked faces).
        // In image coordinates Y increases downward, so "below" means higher Y.
        let faceTop = face.boundingBox.origin.y
        let faceHeight = face.boundingBox.height
        // Eye midpoint Y — used only to silence the unused-variable warning.
        let _ = (leftEye.y + rightEye.y) / 2
        // Nose must be in the lower half of the face box.
        guard nose.y > faceTop + faceHeight * 0.40 else { return false }
        // Both mouth corners must be below the nose.
        guard mouthLeft.y > nose.y, mouthRight.y > nose.y else { return false }
        // Nose-to-mouth gap must be at least 5 % of face height.
        let mouthMidY = (mouthLeft.y + mouthRight.y) / 2
        guard (mouthMidY - nose.y) > faceHeight * 0.05 else { return false }
        return true
    }
}
