import SwiftUI

@main
struct AncientApp: App {
    @StateObject private var settings = AppSettings.shared
    @StateObject private var gameData = GameData.shared
    @StateObject private var replays = ReplayStore.shared
    @StateObject private var voice = VoicePlayer.shared

    init() {
        // Hero, item and avatar images go through the shared URL cache.
        URLCache.shared = URLCache(memoryCapacity: 30 * 1024 * 1024, diskCapacity: 200 * 1024 * 1024)
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(settings)
                .environmentObject(gameData)
                .environmentObject(replays)
                .environmentObject(voice)
                .preferredColorScheme(.dark)
                .tint(Theme.accent)
        }
    }
}

struct RootView: View {
    @EnvironmentObject var settings: AppSettings
    @EnvironmentObject var gameData: GameData

    var body: some View {
        Group {
            if settings.isConfigured {
                TabView {
                    NavigationStack { ProfileView(accountID: settings.accountID) }
                        .tabItem { Label("Profile", systemImage: "person.crop.circle") }
                    NavigationStack { MatchListView(accountID: settings.accountID) }
                        .tabItem { Label("Matches", systemImage: "list.bullet.rectangle") }
                    NavigationStack { HeroesView(accountID: settings.accountID) }
                        .tabItem { Label("Heroes", systemImage: "shield.lefthalf.filled") }
                    NavigationStack { ReplaysView() }
                        .tabItem { Label("Replays", systemImage: "play.rectangle") }
                    NavigationStack { SettingsView() }
                        .tabItem { Label("Settings", systemImage: "gearshape") }
                }
                .task { await gameData.load() }
            } else {
                NavigationStack { SetupView() }
            }
        }
    }
}
