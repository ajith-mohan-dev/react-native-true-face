import React
import UIKit

@objc(FaceSDKModule)
class FaceSDKModule: RCTEventEmitter {
    
    private var faceDetector: FaceDetectorIOS?
    private var faceEmbedding: FaceEmbeddingIOS?
    
    override init() {
        super.init()
    }
    
    @objc override static func requiresMainQueueSetup() -> Bool {
        return false
    }
    
    override func supportedEvents() -> [String] {
        return ["onFaceDetected"]
    }
    
    @objc func initSDK(_ resolve: @escaping RCTPromiseResolveBlock, rejecter reject: @escaping RCTPromiseRejectBlock) {
        do {
            faceDetector = FaceDetectorIOS()
            faceEmbedding = try FaceEmbeddingIOS()
            resolve(0)
        } catch {
            reject("INIT_ERROR", "Failed to initialize Face SDK: \(error.localizedDescription)", error)
        }
    }
    
    @objc func extractFaces(_ imageUri: String, resolver resolve: @escaping RCTPromiseResolveBlock, rejecter reject: @escaping RCTPromiseRejectBlock) {
        guard let detector = faceDetector, let embedding = faceEmbedding else {
            reject("NOT_INITIALIZED", "SDK not initialized. Call initSDK first.", nil)
            return
        }
        
        DispatchQueue.global(qos: .userInitiated).async {
            guard let image = self.loadImage(from: imageUri) else {
                reject("FILE_ERROR", "Cannot load image: \(imageUri)", nil)
                return
            }
            
            detector.detect(in: image) { faces in
                var results: [[String: Any]] = []
                
                let frameSize = image.size
                for face in faces {
                    guard detector.isFullFace(face, frameSize: frameSize) else { continue }
                    guard let aligned = FaceAlignerIOS.alignAndCrop(image: image, face: face) else {
                        continue
                    }
                    
                    do {
                        let embeddingVector = try embedding.getEmbedding(from: aligned)
                        let embeddingBase64 = FaceEmbeddingIOS.embeddingToBase64(embeddingVector)
                        let faceJpgBase64 = self.imageToBase64Jpeg(aligned)
                        
                        let faceData: [String: Any] = [
                            "x1": Int(face.boundingBox.origin.x),
                            "y1": Int(face.boundingBox.origin.y),
                            "x2": Int(face.boundingBox.origin.x + face.boundingBox.width),
                            "y2": Int(face.boundingBox.origin.y + face.boundingBox.height),
                            "yaw": face.yaw,
                            "pitch": face.pitch,
                            "roll": face.roll,
                            "embedding": embeddingBase64,
                            "faceJpg": faceJpgBase64,
                            "frameWidth": Int(image.size.width),
                            "frameHeight": Int(image.size.height),
                            "leftEyeOpenProb": face.leftEyeOpenProb ?? -1,
                            "rightEyeOpenProb": face.rightEyeOpenProb ?? -1
                        ]
                        results.append(faceData)
                    } catch {
                        print("FaceSDKModule: embedding failed for face: \(error)")
                    }
                }
                
                resolve(results)
            }
        }
    }
    
    @objc func similarityCalculation(_ template1: String, template2: String, resolver resolve: @escaping RCTPromiseResolveBlock, rejecter reject: @escaping RCTPromiseRejectBlock) {
        guard let embedding1 = FaceEmbeddingIOS.base64ToEmbedding(template1),
              let embedding2 = FaceEmbeddingIOS.base64ToEmbedding(template2) else {
            reject("DECODE_ERROR", "Failed to decode embedding templates", nil)
            return
        }
        
        let similarity = FaceEmbeddingIOS.cosineSimilarity(embedding1, embedding2)
        resolve(similarity)
    }
    
    @objc func startCamera(_ resolve: @escaping RCTPromiseResolveBlock, rejecter reject: @escaping RCTPromiseRejectBlock) {
        DispatchQueue.main.async {
            if let view = FaceCameraViewManager.shared?.getView() {
                if let detector = self.faceDetector {
                    view.faceDetector = detector
                }
                if let embedding = self.faceEmbedding {
                    view.faceEmbedding = embedding
                }
                view.startCamera()
                resolve(0)
            } else {
                reject("NO_VIEW", "FaceCameraView not mounted", nil)
            }
        }
    }
    
    @objc func stopCamera(_ resolve: @escaping RCTPromiseResolveBlock, rejecter reject: @escaping RCTPromiseRejectBlock) {
        DispatchQueue.main.async {
            FaceCameraViewManager.shared?.getView()?.stopCamera()
            resolve(0)
        }
    }
    
    @objc func setLivenessLevel(_ level: Int, resolver resolve: @escaping RCTPromiseResolveBlock, rejecter reject: @escaping RCTPromiseRejectBlock) {
        DispatchQueue.main.async {
            FaceCameraViewManager.shared?.getView()?.livenessLevel = level
            resolve(0)
        }
    }
    
    private func loadImage(from uri: String) -> UIImage? {
        if uri.hasPrefix("file://") {
            let path = String(uri.dropFirst(7))
            return UIImage(contentsOfFile: path)
        } else if uri.hasPrefix("/") {
            return UIImage(contentsOfFile: uri)
        } else if let url = URL(string: uri), let data = try? Data(contentsOf: url) {
            return UIImage(data: data)
        }
        return nil
    }
    
    private func imageToBase64Jpeg(_ image: UIImage) -> String {
        guard let data = image.jpegData(compressionQuality: 0.85) else { return "" }
        return data.base64EncodedString()
    }
}
