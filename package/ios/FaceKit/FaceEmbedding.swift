import UIKit
import TensorFlowLite

class FaceEmbeddingIOS {
    
    static let inputSize = 112
    static let embeddingSize = 192
    private static let imageMean: Float = 127.5
    private static let imageStd: Float = 128.0
    
    private var interpreter: Interpreter
    
    init() throws {
        guard let modelPath = Bundle.main.path(forResource: "mobilefacenet", ofType: "tflite") else {
            throw FaceEmbeddingError.modelNotFound
        }
        
        var options = Interpreter.Options()
        options.threadCount = 4
        interpreter = try Interpreter(modelPath: modelPath, options: options)
        try interpreter.allocateTensors()
    }
    
    func getEmbedding(from alignedFace: UIImage) throws -> [Float] {
        guard let resized = resize(image: alignedFace, to: CGSize(width: FaceEmbeddingIOS.inputSize, height: FaceEmbeddingIOS.inputSize)),
              let pixelData = getPixelData(from: resized) else {
            throw FaceEmbeddingError.preprocessingFailed
        }
        
        let inputData = preprocessPixels(pixelData)
        
        try interpreter.copy(inputData, toInputAt: 0)
        try interpreter.invoke()
        
        let outputTensor = try interpreter.output(at: 0)
        let outputData = outputTensor.data
        
        var embedding = [Float](repeating: 0, count: FaceEmbeddingIOS.embeddingSize)
        _ = embedding.withUnsafeMutableBytes { ptr in
            outputData.copyBytes(to: ptr)
        }
        
        return l2Normalize(embedding)
    }
    
    func getEmbeddingAsBase64(from alignedFace: UIImage) throws -> String {
        let embedding = try getEmbedding(from: alignedFace)
        return FaceEmbeddingIOS.embeddingToBase64(embedding)
    }
    
    private func resize(image: UIImage, to size: CGSize) -> UIImage? {
        UIGraphicsBeginImageContextWithOptions(size, true, 1.0)
        image.draw(in: CGRect(origin: .zero, size: size))
        let resized = UIGraphicsGetImageFromCurrentImageContext()
        UIGraphicsEndImageContext()
        return resized
    }
    
    private func getPixelData(from image: UIImage) -> [UInt8]? {
        guard let cgImage = image.cgImage else { return nil }
        let width = cgImage.width
        let height = cgImage.height
        let bytesPerPixel = 4
        let bytesPerRow = bytesPerPixel * width
        var pixelData = [UInt8](repeating: 0, count: width * height * bytesPerPixel)
        
        let colorSpace = CGColorSpaceCreateDeviceRGB()
        guard let context = CGContext(
            data: &pixelData,
            width: width,
            height: height,
            bitsPerComponent: 8,
            bytesPerRow: bytesPerRow,
            space: colorSpace,
            bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue
        ) else { return nil }
        
        context.draw(cgImage, in: CGRect(x: 0, y: 0, width: width, height: height))
        return pixelData
    }
    
    private func preprocessPixels(_ pixels: [UInt8]) -> Data {
        let pixelCount = FaceEmbeddingIOS.inputSize * FaceEmbeddingIOS.inputSize
        var floatArray = [Float](repeating: 0, count: pixelCount * 3)
        
        for i in 0..<pixelCount {
            let offset = i * 4
            floatArray[i * 3] = (Float(pixels[offset]) - FaceEmbeddingIOS.imageMean) / FaceEmbeddingIOS.imageStd
            floatArray[i * 3 + 1] = (Float(pixels[offset + 1]) - FaceEmbeddingIOS.imageMean) / FaceEmbeddingIOS.imageStd
            floatArray[i * 3 + 2] = (Float(pixels[offset + 2]) - FaceEmbeddingIOS.imageMean) / FaceEmbeddingIOS.imageStd
        }
        
        return floatArray.withUnsafeBufferPointer { Data(buffer: $0) }
    }
    
    private func l2Normalize(_ embedding: [Float]) -> [Float] {
        let sum = embedding.reduce(0) { $0 + $1 * $1 }
        let norm = sqrt(sum)
        guard norm > 0 else { return embedding }
        return embedding.map { $0 / norm }
    }
    
    static func cosineSimilarity(_ a: [Float], _ b: [Float]) -> Float {
        guard a.count == b.count else { return 0 }
        var dot: Float = 0
        var normA: Float = 0
        var normB: Float = 0
        for i in 0..<a.count {
            dot += a[i] * b[i]
            normA += a[i] * a[i]
            normB += b[i] * b[i]
        }
        let denom = sqrt(normA) * sqrt(normB)
        return denom > 0 ? dot / denom : 0
    }
    
    static func embeddingToBase64(_ embedding: [Float]) -> String {
        var data = Data(count: embedding.count * 4)
        for (i, value) in embedding.enumerated() {
            var v = value
            let bytes = withUnsafeBytes(of: &v) { Data($0) }
            data.replaceSubrange(i*4..<(i+1)*4, with: bytes)
        }
        return data.base64EncodedString()
    }
    
    static func base64ToEmbedding(_ base64: String) -> [Float]? {
        guard let data = Data(base64Encoded: base64) else { return nil }
        let count = data.count / 4
        var embedding = [Float](repeating: 0, count: count)
        for i in 0..<count {
            let range = i*4..<(i+1)*4
            let bytes = data.subdata(in: range)
            embedding[i] = bytes.withUnsafeBytes { $0.load(as: Float.self) }
        }
        return embedding
    }
}

enum FaceEmbeddingError: Error {
    case modelNotFound
    case preprocessingFailed
    case inferenceFailed
}
