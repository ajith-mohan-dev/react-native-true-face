import UIKit
import CoreGraphics

class FaceAlignerIOS {
    
    static let outputSize: Int = 112
    private static let paddingRatio: CGFloat = 0.3
    
    static func alignAndCrop(image: UIImage, face: DetectedFace) -> UIImage? {
        guard let cgImage = image.cgImage else { return nil }
        
        if let leftEye = face.leftEye, let rightEye = face.rightEye {
            return alignByEyes(cgImage: cgImage, leftEye: leftEye, rightEye: rightEye, boundingBox: face.boundingBox)
        }
        return cropByBoundingBox(cgImage: cgImage, boundingBox: face.boundingBox)
    }
    
    private static func alignByEyes(cgImage: CGImage, leftEye: CGPoint, rightEye: CGPoint, boundingBox: CGRect) -> UIImage? {
        let dx = rightEye.x - leftEye.x
        let dy = rightEye.y - leftEye.y
        let angle = atan2(dy, dx)
        
        let centerX = (leftEye.x + rightEye.x) / 2
        let centerY = (leftEye.y + rightEye.y) / 2
        
        let imageWidth = CGFloat(cgImage.width)
        let imageHeight = CGFloat(cgImage.height)
        
        let context = CGContext(
            data: nil,
            width: cgImage.width,
            height: cgImage.height,
            bitsPerComponent: cgImage.bitsPerComponent,
            bytesPerRow: 0,
            space: cgImage.colorSpace ?? CGColorSpaceCreateDeviceRGB(),
            bitmapInfo: cgImage.bitmapInfo.rawValue
        )
        
        guard let ctx = context else {
            return cropByBoundingBox(cgImage: cgImage, boundingBox: boundingBox)
        }
        
        ctx.translateBy(x: centerX, y: imageHeight - centerY)
        ctx.rotate(by: angle)
        ctx.translateBy(x: -centerX, y: -(imageHeight - centerY))
        ctx.draw(cgImage, in: CGRect(x: 0, y: 0, width: imageWidth, height: imageHeight))
        
        guard let rotatedImage = ctx.makeImage() else {
            return cropByBoundingBox(cgImage: cgImage, boundingBox: boundingBox)
        }
        
        let padX = boundingBox.width * paddingRatio
        let padY = boundingBox.height * paddingRatio
        
        let cropRect = CGRect(
            x: max(0, boundingBox.origin.x - padX),
            y: max(0, boundingBox.origin.y - padY),
            width: min(imageWidth - max(0, boundingBox.origin.x - padX), boundingBox.width + 2 * padX),
            height: min(imageHeight - max(0, boundingBox.origin.y - padY), boundingBox.height + 2 * padY)
        )
        
        guard cropRect.width > 0 && cropRect.height > 0,
              let croppedImage = rotatedImage.cropping(to: cropRect) else {
            return cropByBoundingBox(cgImage: cgImage, boundingBox: boundingBox)
        }
        
        return resizeToOutput(cgImage: croppedImage)
    }
    
    private static func cropByBoundingBox(cgImage: CGImage, boundingBox: CGRect) -> UIImage? {
        let imageWidth = CGFloat(cgImage.width)
        let imageHeight = CGFloat(cgImage.height)
        
        let padX = boundingBox.width * paddingRatio
        let padY = boundingBox.height * paddingRatio
        
        let cropRect = CGRect(
            x: max(0, boundingBox.origin.x - padX),
            y: max(0, boundingBox.origin.y - padY),
            width: min(imageWidth - max(0, boundingBox.origin.x - padX), boundingBox.width + 2 * padX),
            height: min(imageHeight - max(0, boundingBox.origin.y - padY), boundingBox.height + 2 * padY)
        )
        
        guard cropRect.width > 0 && cropRect.height > 0,
              let croppedImage = cgImage.cropping(to: cropRect) else {
            return resizeToOutput(cgImage: cgImage)
        }
        
        return resizeToOutput(cgImage: croppedImage)
    }
    
    private static func resizeToOutput(cgImage: CGImage) -> UIImage? {
        let size = CGSize(width: outputSize, height: outputSize)
        UIGraphicsBeginImageContextWithOptions(size, true, 1.0)
        guard let context = UIGraphicsGetCurrentContext() else {
            UIGraphicsEndImageContext()
            return nil
        }
        context.interpolationQuality = .high
        UIImage(cgImage: cgImage).draw(in: CGRect(origin: .zero, size: size))
        let result = UIGraphicsGetImageFromCurrentImageContext()
        UIGraphicsEndImageContext()
        return result
    }
}
