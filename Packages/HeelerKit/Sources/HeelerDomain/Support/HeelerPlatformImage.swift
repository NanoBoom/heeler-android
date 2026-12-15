#if canImport(CoreGraphics)
import CoreGraphics
#else
import Foundation
#endif
import Foundation
#if canImport(UIKit)
import UIKit

package typealias HeelerPlatformImage = UIImage

package enum HeelerPlatformImageFactory {
    package static func make(cgImage: CGImage) -> HeelerPlatformImage {
        UIImage(cgImage: cgImage)
    }
}
#elseif canImport(CoreGraphics)
package final class HeelerPlatformImage: NSObject, @unchecked Sendable {
    package let cgImage: CGImage?
    package let size: CGSize

    package init(cgImage: CGImage) {
        self.cgImage = cgImage
        self.size = CGSize(width: cgImage.width, height: cgImage.height)
    }
}

package enum HeelerPlatformImageFactory {
    package static func make(cgImage: CGImage) -> HeelerPlatformImage {
        HeelerPlatformImage(cgImage: cgImage)
    }
}
#else
/// Android and Linux have no CGImage. The host app decodes a picture and
/// hands Swift its own image to keep and give back (on Android, a `Bitmap`
/// behind a JNI global reference), with its pixel size and memory.
package final class HeelerPlatformImage: NSObject, @unchecked Sendable {
    package let hostImage: AnyObject
    package let size: CGSize
    /// Bytes of pixel memory, what a cache of decoded images is bounded by.
    package let byteCount: Int

    package init(hostImage: AnyObject, pixelWidth: Int, pixelHeight: Int, byteCount: Int) {
        self.hostImage = hostImage
        self.size = CGSize(width: pixelWidth, height: pixelHeight)
        self.byteCount = byteCount
    }
}

package enum HeelerPlatformImageFactory {
    /// The host app installs `decoder` at launch (on Android, `BitmapFactory`
    /// with `inSampleSize`, then a scale). Given encoded image bytes, it does
    /// what ImageIO's thumbnail does on Apple platforms: applies the
    /// orientation and fits the long edge in `maximumPixelSize`. It throws
    /// `ChatImagePreviewError.invalidImage` for bytes that are not an image
    /// or for a source past 200 million pixels. Until it is installed,
    /// decoding throws.
    package nonisolated(unsafe) static var decoder:
        (@Sendable (_ data: Data, _ maximumPixelSize: Int) throws -> HeelerPlatformImage)?

    package static func decode(_ data: Data, maximumPixelSize: Int) throws -> HeelerPlatformImage {
        guard let decoder else { throw PlatformServiceUnavailable("Image decoding") }
        return try decoder(data, maximumPixelSize)
    }
}
#endif
