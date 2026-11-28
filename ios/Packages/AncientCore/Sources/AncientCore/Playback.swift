import Foundation

/// A hero's state at a moment in the replay.
public struct HeroState: Sendable, Equatable {
    public var x: Double
    public var y: Double
    public var hp: Int
    public var maxHp: Int
    public var mana: Int
    public var maxMana: Int
    public var level: Int
    public var alive: Bool
    public var netWorth: Int
    public var gold: Int
    public var lastHits: Int
    public var denies: Int
    public var kills: Int
    public var deaths: Int
    public var assists: Int

    public var hpFraction: Double { maxHp > 0 ? min(1, max(0, Double(hp) / Double(maxHp))) : 0 }
    public var manaFraction: Double { maxMana > 0 ? min(1, max(0, Double(mana) / Double(maxMana))) : 0 }
}

public struct TeamTotals: Sendable, Equatable {
    public var kills: Int
    public var netWorth: Int
    public var xp: Int
}

/// Read-only lookups into a timeline for a given clock time.
public struct Playback: Sendable {
    public let timeline: ReplayTimeline

    /// Moves longer than this between two frames are teleports (TP, respawn, blink); don't animate them.
    public static let teleportDistance: Double = 1200

    public init(_ timeline: ReplayTimeline) {
        self.timeline = timeline
    }

    public var start: Double { timeline.start }
    public var end: Double { timeline.end }

    public func clamp(_ t: Double) -> Double { min(max(t, start), end) }

    /// The frame at or before t and the fraction towards the next frame.
    public func frame(at t: Double) -> (index: Int, fraction: Double) {
        guard timeline.frames > 0, timeline.interval > 0 else { return (0, 0) }
        let pos = (clamp(t) - timeline.start) / timeline.interval
        let i = min(max(Int(pos.rounded(.down)), 0), timeline.frames - 1)
        let frac = i >= timeline.frames - 1 ? 0 : pos - Double(i)
        return (i, min(max(frac, 0), 1))
    }

    public func hero(_ playerIndex: Int, at t: Double) -> HeroState {
        let p = timeline.players[playerIndex]
        let (i, f) = frame(at: t)
        func v(_ a: [Int32]) -> Int { i < a.count ? Int(a[i]) : 0 }
        var x = Double(v(p.x)), y = Double(v(p.y))
        if f > 0, i + 1 < p.x.count, i + 1 < p.y.count {
            let nx = Double(p.x[i + 1]), ny = Double(p.y[i + 1])
            let dist = ((nx - x) * (nx - x) + (ny - y) * (ny - y)).squareRoot()
            if dist < Self.teleportDistance {
                x += (nx - x) * f
                y += (ny - y) * f
            }
        }
        return HeroState(
            x: x, y: y, hp: v(p.hp), maxHp: v(p.maxHp), mana: v(p.mana), maxMana: v(p.maxMana),
            level: v(p.level), alive: v(p.alive) == 1, netWorth: v(p.netWorth), gold: v(p.gold),
            lastHits: v(p.lastHits), denies: v(p.denies), kills: v(p.kills), deaths: v(p.deaths),
            assists: v(p.assists))
    }

    /// The hero's item slots at t (see ItemState for the order).
    public func items(_ playerIndex: Int, at t: Double) -> [String] {
        let states = timeline.players[playerIndex].items
        guard !states.isEmpty else { return [] }
        // Last state with state.t <= t.
        var lo = 0, hi = states.count - 1, best = -1
        while lo <= hi {
            let mid = (lo + hi) / 2
            if states[mid].t <= t { best = mid; lo = mid + 1 } else { hi = mid - 1 }
        }
        return best >= 0 ? states[best].slots : []
    }

    /// The hero's visible abilities at t.
    public func abilities(_ playerIndex: Int, at t: Double) -> [AbilitySlot] {
        let states = timeline.players[playerIndex].abilities
        var lo = 0, hi = states.count - 1, best = -1
        while lo <= hi {
            let mid = (lo + hi) / 2
            if states[mid].t <= t { best = mid; lo = mid + 1 } else { hi = mid - 1 }
        }
        return best >= 0 ? states[best].slots : []
    }

    /// The last `limit` chat lines at or before t, oldest first.
    public func chat(at t: Double, limit: Int) -> [ChatLine] {
        let all = timeline.chat
        var end = all.count
        while end > 0, all[end - 1].t > t { end -= 1 }
        return Array(all[max(0, end - limit)..<end])
    }

