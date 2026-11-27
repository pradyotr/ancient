import AncientCore
import SwiftUI

/// Replays saved on this phone.
struct ReplaysView: View {
    @EnvironmentObject var replays: ReplayStore
    @EnvironmentObject var gameData: GameData
    @State private var watching: SavedReplay?

    var body: some View {
        List {
            if replays.saved.isEmpty {
                VStack(spacing: 10) {
                    Image(systemName: "play.rectangle").font(.largeTitle).foregroundStyle(.secondary)
                    Text("No saved replays").font(.headline)
                    Text("Open a match and tap Download to save its 2D replay here. Valve keeps replays for about two weeks.")
                        .multilineTextAlignment(.center).font(.callout).foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 40)
                .listRowSeparator(.hidden)
            }
            ForEach(replays.saved) { r in
                Button { watching = r } label: {
                    HStack(spacing: 10) {
                        WinLossBadge(won: r.won)
                        HeroPortrait(heroID: r.heroId, height: 34)
                        VStack(alignment: .leading, spacing: 3) {
                            Text(gameData.heroName(r.heroId)).font(.subheadline.bold())
                            Text("\(r.duration.duration) · \(DateText.relative(Date(timeIntervalSince1970: TimeInterval(r.startTime))))")
                                .font(.caption).foregroundStyle(.secondary)
                        }
                        Spacer()
                        Text(ByteCountFormatter.string(fromByteCount: r.size, countStyle: .file))
                            .font(.caption).foregroundStyle(.secondary)
                        Image(systemName: "play.fill").foregroundStyle(Theme.accent)
                    }
                }
                .buttonStyle(.plain)
            }
            .onDelete { idx in
                for i in idx { replays.delete(replays.saved[i].matchId) }
            }
        }
        .listStyle(.plain)
        .navigationTitle("Replays")
        .fullScreenCover(item: $watching) { r in ReplayViewerContainer(matchID: r.matchId) }
    }
}
