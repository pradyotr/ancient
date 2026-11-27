import Foundation
import SwiftUI

/// Connection settings and the account being viewed. Stored in UserDefaults.
final class AppSettings: ObservableObject {
    static let shared = AppSettings()

    private let defaults = UserDefaults.standard

    @Published var serverURL: String {
        didSet { defaults.set(serverURL, forKey: "serverURL") }
    }
    @Published var token: String {
        didSet { defaults.set(token, forKey: "token") }
    }
    /// Your own account (Friend ID).
    @Published var accountID: Int64 {
        didSet { defaults.set(NSNumber(value: accountID), forKey: "accountID") }
    }

    private init() {
        serverURL = defaults.string(forKey: "serverURL") ?? ""
        token = defaults.string(forKey: "token") ?? ""
        accountID = (defaults.object(forKey: "accountID") as? NSNumber)?.int64Value ?? 0
    }

    var isConfigured: Bool {
        baseURL != nil && !token.isEmpty && accountID > 0
    }

    var baseURL: URL? {
        var s = serverURL.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !s.isEmpty else { return nil }
        if !s.hasPrefix("http://") && !s.hasPrefix("https://") { s = "https://" + s }
        while s.hasSuffix("/") { s.removeLast() }
        return URL(string: s)
    }
}
