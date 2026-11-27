import Foundation
import SwiftUI

/// Hero and item constants from OpenDota, cached on disk so the app works offline.
@MainActor
final class GameData: ObservableObject {
    static let shared = GameData()

    static let cdn = "https://cdn.cloudflare.steamstatic.com"

    @Published private(set) var heroes: [Int: HeroInfo] = [:]
    @Published private(set) var itemsByName: [String: ItemInfo] = [:]
    @Published private(set) var itemNameByID: [Int: String] = [:]
    private var heroIDByName: [String: Int] = [:]
    private var loading = false

    private init() {
        // Use whatever was cached last time right away.
        if let d = DiskCache.read("constants-heroes.json") { applyHeroes(d) }
        if let d = DiskCache.read("constants-items.json") { applyItems(d) }
        if let d = DiskCache.read("constants-item_ids.json") { applyItemIDs(d) }
    }

    var sortedHeroes: [HeroInfo] { heroes.values.sorted { $0.localizedName < $1.localizedName } }

    func load(force: Bool = false) async {
        if loading { return }
        let fresh = !force && !heroes.isEmpty && (DiskCache.age("constants-heroes.json") ?? .infinity) < 24 * 3600
        if fresh { return }
        loading = true
        defer { loading = false }
        let api = APIClient()
        if let d = try? await api.constants("heroes") {
            DiskCache.write(d, "constants-heroes.json")
            applyHeroes(d)
        }
        if let d = try? await api.constants("items") {
            DiskCache.write(d, "constants-items.json")
            applyItems(d)
        }
        if let d = try? await api.constants("item_ids") {
            DiskCache.write(d, "constants-item_ids.json")
            applyItemIDs(d)
        }
    }

    private func applyHeroes(_ data: Data) {
        guard let dict = try? APIClient.decoder.decode([String: HeroInfo].self, from: data) else { return }
        var byID: [Int: HeroInfo] = [:]
        var byName: [String: Int] = [:]
        for h in dict.values {
            byID[h.id] = h
            byName[h.name] = h.id
        }
        heroes = byID
        heroIDByName = byName
    }

    private func applyItems(_ data: Data) {
        // Decode entry by entry so one odd item doesn't drop the whole list.
        guard let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return }
        var out: [String: ItemInfo] = [:]
        for (key, value) in obj {
            guard let v = value as? [String: Any] else { continue }
            out[key] = ItemInfo(id: v["id"] as? Int, img: v["img"] as? String, dname: v["dname"] as? String,
                                cost: v["cost"] as? Int, qual: v["qual"] as? String, lore: v["lore"] as? String)
        }
        itemsByName = out
    }

    private func applyItemIDs(_ data: Data) {
        guard let dict = try? JSONDecoder().decode([String: String].self, from: data) else { return }
        var out: [Int: String] = [:]
        for (k, v) in dict { if let id = Int(k) { out[id] = v } }
        itemNameByID = out
    }

    // MARK: Lookups

    func hero(_ id: Int) -> HeroInfo? { heroes[id] }

    func hero(named name: String) -> HeroInfo? {
        heroIDByName[name].flatMap { heroes[$0] }
    }

    func heroName(_ id: Int) -> String { heroes[id]?.localizedName ?? "Hero \(id)" }

    /// Landscape portrait (256x144).
    func heroImageURL(_ id: Int) -> URL? {
        if let img = heroes[id]?.img { return URL(string: Self.cdn + img) }
        return nil
    }

    /// Small square-ish minimap icon.
    func heroIconURL(_ id: Int) -> URL? {
        if let icon = heroes[id]?.icon { return URL(string: Self.cdn + icon) }
        return nil
    }

    func heroImageURL(named name: String) -> URL? {
        heroIDByName[name].flatMap { heroImageURL($0) }
    }

    /// Item by numeric id (match data) or by name like "item_blink" / "blink" (replay data).
    func item(id: Int) -> (name: String, info: ItemInfo)? {
        guard id > 0, let name = itemNameByID[id], let info = itemsByName[name] else { return nil }
        return (name, info)
    }

    func item(named raw: String) -> ItemInfo? {
        let name = raw.hasPrefix("item_") ? String(raw.dropFirst(5)) : raw
        return itemsByName[name]
    }

    func itemImageURL(_ info: ItemInfo?) -> URL? {
        guard let img = info?.img else { return nil }
        return URL(string: Self.cdn + img)
    }
}

/// Small JSON blobs in Application Support.
enum DiskCache {
    static var dir: URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        let d = base.appendingPathComponent("cache", isDirectory: true)
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d
    }

    static func read(_ name: String) -> Data? {
        try? Data(contentsOf: dir.appendingPathComponent(name))
    }

    static func write(_ data: Data, _ name: String) {
        try? data.write(to: dir.appendingPathComponent(name), options: .atomic)
    }

    static func age(_ name: String) -> TimeInterval? {
        let attrs = try? FileManager.default.attributesOfItem(atPath: dir.appendingPathComponent(name).path)
        guard let date = attrs?[.modificationDate] as? Date else { return nil }
        return Date().timeIntervalSince(date)
    }

    static func size() -> Int64 {
        folderSize(dir)
    }

    static func clear() {
        try? FileManager.default.removeItem(at: dir)
    }

    static func folderSize(_ url: URL) -> Int64 {
        guard let e = FileManager.default.enumerator(at: url, includingPropertiesForKeys: [.fileSizeKey]) else { return 0 }
        var total: Int64 = 0
        for case let f as URL in e {
            total += Int64((try? f.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0)
        }
        return total
    }
}
