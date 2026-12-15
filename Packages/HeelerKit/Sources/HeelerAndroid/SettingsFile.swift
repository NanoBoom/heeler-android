import Foundation

/// Keeps a UserDefaults (the Host catalog, pinned host keys, every store's
/// settings) in one property-list file, because CoreFoundation does not keep
/// it on Android: nothing it writes reaches the app's files, and off Apple
/// platforms it overwrites its file in place, so a kill mid-write loses it.
/// The bridge restores the file before any store reads UserDefaults and saves
/// it after every command (android/BRIDGE.md, Start).
final class SettingsFile {
    let url: URL
    private let defaults: UserDefaults
    /// What the file holds now, so a save that changes nothing writes nothing.
    private var written: Data?

    /// The key `check` writes.
    static let checkKey = "heeler.android.settingsCheck"

    init(directory: URL, defaults: UserDefaults = .standard) {
        url = directory.appendingPathComponent("defaults.plist")
        self.defaults = defaults
    }

    /// Copies the saved keys into `defaults`. No file is a first start.
    func restore() throws {
        guard FileManager.default.fileExists(atPath: url.path) else { return }
        let data = try Data(contentsOf: url)
        guard let saved = try PropertyListSerialization.propertyList(from: data, format: nil) as? [String: Any] else {
            throw CocoaError(.propertyListReadCorrupt)
        }
        for (key, value) in saved {
            defaults.set(value, forKey: key)
        }
        written = data
    }

    /// Writes every key of `defaults` to the file, atomically (a temporary
    /// file in the same folder, then a rename), if anything changed.
    func save() throws {
        let data = try PropertyListSerialization.data(
            fromPropertyList: defaults.dictionaryRepresentation(), format: .xml, options: 0)
        guard data != written else { return }
        try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        try data.write(to: url, options: .atomic)
        written = data
    }

    /// Saves a new value under `checkKey` and reads the file back: throws
    /// unless the value reached the file.
    func check() throws {
        let value = UUID().uuidString
        defaults.set(value, forKey: Self.checkKey)
        try save()
        let saved = try PropertyListSerialization.propertyList(from: Data(contentsOf: url), format: nil) as? [String: Any]
        guard saved?[Self.checkKey] as? String == value else {
            throw CocoaError(.fileWriteUnknown, userInfo: [NSFilePathErrorKey: url.path])
        }
    }
}
