import AncientCore
import SwiftUI

/// First-run screen: backend address, token and your Friend ID.
struct SetupView: View {
    @EnvironmentObject var settings: AppSettings
    @State private var server = ""
    @State private var token = ""
    @State private var friendID = ""
    @State private var checking = false
    @State private var error: String?

    var body: some View {
        Form {
            Section {
                VStack(alignment: .leading, spacing: 6) {
                    Text("Ancient").font(.largeTitle.bold())
                    Text("Your Dota 2 profile, matches, heroes and replays.")
                        .foregroundStyle(.secondary)
                }
                .padding(.vertical, 6)
            }
            ConnectionFields(server: $server, token: $token, friendID: $friendID)
            if let error {
                Section { Text(error).foregroundStyle(Theme.loss) }
            }
            Section {
                Button {
                    Task { await save() }
                } label: {
                    HStack {
                        Text("Connect")
                        if checking { Spacer(); ProgressView() }
                    }
                }
                .disabled(checking || server.isEmpty || token.isEmpty || friendID.isEmpty)
            } footer: {
                Text("In Dota, turn on Settings → Social → Expose Public Match Data, or OpenDota can't see your matches.")
            }
        }
        .navigationTitle("Set up")
        .onAppear {
            server = settings.serverURL
            token = settings.token
            if settings.accountID > 0 { friendID = "\(settings.accountID)" }
        }
    }

    private func save() async {
        error = nil
        guard let id = SteamID.accountID(from: friendID) else {
            error = "That doesn't look like a Friend ID. It's the number on your Dota profile card."
            return
        }
        checking = true
        defer { checking = false }
        let old = (settings.serverURL, settings.token)
        settings.serverURL = server
        settings.token = token
        do {
            let api = APIClient()
            try await api.health()
            _ = try await api.player(id)
            settings.accountID = id
        } catch {
            settings.serverURL = old.0
            settings.token = old.1
            self.error = error.localizedDescription
        }
    }
}

struct ConnectionFields: View {
    @Binding var server: String
    @Binding var token: String
    @Binding var friendID: String

    var body: some View {
        Section("Server") {
            TextField("https://your-server", text: $server)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .keyboardType(.URL)
            SecureField("Token", text: $token)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
        }
        Section("Your account") {
            TextField("Friend ID", text: $friendID)
                .keyboardType(.numberPad)
        }
    }
}

struct SettingsView: View {
    @EnvironmentObject var settings: AppSettings
    @EnvironmentObject var gameData: GameData
    @EnvironmentObject var replays: ReplayStore
    @EnvironmentObject var voice: VoicePlayer
    @State private var server = ""
    @State private var token = ""
    @State private var friendID = ""
    @State private var message: String?
    @State private var cacheSize: Int64 = 0
    @State private var imageCacheSize: Int = 0

    var body: some View {
        Form {
            ConnectionFields(server: $server, token: $token, friendID: $friendID)
            Section {
                Button("Save and test connection") { Task { await save() } }
                if let message { Text(message).font(.callout).foregroundStyle(.secondary) }
            }
            Section("Storage") {
                LabeledContent("Saved replays", value: bytes(replays.totalSize))
                LabeledContent("Saved voice lines", value: bytes(voice.storageSize))
                LabeledContent("Data cache", value: bytes(cacheSize))
                LabeledContent("Image cache", value: bytes(Int64(imageCacheSize)))
                Button("Clear image and data cache") {
                    URLCache.shared.removeAllCachedResponses()
                    DiskCache.clear()
                    refreshSizes()
                    Task { await gameData.load(force: true) }
                }
                Button("Delete all saved replays", role: .destructive) { replays.deleteAll() }
            }
            Section("About") {
                LabeledContent("Version", value: Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "–")
                Text("Data from OpenDota. Voice lines from the Dota 2 wiki. Dota 2 is a trademark of Valve.")
                    .font(.footnote).foregroundStyle(.secondary)
            }
        }
        .navigationTitle("Settings")
        .onAppear {
            server = settings.serverURL
            token = settings.token
            friendID = "\(settings.accountID)"
            refreshSizes()
        }
    }

    private func refreshSizes() {
        cacheSize = DiskCache.size()
        imageCacheSize = URLCache.shared.currentDiskUsage
    }

    private func bytes(_ n: Int64) -> String {
        ByteCountFormatter.string(fromByteCount: n, countStyle: .file)
    }

    private func save() async {
        guard let id = SteamID.accountID(from: friendID) else {
            message = "Invalid Friend ID"
            return
        }
        settings.serverURL = server
        settings.token = token
        settings.accountID = id
        do {
            try await APIClient().health()
            _ = try await APIClient().player(id)
            message = "Connected."
        } catch {
            message = error.localizedDescription
        }
    }
}
