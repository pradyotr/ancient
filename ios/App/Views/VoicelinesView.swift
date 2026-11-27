import SwiftUI

struct VoicelinesView: View {
    var heroName: String

    @EnvironmentObject var voice: VoicePlayer
    @State private var hero: VoicelineHero?
    @State private var error: String?
    @State private var search = ""
    @State private var favoritesOnly = false

    var body: some View {
        List {
            if hero == nil && error == nil {
                HStack { Spacer(); ProgressView(); Spacer() }
            }
            if let error { ErrorBanner(message: error) { Task { await load() } } }
            if let hero {
                Toggle("Favourites only", isOn: $favoritesOnly)
                ForEach(filtered(hero), id: \.title) { section in
                    Section(section.title) {
                        ForEach(section.lines) { line in
                            VoicelineRow(hero: heroName, line: line)
                        }
                    }
                }
            }
        }
        .searchable(text: $search, prompt: "Search lines")
        .navigationTitle(heroName)
        .navigationBarTitleDisplayMode(.inline)
        .task { if hero == nil { await load() } }
        .onDisappear { voice.stop() }
    }

    private func filtered(_ hero: VoicelineHero) -> [VoicelineSection] {
        hero.sections.compactMap { s in
            let lines = s.lines.filter { line in
                (search.isEmpty || line.text.localizedCaseInsensitiveContains(search))
                    && (!favoritesOnly || voice.isFavorite(line.url))
            }
            return lines.isEmpty ? nil : VoicelineSection(title: s.title, lines: lines)
        }
    }

    private func load() async {
        error = nil
        do {
            hero = try await APIClient().voicelines(heroName)
        } catch {
            self.error = error.localizedDescription
        }
    }
}

struct VoicelineRow: View {
    @EnvironmentObject var voice: VoicePlayer
    var hero: String
    var line: Voiceline

    var body: some View {
        HStack(spacing: 12) {
            Button {
                voice.toggle(line.url)
            } label: {
                Image(systemName: voice.playingURL == line.url ? "stop.circle.fill" : "play.circle.fill")
                    .font(.title2)
                    .foregroundStyle(Theme.accent)
            }
            .buttonStyle(.plain)
            Text(line.text).font(.callout)
            Spacer()
            Button {
                voice.toggleFavorite(hero: hero, line: line)
            } label: {
                Image(systemName: voice.isFavorite(line.url) ? "star.fill" : "star")
                    .foregroundStyle(voice.isFavorite(line.url) ? Theme.gold : .secondary)
            }
            .buttonStyle(.plain)
        }
        .contentShape(Rectangle())
        .onTapGesture { voice.toggle(line.url) }
    }
}
