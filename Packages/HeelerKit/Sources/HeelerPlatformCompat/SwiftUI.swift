// SwiftUI's list edits on collections, which HeelerKit's stores use, for
// platforms without SwiftUI (Android, Linux). Empty where SwiftUI exists.
#if !canImport(SwiftUI)
import Foundation

extension MutableCollection where Self: RangeReplaceableCollection {
    /// Moves the elements at `source`, in order, to just before the element
    /// that was at `destination`, as a list's drag does.
    public mutating func move(fromOffsets source: IndexSet, toOffset destination: Int) {
        var before: [Element] = []
        var moved: [Element] = []
        var after: [Element] = []
        for (offset, element) in enumerated() {
            if source.contains(offset) {
                moved.append(element)
            } else if offset < destination {
                before.append(element)
            } else {
                after.append(element)
            }
        }
        self = Self(before + moved + after)
    }

    /// Removes the elements at `offsets`, as a list's delete does.
    public mutating func remove(atOffsets offsets: IndexSet) {
        for offset in offsets.reversed() {
            remove(at: index(startIndex, offsetBy: offset))
        }
    }
}
#endif
