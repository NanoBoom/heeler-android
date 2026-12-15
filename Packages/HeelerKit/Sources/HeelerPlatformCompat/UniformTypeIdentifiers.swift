// The Uniform Type Identifiers HeelerKit names, for platforms without the
// UniformTypeIdentifiers framework (Android, Linux). Empty where it exists.
#if !canImport(UniformTypeIdentifiers)
public struct UTType: Hashable, Sendable {
    public let identifier: String
    public let preferredFilenameExtension: String?
    /// This type's identifier and those of the types here it conforms to.
    private let conformances: Set<String>

    private init(identifier: String, preferredFilenameExtension: String? = nil, conformsTo parents: [UTType] = []) {
        self.identifier = identifier
        self.preferredFilenameExtension = preferredFilenameExtension
        conformances = parents.reduce(into: [identifier]) { $0.formUnion($1.conformances) }
    }

    public func conforms(to type: UTType) -> Bool {
        conformances.contains(type.identifier)
    }

    /// The type named `identifier`, when it is one of the types here. Apple's
    /// registry knows many more, so an identifier it knows can be nil here.
    public init?(_ identifier: String) {
        guard let known = Self.known.first(where: { $0.identifier == identifier }) else { return nil }
        self = known
    }

    public static let movie = UTType(identifier: "public.movie")
    public static let video = UTType(identifier: "public.video", conformsTo: [movie])
    public static let mpeg4Movie = UTType(identifier: "public.mpeg-4", preferredFilenameExtension: "mp4", conformsTo: [movie])
    public static let quickTimeMovie = UTType(identifier: "com.apple.quicktime-movie", preferredFilenameExtension: "mov", conformsTo: [movie])
    public static let appleProtectedMPEG4Video = UTType(identifier: "com.apple.protected-mpeg-4-video", conformsTo: [movie])
    public static let avi = UTType(identifier: "public.avi", preferredFilenameExtension: "avi", conformsTo: [movie])
    public static let mpeg = UTType(identifier: "public.mpeg", preferredFilenameExtension: "mpg", conformsTo: [movie])

    public static let image = UTType(identifier: "public.image")
    public static let png = UTType(identifier: "public.png", preferredFilenameExtension: "png", conformsTo: [image])
    public static let jpeg = UTType(identifier: "public.jpeg", preferredFilenameExtension: "jpeg", conformsTo: [image])
    public static let heic = UTType(identifier: "public.heic", preferredFilenameExtension: "heic", conformsTo: [image])
    public static let heif = UTType(identifier: "public.heif", preferredFilenameExtension: "heif", conformsTo: [image])
    public static let gif = UTType(identifier: "com.compuserve.gif", preferredFilenameExtension: "gif", conformsTo: [image])
    public static let webP = UTType(identifier: "org.webmproject.webp", preferredFilenameExtension: "webp", conformsTo: [image])
    public static let tiff = UTType(identifier: "public.tiff", preferredFilenameExtension: "tiff", conformsTo: [image])

    private static let known: [UTType] = [
        movie, video, mpeg4Movie, quickTimeMovie, appleProtectedMPEG4Video, avi, mpeg,
        image, png, jpeg, heic, heif, gif, webP, tiff,
    ]
}
#endif
