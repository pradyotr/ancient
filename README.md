# Ancient

A personal Dota 2 companion app for iPhone:

- **Profile:** rank, wins and losses, recent form, most played heroes.
- **Matches:** full match history and the scoreboard for each match: K/D/A, LH/DN, net worth, GPM/XPM, damage, healing, items, backpack, neutral item, wards, stuns and draft. Graphs for team gold and XP advantage, and net worth, XP and last hits for each player. Item purchase timings.
- **Heroes:** your games and win rate on every hero, with base stats and your recent games.
- **Voice lines:** every response for every hero. Play them and star favourites, which are saved for offline use.
- **2D replays:** download a match's replay, then watch it on the whole map. You can drag, pinch-zoom and follow a hero. It shows HP and mana bars, items, creeps, neutrals, Roshan, wards with vision range, building HP, the kill feed, and a scrubber with markers for kills and objectives. Speed goes from 0.5× to 32×.

## Layout

| Folder | What |
|---|---|
| `server/` | Go backend: OpenDota proxy and cache, wiki voice lines, replay → timeline parser (manta) |
| `ios/` | SwiftUI app (XcodeGen project), `Packages/AncientCore` has the shared logic and tests |
| `deploy/` | Docker Compose, Caddy and the setup script for the free Oracle Cloud VM |

## Get it running

1. **Backend:** follow `deploy/README.md`. At the end it gives you a server address and a token.
2. **App:** push to `main` (or run the **iOS** workflow). Download the `Ancient-ipa` artifact and install it with AltStore.
3. Open the app and enter the server, the token and your Friend ID.
4. In Dota: **Settings → Social → Expose Public Match Data** must be on.

Valve keeps replays for about two weeks, so download the ones you want to keep while they are available.

Data comes from [OpenDota](https://www.opendota.com) and voice lines from the [Dota 2 wiki](https://dota2.fandom.com). Dota 2 and its assets belong to Valve.
