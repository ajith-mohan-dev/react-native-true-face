import UIKit
import AVFoundation

class FaceCameraViewIOS: UIView, AVCaptureVideoDataOutputSampleBufferDelegate {
    
    private var captureSession: AVCaptureSession?
    private var previewLayer: AVCaptureVideoPreviewLayer?
    private let videoOutput = AVCaptureVideoDataOutput()
    private let processingQueue = DispatchQueue(label: "com.facesdk.camera.processing")
    
    var faceDetector: FaceDetectorIOS?
    var faceEmbedding: FaceEmbeddingIOS?
    var livenessChecker = LivenessCheckerIOS()
    var onFaceDetected: (([[String: Any]]) -> Void)?
    
    private var isProcessing = false
    private var sessionGeneration: Int = 0
    private var warmupFramesRemaining: Int = 0
    private let cameraWarmupFrames: Int = 8
    
    var cameraLens: Int = 0 {
        didSet {
            if captureSession?.isRunning == true {
                stopCamera()
                startCamera()
            }
        }
    }
    
    var livenessLevel: Int = 1 {
        didSet {
            livenessChecker.level = LivenessLevel(rawValue: livenessLevel) ?? .passive
        }
    }
    
    override init(frame: CGRect) {
        super.init(frame: frame)
        setupView()
    }
    
    required init?(coder: NSCoder) {
        super.init(coder: coder)
        setupView()
    }
    
    private func setupView() {
        backgroundColor = .black
        clipsToBounds = true
    }
    
    override func layoutSubviews() {
        super.layoutSubviews()
        previewLayer?.frame = bounds
    }
    
    func startCamera() {
        guard captureSession == nil || captureSession?.isRunning == false else { return }
        
        warmupFramesRemaining = cameraWarmupFrames

        let session = AVCaptureSession()
        session.sessionPreset = .medium
        
        let position: AVCaptureDevice.Position = cameraLens == 0 ? .front : .back
        guard let camera = AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: position),
              let input = try? AVCaptureDeviceInput(device: camera) else {
            return
        }
        
        if session.canAddInput(input) {
            session.addInput(input)
        }
        
        videoOutput.setSampleBufferDelegate(self, queue: processingQueue)
        videoOutput.videoSettings = [kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA]
        videoOutput.alwaysDiscardsLateVideoFrames = true
        
        if session.canAddOutput(videoOutput) {
            session.addOutput(videoOutput)
        }
        
        if let connection = videoOutput.connection(with: .video) {
            if position == .front {
                connection.isVideoMirrored = true
            }
        }
        
        let preview = AVCaptureVideoPreviewLayer(session: session)
        preview.videoGravity = .resizeAspectFill
        preview.frame = bounds
        layer.insertSublayer(preview, at: 0)
        previewLayer = preview
        
        captureSession = session
        DispatchQueue.global(qos: .userInitiated).async {
            session.startRunning()
        }
    }
    
    func stopCamera() {
        sessionGeneration += 1   // Invalidate any in-flight async detections
        isProcessing = false
        captureSession?.stopRunning()
        captureSession = nil
        previewLayer?.removeFromSuperlayer()
        previewLayer = nil
        livenessChecker.reset()
    }
    
    func captureOutput(_ output: AVCaptureOutput, didOutput sampleBuffer: CMSampleBuffer, from connection: AVCaptureConnection) {
        // Skip warmup frames so autofocus has time to settle
        if warmupFramesRemaining > 0 {
            warmupFramesRemaining -= 1
            return
        }
        guard !isProcessing else { return }
        isProcessing = true

        guard let pixelBuffer = CMSampleBufferGetImageBuffer(sampleBuffer) else {
            isProcessing = false
            return
        }

        let generation = sessionGeneration
        
        let detector = faceDetector ?? {
            let d = FaceDetectorIOS()
            faceDetector = d
            return d
        }()
        
        detector.detect(in: pixelBuffer, orientation: .up) { [weak self] faces in
            guard let self = self else { return }
            // Discard result if camera was stopped/restarted since this detection began
            guard self.sessionGeneration == generation else {
                self.isProcessing = false
                return
            }

            guard !faces.isEmpty else {
                self.isProcessing = false
                return
            }
            
            guard let embeddingModel = self.faceEmbedding else {
                self.isProcessing = false
                return
            }
            
            let ciImage = CIImage(cvPixelBuffer: pixelBuffer)
            let context = CIContext()
            guard let cgImage = context.createCGImage(ciImage, from: ciImage.extent) else {
                self.isProcessing = false
                return
            }
            let uiImage = UIImage(cgImage: cgImage)
            
            var faceResults: [[String: Any]] = []
            
            let frameSize = CGSize(width: cgImage.width, height: cgImage.height)
            for face in faces {
                guard detector.isFullFace(face, frameSize: frameSize) else { continue }
                let liveness = self.livenessChecker.check(face: face)
                
                guard let aligned = FaceAlignerIOS.alignAndCrop(image: uiImage, face: face) else {
                    continue
                }
                
                do {
                    let embedding = try embeddingModel.getEmbedding(from: aligned)
                    let embeddingBase64 = FaceEmbeddingIOS.embeddingToBase64(embedding)
                    let faceJpgBase64 = self.imageToBase64Jpeg(aligned)
                    
                    let faceData: [String: Any] = [
                        "x1": Int(face.boundingBox.origin.x),
                        "y1": Int(face.boundingBox.origin.y),
                        "x2": Int(face.boundingBox.origin.x + face.boundingBox.width),
                        "y2": Int(face.boundingBox.origin.y + face.boundingBox.height),
                        "liveness": liveness.score,
                        "isLive": liveness.isLive,
                        "livenessStatus": liveness.reason,
                        "yaw": face.yaw,
                        "pitch": face.pitch,
                        "roll": face.roll,
                        "embedding": embeddingBase64,
                        "faceJpg": faceJpgBase64,
                        "frameWidth": cgImage.width,
                        "frameHeight": cgImage.height
                    ]
                    faceResults.append(faceData)
                } catch {
                    print("FaceCameraView: Embedding failed: \(error)")
                }
            }
            
            if !faceResults.isEmpty {
                self.onFaceDetected?(faceResults)
            }
            
            self.isProcessing = false
        }
    }
    
    private func imageToBase64Jpeg(_ image: UIImage) -> String {
        guard let data = image.jpegData(compressionQuality: 0.85) else { return "" }
        return data.base64EncodedString()
    }
    
    func cleanup() {
        stopCamera()
    }
}