    /// Units at t, interpolated between unit frames when a unit keeps its order and kind.
    /// Unit frames have no ids, so units are only matched when the two frames have the same count;
    /// otherwise the earlier frame is shown as is.
    public func units(at t: Double) -> [UnitSample] {
        let frames = timeline.unitFrames
        guard !frames.isEmpty, timeline.unitInterval > 0 else { return [] }
        let pos = (clamp(t) - timeline.start) / timeline.unitInterval
        let i = min(max(Int(pos.rounded(.down)), 0), frames.count - 1)
        let f = pos - Double(i)
        let a = frames[i]
        let b = i + 1 < frames.count ? frames[i + 1] : a
        let stride = max(timeline.unitStride, 5)
        let lerp = a.count == b.count && f > 0
        var out: [UnitSample] = []
        out.reserveCapacity(a.count / stride)
        var k = 0
        while k + 4 < a.count {
            var x = Double(a[k]) * 8, y = Double(a[k + 1]) * 8
            if lerp, a[k + 3] == b[k + 3], a[k + 2] == b[k + 2] {
                let nx = Double(b[k]) * 8, ny = Double(b[k + 1]) * 8
                if abs(nx - x) + abs(ny - y) < 800 {
                    x += (nx - x) * f
                    y += (ny - y) * f
                }
            }
            out.append(UnitSample(x: x, y: y, team: Int(a[k + 2]),
                                  kind: UnitKind(rawValue: a[k + 3]) ?? .summon, extra: Int(a[k + 4])))
            k += stride
        }
        return out
    }

    /// Building health at t; 0 once destroyed.
    public func buildingHP(_ index: Int, at t: Double) -> Int {
        let b = timeline.buildings[index]
        if b.death > 0 && t >= b.death { return 0 }
        let key = Int((t * 10).rounded(.down))
        var lo = 0, hi = b.hp.count - 1, best = -1
        while lo <= hi {
            let mid = (lo + hi) / 2
            if b.hp[mid].first ?? 0 <= key { best = mid; lo = mid + 1 } else { hi = mid - 1 }
        }
        if best >= 0, b.hp[best].count > 1 { return b.hp[best][1] }
        return Int(b.maxHp)
    }

    public func isBuildingAlive(_ index: Int, at t: Double) -> Bool {
        let b = timeline.buildings[index]
        return b.death == 0 || t < b.death
    }

    /// Wards standing at t.
    public func wards(at t: Double) -> [TimelineWard] {
        timeline.wards.filter { $0.start <= t && t < $0.end }
    }

    /// Casts with t in (t - window, t], oldest first.
    public func casts(at t: Double, window: Double) -> [SpellCast] {
        let all = timeline.casts
        // First cast with c.t > t - window.
        var lo = 0, hi = all.count
        let from = t - window
        while lo < hi {
            let mid = (lo + hi) / 2
            if all[mid].t <= from { lo = mid + 1 } else { hi = mid }
        }
        var out: [SpellCast] = []
        var i = lo
        while i < all.count, all[i].t <= t {
            out.append(all[i])
            i += 1
        }
        return out
    }

    /// Buffs active at t on the hero in `slot`.
    public func buffs(slot: Int, at t: Double) -> [HeroBuff] {
        timeline.buffs.filter { $0.slot == slot && $0.start <= t && t < $0.end }
    }

    /// Events in (from, to].
    public func events(from: Double, to: Double) -> [ReplayEvent] {
        timeline.events.filter { $0.t > from && $0.t <= to }
    }

    /// The most recent `limit` events at or before t, newest first, within `window` seconds.
    public func recentEvents(at t: Double, window: Double, limit: Int) -> [ReplayEvent] {
        var out: [ReplayEvent] = []
        for e in timeline.events.reversed() where e.t <= t {
            if t - e.t > window || out.count >= limit { break }
            out.append(e)
        }
        return out
    }

    public func totals(team: Int, at t: Double) -> TeamTotals {
        let (i, _) = frame(at: t)
        var k = 0, nw = 0, xp = 0
        for p in timeline.players where p.team == team {
            if i < p.kills.count { k += Int(p.kills[i]) }
            if i < p.netWorth.count { nw += Int(p.netWorth[i]) }
            if i < p.xp.count { xp += Int(p.xp[i]) }
        }
        return TeamTotals(kills: k, netWorth: nw, xp: xp)
    }

    /// Radiant net worth minus Dire net worth, sampled every `step` seconds from 0 to the end.
    public func netWorthAdvantage(step: Double = 60) -> [(t: Double, value: Int)] {
        var out: [(Double, Int)] = []
        var t = max(0, start)
        while t <= end {
            out.append((t, totals(team: 2, at: t).netWorth - totals(team: 3, at: t).netWorth))
            t += step
        }
        return out
    }
}
