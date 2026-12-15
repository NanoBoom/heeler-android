// The Uniform Type Identifiers HeelerKit names, for platforms without the
// UniformTypeIdentifiers framework (Android, Linux). Empty where it exists.
#if !canImport(UniformTypeIdentifiers)
public struct UTType: Hashable, Sendable {
    public let identifier: String
    public let preferredFilenameExtension: String?
    /// This type's identifier and those of the types here it conforms to.
    private let conformances: Set<String>

    private init(_ identifier: String, preferredFilenameExtension: String? = nil, conformsTo parents: [UTType] = []) {
        self.identifier = identifier
        self.preferredFilenameExtension = preferredFilenameExtension
        conformances = parents.reduce(into: [identifier]) { $0.formUnion($1.conformances) }
    }

    public func conforms(to type: UTType) -> Bool {
        conformances.contains(type.identifier)
    }

    public static let movie = UTType("public.movie")
    public static let video = UTType("public.video", conformsTo: [movie])
    public static let mpeg4Movie = UTType("public.mpeg-4", preferredFilenameExtension: "mp4", conformsTo: [movie])
}
#endif
