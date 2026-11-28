# Ancient

A personal iOS app for one person's Dota 2 account: profile, match history with full scoreboards and graphs, hero stats, hero voice lines, and a 2D replay viewer of the whole map. It is not for the App Store.

Two parts:
- `server/`: a Go backend. It proxies and caches OpenDota, reads voice lines from the Dota 2 wiki, and turns replays into compact timelines.
- `ios/`: a SwiftUI app. It only talks to the backend.
- `android/`: the same app in Kotlin + Jetpack Compose (see `android/README.md`). It is built in Docker (`ancient-android-build` image from `android/docker/Dockerfile`) or by `.github/workflows/android.yml`. `android/app/src/main/java/com/pradyot/ancient/core/` is a port of AncientCore: a timeline format change must update it as well. Release builds are signed with `android/ancient-release.jks` (gitignored, do not lose it).

## How it works

- **Data:** the app calls the backend. The backend calls OpenDota (`internal/opendota`) with a disk cache. Parsed matches are cached for good. OpenDota's free limit is about 60 requests a minute and 3000 a day, so keep the caching.
- **Replays, on demand only.** There are no scheduled jobs and no automatic downloads; the user wants this. When the user taps **Download**:
  1. `POST /api/replays/{id}` starts a job (`internal/replay/service.go`).
  2. The backend gets `cluster` and `replay_salt` from OpenDota. If they are missing, it sends a parse request and waits.
  3. It downloads `http://replay{cluster}.valve.net/570/{id}_{salt}.dem.bz2`. **The file is zstd even though it is named .bz2.** `Decompress` detects the format from the magic bytes.
  4. It decompresses and parses as one stream with manta (`parse.go`). The .dem never touches the disk.
  5. It writes `data/timelines/{id}.json.gz`, about 1.2 MB for a 45-minute game.
  6. The app polls `GET /api/replays/{id}`, then downloads the timeline and keeps it gzipped (`ReplayStore`, `Gzip.swift`).
- **Timeline format:** `server/internal/replay/timeline.go` and `ios/Packages/AncientCore/Sources/AncientCore/Timeline.swift` must match. Hero frames every 0.5 s and unit frames every 1 s, in columnar arrays. Buildings, wards and events are separate lists. Since version 2 there are also `casts` (ability and item uses, aimed from `CDOTAUserMsg_SpectatorPlayerUnitOrders` matched to combat-log casts; AoE radius from OpenDota constants) and `buffs` (barrier / BKB / save modifiers from the combat log, see `spells.go`). Version 3 (`extras.go`) adds per-player `abilities` (visible `m_vecAbilities` with level and Rubick's `stolen` flag, recorded on change), `chat` (all/team, from `CDOTAUserMsg_ChatMessage` and `SayText2`) and `multikill` / `streak` events with a `count`, from the combat log. Both viewers show the version 3 data: a chat panel, announcer banners for multi-kills and streaks, and the selected hero's spells with levels. If you change the format, bump `TimelineVersion` and `ReplayTimeline.currentVersion` and update both sides and the tests. The server re-parses older saved timelines when the app asks again; the viewer offers an "Update" button for them.
- **Game clock:** use `p.NetTick` for time, not `p.Tick`. NetTick/30 equals combat log timestamps; the demo tick is about 24 s off. Clock = (NetTick − pausedTicks)/30 − m_flGameStartTime.
- **Players:** found through `CDOTA_PlayerResource.m_vecPlayerTeamData.NNNN.m_hSelectedHero`. That handle skips illusions. Per-player stats (net worth, LH, XP) come from `CDOTA_DataRadiant/Dire.m_vecDataTeam`, matched by steam id. Combat log player ids match the hero's `m_iPlayerID`, not the resource index.
- **Map:** `ios/App/Resources/dota_map.jpg` is the in-game overview (`materials/overviews/dota_psd_8b4a9409.vtex_c` from `pak01_dir.vpk`, 1024×1024 RGBA8888). `MapGeometry.current` holds the world bounds it covers, calibrated against fountains and towers. When Valve changes the map, extract the new overview and recalibrate by drawing building positions from a timeline over the image.
- **Viewer:** `ios/App/Viewer`. `ReplayScene` (SpriteKit) uses Dota world units as scene coordinates. The camera scale is world units per screen point. Markers are rescaled every frame to keep a constant size on screen. `ReplayController` holds the time; `clock` is published about 10 times a second for SwiftUI.

## Hard constraints (same as the Hisaab app)

- **No Mac.** Development is on Windows. iOS builds run only on GitHub Actions `macos-latest` (`.github/workflows/ios.yml` → artifact `Ancient-ipa`). There is no simulator or debugger.
- **I can't compile the iOS app locally.** Use conservative, well-known SwiftUI/SpriteKit/Charts APIs. After app changes, the real check is a CI run (`ship-build` skill). Read failures with `gh run view --log-failed`.
- **Install with AltStore Classic** (AltServer on Windows) and a free Apple ID. The app expires after 7 days. AltStore allows 3 apps including itself, and Hisaab is already one. This app uses 1 App ID (no extensions).
- **Swift 5 language mode**, iOS 17 deployment target. Don't mark types used by `SKScene` overrides as `@MainActor` (see `ReplayController`).
- **Don't reuse SwiftUI type names** for models (`Transaction`, `Text`, `Label`, `Color` ...). That broke Hisaab's first CI build.
- **AncientCore must stay pure Foundation** so it builds on Linux. Test it locally with Docker: `docker run --rm -v "<repo>/ios/Packages/AncientCore:/pkg" swift:5.10 sh -c "cd /pkg && swift test"`.
- **Go isn't installed on this PC.** Use Docker: `docker run --rm -v "<repo>/server:/src" -v gomod:/go/pkg/mod -w /src golang:1.25 go test ./...`. Set `REPLAY_FILE=/path/to/replay.dem.bz2` to run the full parser test on a real replay. Replays are 50+ MB, so never commit one.
- Don't commit or push unless the user asks.

## Backend deployment

Oracle Cloud Always Free Ampere VM with Docker Compose and Caddy, using an sslip.io hostname for HTTPS. See `deploy/README.md`. The image is built by `.github/workflows/server.yml` and pushed to `ghcr.io/pradyotr/ancient-server`. The API uses one bearer token (`API_TOKEN`).

## Known limitations / next steps

- The map is the 1024 px in-game overview, so it gets soft when you zoom in a lot. Better: render a high-res top-down map from `maps/dota.vpk` with Source 2 Viewer. Running that tool needs the user's permission.
- There is no fog of war and no hero-to-hero damage view in the viewer. Spells are shown as icons, lines and areas, not real effects; vector spells use a fixed 900-unit length when the drag was shorter.
- Timelines stay on the server forever. Add cleanup if the disk fills up.
