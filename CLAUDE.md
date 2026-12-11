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
- **Game clock:** use `p.NetTick` for time, not `p.Tick`. NetTick/30 equals the combat log's `timestamp_raw`; the demo tick is about 24 s off. Clock = (NetTick − pausedTicks)/30 − m_flGameStartTime. Don't use the combat log's `timestamp`: it already leaves pauses out, so subtracting pausedTicks again shifts every event after a pause (fixed in timeline version 4).
- **Match analysis** (`server/internal/analysis`, phase 1 of a larger plan). The same parse pass that builds the timeline also writes `data/facts/{id}.json.gz` (`replay/facts.go`: hero-to-hero damage, creep and neutral kills, ward kills with killer, purchases, orders per minute). Valve deletes replays after about 2 weeks, so the facts are the only source for new metrics later: record raw events there, not conclusions. `analysis.Analyze(timeline, facts, meta)` computes metrics (definitions in `metrics.go` `Defs`, served to the apps) and findings (`findings.go`, severity great/good/inaccuracy/mistake/blunder, thresholds by rank band) for all 10 players. Reports are saved as `data/analysis/{id}.json` and computed only when the app asks (`POST/GET /api/analysis/{id}`). `GET /api/players/{id}/progress` aggregates them; its benchmark is the other same-role players in the user's own matches, who are the same rank. Bump `analysis.Version` when a rule changes (reports are recomputed from saved files) and `replay.FactsVersion` when the extraction changes. A report without facts is `partial`. Lanes come from hero positions from 1:00 to 10:00 (`lanes.go`); positions 1-5 from net worth and lane. The apps decode analysis JSON without the snake_case key strategy, because metric keys are snake_case map keys.
  - Facts version 2 (`replay/facts2.go`) adds: attack orders on low-health lane creeps (with creep HP and hero damage), every lane creep death with its killer, neutral camps (`CDOTA_NeutralSpawner`), neutral spawns and aggro orders, rune pickups, thinned player orders, enemy debuffs, linear projectiles, disjoints, and **Valve's per-player counters** from `CDOTA_DataRadiant/Dire` (`CounterFields`: camps stacked, rune pickups, Valve's miss counts, wards destroyed, smokes, TPs, stuns ...). Prefer a Valve counter when one exists: stacks from `m_iCampsStacked` match OpenDota exactly.
  - Creep entities are all named `npc_dota_creep_lane` and the combat log has no entity ids, so combat log hits can't be tied to a creep. A creep's combat-log death arrives in the same tick as its entity's death; `creepDied` matches them by team and melee/ranged/siege (closest killer wins ties). Attack orders carry the target entity id.
  - `m_iLastHitCount` also counts neutrals, wards and summoned units, so it is higher than lane creep last hits.
  - Last-hit accuracy (`analysis/creeps.go`): attempt = attack order on an enemy creep at ≤ 2 hits of HP or an own creep below half HP, plus any creep the player got; success = the player (or their summon) got it. Contested = an enemy hero tried for the same creep within 5 s.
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
- Match analysis next phases (not built yet):
  - Pull accuracy: facts record neutral aggro and `CampHits` (lane creeps hitting neutrals), but the three test pubs had no CampHits at all, so it is unverified. Combat log `NEUTRAL_CAMP_STACK` and `PICKUP_RUNE` events don't appear in current replays.
  - Spells dodged with reaction time, and your own skill-shot hit rate: needs a curated table of dodgeable spells (cast point, delay or speed, radius). `CDOTAUserMsg_CreateLinearProjectile` and `DodgeTrackingProjectiles` may help.
  - Item timings from `Facts.Purchases`, and a win-probability model to rate how much each mistake cost.
  - Each new kind of fact is only available for replays parsed after it was added.
