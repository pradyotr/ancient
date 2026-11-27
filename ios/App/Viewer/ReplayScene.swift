import AncientCore
import SpriteKit
import UIKit

/// The full Dota map in 2D. Scene coordinates are Dota world units (+y is north), so the camera
/// scale is "world units per screen point". Markers (heroes, creeps, buildings) are rescaled every
/// frame so they keep the same size on screen at any zoom, like icons on a map app.
final class ReplayScene: SKScene {
    private weak var controller: ReplayController?
    private let geometry = MapGeometry.current

    private let cam = SKCameraNode()
    private let mapNode = SKSpriteNode()
    private let wardLayer = SKNode()
    private let buildingLayer = SKNode()
    private let unitLayer = SKNode()
    private let spellAreaLayer = SKNode()
    private let heroLayer = SKNode()
    private let effectLayer = SKNode()
    private lazy var spells = SpellRenderer(areaLayer: spellAreaLayer, topLayer: effectLayer)
    /// Player slot -> index in timeline.players.
    private var indexBySlot: [Int: Int] = [:]

    private var heroNodes: [HeroMarker] = []
    private var buildingNodes: [BuildingMarker] = []
    private var unitPool: [SKSpriteNode] = []
    private var wardPool: [(dot: SKSpriteNode, vision: SKSpriteNode)] = []
    private var killPool: [SKLabelNode] = []

    private var lastUpdate: TimeInterval?
    private var fitScale: CGFloat = 40
    private let minScale: CGFloat = 1.2
    private var pinchStartScale: CGFloat = 1
    private var didInitialFit = false

    static let dot = ReplayScene.circleTexture(size: 32)
    static let square = ReplayScene.squareTexture(size: 32)

    init(controller: ReplayController, size: CGSize) {
        self.controller = controller
        super.init(size: size)
        scaleMode = .resizeFill
        backgroundColor = UIColor(red: 0.05, green: 0.05, blue: 0.07, alpha: 1)
        anchorPoint = CGPoint(x: 0.5, y: 0.5)
        build()
    }

    required init?(coder: NSCoder) { fatalError("not used") }

    // MARK: Setup

    private func build() {
        addChild(cam)
        camera = cam

        if let path = Bundle.main.path(forResource: "dota_map", ofType: "jpg"),
           let img = UIImage(contentsOfFile: path) {
            mapNode.texture = SKTexture(image: img)
        }
        mapNode.position = CGPoint(x: geometry.centerX, y: geometry.centerY)
        mapNode.size = CGSize(width: geometry.width, height: geometry.height)
        mapNode.zPosition = 0
        mapNode.texture?.filteringMode = .linear
        addChild(mapNode)

        for (layer, z) in [(wardLayer, 1.0), (buildingLayer, 2.0), (unitLayer, 3.0), (spellAreaLayer, 4.0), (heroLayer, 5.0), (effectLayer, 6.0)] {
            layer.zPosition = CGFloat(z)
            addChild(layer)
        }

        guard let controller else { return }
        for b in controller.timeline.buildings {
            let m = BuildingMarker(building: b)
            m.position = CGPoint(x: Double(b.x), y: Double(b.y))
            buildingLayer.addChild(m)
            buildingNodes.append(m)
        }
        for (i, p) in controller.timeline.players.enumerated() {
            let m = HeroMarker(player: p, index: i)
            heroLayer.addChild(m)
            heroNodes.append(m)
            indexBySlot[p.slot] = i
            Task { await m.loadPortrait() }
        }
        cam.position = CGPoint(x: geometry.centerX, y: geometry.centerY)
    }

    override func didMove(to view: SKView) {
        view.isMultipleTouchEnabled = true
        let pan = UIPanGestureRecognizer(target: self, action: #selector(handlePan(_:)))
        pan.maximumNumberOfTouches = 2
        let pinch = UIPinchGestureRecognizer(target: self, action: #selector(handlePinch(_:)))
        let doubleTap = UITapGestureRecognizer(target: self, action: #selector(handleDoubleTap(_:)))
        doubleTap.numberOfTapsRequired = 2
        let tap = UITapGestureRecognizer(target: self, action: #selector(handleTap(_:)))
        tap.require(toFail: doubleTap)
        for g in [pan, pinch, doubleTap, tap] as [UIGestureRecognizer] {
            g.delegate = GestureDelegate.shared
            view.addGestureRecognizer(g)
        }
        fitIfNeeded()
    }

    override func didChangeSize(_ oldSize: CGSize) {
        super.didChangeSize(oldSize)
        fitIfNeeded()
    }

    private func fitIfNeeded() {
        guard size.width > 10, size.height > 10 else { return }
        fitScale = max(CGFloat(geometry.width) / size.width, CGFloat(geometry.height) / size.height)
        if !didInitialFit {
            didInitialFit = true
            cam.setScale(fitScale)
        } else {
            cam.setScale(min(cam.xScale, fitScale * 1.3))
        }
    }

    // MARK: Gestures

    @objc private func handlePan(_ g: UIPanGestureRecognizer) {
        guard let view = g.view else { return }
        let t = g.translation(in: view)
        cam.position.x -= t.x * cam.xScale
        cam.position.y += t.y * cam.yScale
        g.setTranslation(.zero, in: view)
        if g.state == .began, controller?.following == true { controller?.following = false }
        clampCamera()
    }

    @objc private func handlePinch(_ g: UIPinchGestureRecognizer) {
        guard let view = g.view else { return }
        if g.state == .began { pinchStartScale = cam.xScale }
        let loc = g.location(in: view)
        let before = convertPoint(fromView: loc)
        let s = min(max(pinchStartScale / g.scale, minScale), fitScale * 1.3)
        cam.setScale(s)
        // Keep the point under the fingers where it was, unless following a hero.
        if controller?.following != true {
            let after = convertPoint(fromView: loc)
            cam.position.x += before.x - after.x
            cam.position.y += before.y - after.y
        }
        clampCamera()
    }

    @objc private func handleDoubleTap(_ g: UITapGestureRecognizer) {
        guard let view = g.view else { return }
        let p = convertPoint(fromView: g.location(in: view))
        let target = cam.xScale > fitScale * 0.6 ? max(fitScale / 4, minScale) : fitScale
        let move = SKAction.group([
            SKAction.scale(to: target, duration: 0.25),
            SKAction.move(to: target == fitScale ? CGPoint(x: geometry.centerX, y: geometry.centerY) : p, duration: 0.25),
        ])
        move.timingMode = .easeInEaseOut
        cam.run(move)
    }

    @objc private func handleTap(_ g: UITapGestureRecognizer) {
        guard let view = g.view, let controller else { return }
        let p = convertPoint(fromView: g.location(in: view))
        let radius = 28 * cam.xScale
        var best: (Int, CGFloat)?
        for (i, m) in heroNodes.enumerated() where !m.isHidden {
            let d = hypot(m.position.x - p.x, m.position.y - p.y)
            if d < radius && d < (best?.1 ?? .infinity) { best = (i, d) }
        }
        if let best {
            controller.select(best.0)
        }
    }

    private func clampCamera() {
        let halfW = size.width * cam.xScale / 2, halfH = size.height * cam.yScale / 2
        let minX = CGFloat(geometry.minX) + min(halfW, CGFloat(geometry.width) / 2)
        let maxX = CGFloat(geometry.maxX) - min(halfW, CGFloat(geometry.width) / 2)
        let minY = CGFloat(geometry.minY) + min(halfH, CGFloat(geometry.height) / 2)
        let maxY = CGFloat(geometry.maxY) - min(halfH, CGFloat(geometry.height) / 2)
        cam.position.x = minX <= maxX ? min(max(cam.position.x, minX), maxX) : CGFloat(geometry.centerX)
        cam.position.y = minY <= maxY ? min(max(cam.position.y, minY), maxY) : CGFloat(geometry.centerY)
    }

    // MARK: Frame update

    override func update(_ currentTime: TimeInterval) {
        guard let controller else { return }
        let dt = lastUpdate.map { min(currentTime - $0, 0.1) } ?? 0
        lastUpdate = currentTime
        controller.advance(by: dt)
        let t = controller.time
        let pb = controller.playback
        // Markers are drawn in screen points; 1 marker unit = 1 point at any zoom.
        let ms = cam.xScale

        // Heroes.
        for (i, m) in heroNodes.enumerated() {
            let h = pb.hero(i, at: t)
            m.isHidden = !h.alive
            m.position = CGPoint(x: h.x, y: h.y)
            m.setScale(ms)
            m.update(hp: h.hpFraction, mana: h.manaFraction, level: h.level,
                     selected: controller.selected == i)
            m.updateBuffs(controller.showSpells ? pb.buffs(slot: controller.timeline.players[i].slot, at: t) : [])
        }

        // Camera: jump requests and follow mode.
        if let target = controller.pendingCameraTarget {
            controller.pendingCameraTarget = nil
            cam.removeAllActions()
            if cam.xScale > fitScale * 0.5 { cam.setScale(max(fitScale / 3, minScale)) }
            cam.position = target
        } else if controller.following, let sel = controller.selected, sel < heroNodes.count, !heroNodes[sel].isHidden {
            let p = heroNodes[sel].position
            cam.position.x += (p.x - cam.position.x) * 0.2
            cam.position.y += (p.y - cam.position.y) * 0.2
        }
        clampCamera()

        // Buildings.
        for (i, m) in buildingNodes.enumerated() {
            let alive = pb.isBuildingAlive(i, at: t)
            let hp = pb.buildingHP(i, at: t)
            m.setScale(ms)
            m.update(alive: alive, hpFraction: m.maxHP > 0 ? CGFloat(hp) / CGFloat(m.maxHP) : 1)
        }

        // Creeps, neutrals, couriers, Roshan, illusions, runes.
        let units = controller.showCreeps ? pb.units(at: t) : pb.units(at: t).filter { $0.kind == .roshan || $0.kind == .tormentor || $0.kind == .courier || $0.kind == .rune }
        ensurePool(&unitPool, count: units.count, layer: unitLayer, texture: Self.dot)
        for (k, u) in units.enumerated() {
            let s = unitPool[k]
            s.isHidden = false
            s.position = CGPoint(x: u.x, y: u.y)
            let (size, color) = Self.style(for: u)
            s.size = CGSize(width: size * ms, height: size * ms)
            s.color = color
        }
        for k in units.count..<unitPool.count { unitPool[k].isHidden = true }

        // Wards with their vision radius (real world size, not screen size).
        let wards = controller.showWards ? pb.wards(at: t) : []
        while wardPool.count < wards.count {
            let vision = SKSpriteNode(texture: Self.dot)
            vision.colorBlendFactor = 1
            vision.alpha = 0.18
            let dot = SKSpriteNode(texture: Self.dot)
            dot.colorBlendFactor = 1
            wardLayer.addChild(vision)
            wardLayer.addChild(dot)
            wardPool.append((dot, vision))
        }
        for (k, w) in wards.enumerated() {
            let (dot, vision) = wardPool[k]
            let p = CGPoint(x: Double(w.x), y: Double(w.y))
            let observer = w.type == "observer"
            let color: UIColor = observer ? UIColor(red: 1, green: 0.85, blue: 0.2, alpha: 1)
                                           : UIColor(red: 0.3, green: 0.6, blue: 1, alpha: 1)
            dot.isHidden = false
            dot.position = p
            dot.color = color
            dot.size = CGSize(width: 9 * ms, height: 9 * ms)
            vision.isHidden = false
            vision.position = p
            vision.color = w.team == 2 ? UIColor.green : UIColor.red
            let r: CGFloat = observer ? 1600 : 1000
            vision.size = CGSize(width: r * 2, height: r * 2)
        }
        for k in wards.count..<wardPool.count {
            wardPool[k].dot.isHidden = true
            wardPool[k].vision.isHidden = true
        }

        // Spell casts. They stay up for a few game seconds, longer at high speed so they can be seen.
        let life = min(max(2, controller.speed * 0.75), 8)
        let casts = controller.showSpells ? pb.casts(at: t, window: life) : []
        spells.update(casts: casts, t: t, life: life, ms: ms, hero: { [heroNodes, indexBySlot] slot in
            guard let i = indexBySlot[slot], i < heroNodes.count, !heroNodes[i].isHidden else { return nil }
            return heroNodes[i].position
        }, team: { [controller] slot in
            controller.playerIndex(slot: slot).map { controller.timeline.players[$0].team } ?? 0
        })

        // Kill markers for the last few seconds.
        let kills = pb.recentEvents(at: t, window: 6, limit: 12).filter { $0.type == "kill" && ($0.x ?? 0) != 0 }
        while killPool.count < kills.count {
            let l = SKLabelNode(text: "✕")
            l.fontName = "HelveticaNeue-Bold"
            l.fontSize = 22
            l.verticalAlignmentMode = .center
            l.fontColor = .white
            effectLayer.addChild(l)
            killPool.append(l)
        }
        for (k, e) in kills.enumerated() {
            let l = killPool[k]
            l.isHidden = false
            l.position = CGPoint(x: Double(e.x ?? 0), y: Double(e.y ?? 0))
            l.setScale(ms)
            let victimRadiant = controller.playerIndex(slot: e.victim).map { controller.timeline.players[$0].isRadiant } ?? true
            l.fontColor = victimRadiant ? UIColor(red: 1, green: 0.35, blue: 0.3, alpha: 1) : UIColor(red: 0.5, green: 1, blue: 0.5, alpha: 1)
            l.alpha = CGFloat(max(0, 1 - (t - e.t) / 6))
        }
        for k in kills.count..<killPool.count { killPool[k].isHidden = true }
    }

    private func ensurePool(_ pool: inout [SKSpriteNode], count: Int, layer: SKNode, texture: SKTexture) {
        while pool.count < count {
            let s = SKSpriteNode(texture: texture)
            s.colorBlendFactor = 1
            layer.addChild(s)
            pool.append(s)
        }
    }

    private static let radiantCreep = UIColor(red: 0.45, green: 0.85, blue: 0.45, alpha: 1)
    private static let direCreep = UIColor(red: 0.95, green: 0.40, blue: 0.35, alpha: 1)

    static func style(for u: UnitSample) -> (CGFloat, UIColor) {
        switch u.kind {
        case .lane: return (6, u.team == 2 ? radiantCreep : direCreep)
        case .siege: return (8, u.team == 2 ? radiantCreep : direCreep)
        case .neutral: return (6, UIColor(white: 0.85, alpha: 0.9))
        case .courier: return (9, u.team == 2 ? UIColor.green : UIColor.orange)
        case .roshan: return (16, UIColor(red: 0.75, green: 0.45, blue: 1, alpha: 1))
        case .tormentor: return (14, UIColor(red: 0.3, green: 0.8, blue: 1, alpha: 1))
        case .illusion: return (11, u.team == 2 ? radiantCreep.withAlphaComponent(0.6) : direCreep.withAlphaComponent(0.6))
        case .summon: return (7, u.team == 2 ? UIColor.cyan : UIColor.magenta)
        case .rune: return (9, UIColor(red: 1, green: 0.85, blue: 0.3, alpha: 1))
        }
    }

    // MARK: Textures

    static func circleTexture(size: CGFloat) -> SKTexture {
        let img = UIGraphicsImageRenderer(size: CGSize(width: size, height: size)).image { ctx in
            UIColor.white.setFill()
            ctx.cgContext.fillEllipse(in: CGRect(x: 1, y: 1, width: size - 2, height: size - 2))
        }
        return SKTexture(image: img)
    }

    static func squareTexture(size: CGFloat) -> SKTexture {
        let img = UIGraphicsImageRenderer(size: CGSize(width: size, height: size)).image { _ in
            UIColor.white.setFill()
            UIBezierPath(roundedRect: CGRect(x: 1, y: 1, width: size - 2, height: size - 2), cornerRadius: size * 0.2).fill()
        }
        return SKTexture(image: img)
    }
}

/// Lets pan and pinch run together.
private final class GestureDelegate: NSObject, UIGestureRecognizerDelegate {
    static let shared = GestureDelegate()
    func gestureRecognizer(_ g: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool {
        (g is UIPanGestureRecognizer || g is UIPinchGestureRecognizer)
            && (other is UIPanGestureRecognizer || other is UIPinchGestureRecognizer)
    }
}

/// A hero: round portrait with a team ring, HP and mana bars and the level.
final class HeroMarker: SKNode {
    let index: Int
    private let heroID: Int
    private let radiant: Bool
    private let portrait = SKSpriteNode(color: .darkGray, size: CGSize(width: 26, height: 26))
    private let ring: SKShapeNode
    private let selection: SKShapeNode
    private let hpBack = SKSpriteNode(color: UIColor(white: 0, alpha: 0.7), size: CGSize(width: 30, height: 4))
    private let hpBar = SKSpriteNode(color: .green, size: CGSize(width: 30, height: 4))
    private let manaBar = SKSpriteNode(color: UIColor(red: 0.3, green: 0.5, blue: 1, alpha: 1), size: CGSize(width: 30, height: 2))
    private let levelLabel = SKLabelNode(fontNamed: "HelveticaNeue-Bold")
    private var lastLevel = -1
    /// Ring shown while the hero has a barrier, spell immunity or another protective buff.
    private let shield = SKShapeNode(circleOfRadius: 17)
    private let buffIcons: [SKSpriteNode] = (0..<3).map { _ in SKSpriteNode(color: .clear, size: CGSize(width: 12, height: 12)) }
    private var buffNames: [String] = []

    init(player: TimelinePlayer, index: Int) {
        self.index = index
        heroID = player.heroId
        radiant = player.isRadiant
        ring = SKShapeNode(circleOfRadius: 14)
        selection = SKShapeNode(circleOfRadius: 19)
        super.init()
        zPosition = 5

        ring.strokeColor = radiant ? UIColor(red: 0.4, green: 0.9, blue: 0.45, alpha: 1) : UIColor(red: 0.95, green: 0.35, blue: 0.3, alpha: 1)
        ring.lineWidth = 2.5
        ring.fillColor = UIColor(white: 0.1, alpha: 1)
        addChild(ring)
        // Health bars in team colour, so the side is clear at a glance.
        hpBar.color = radiant ? UIColor(red: 0.3, green: 0.85, blue: 0.3, alpha: 1) : UIColor(red: 0.92, green: 0.22, blue: 0.2, alpha: 1)
        portrait.zPosition = 1
        addChild(portrait)
        selection.strokeColor = .white
        selection.lineWidth = 2
        selection.isHidden = true
        addChild(selection)

        for (bar, y) in [(hpBack, 20.0), (hpBar, 20.0), (manaBar, 16.5)] {
            bar.anchorPoint = CGPoint(x: 0, y: 0.5)
            bar.position = CGPoint(x: -15, y: y)
            bar.zPosition = 2
            addChild(bar)
        }
        hpBack.size = CGSize(width: 30, height: 7.5)
        hpBack.position = CGPoint(x: -15, y: 19)

        levelLabel.fontSize = 9
        levelLabel.fontColor = .white
        levelLabel.verticalAlignmentMode = .center
        levelLabel.horizontalAlignmentMode = .center
        levelLabel.position = CGPoint(x: 13, y: -12)
        levelLabel.zPosition = 3
        addChild(levelLabel)

        shield.lineWidth = 3
        shield.fillColor = .clear
        shield.glowWidth = 2
        shield.zPosition = 1.5
        shield.isHidden = true
        addChild(shield)
        for (k, icon) in buffIcons.enumerated() {
            // Stacked down the left side of the portrait.
            icon.position = CGPoint(x: -23, y: 8 - CGFloat(k) * 13)
            icon.zPosition = 3
            icon.isHidden = true
            addChild(icon)
        }
    }

    required init?(coder: NSCoder) { fatalError("not used") }

    func update(hp: Double, mana: Double, level: Int, selected: Bool) {
        hpBar.xScale = CGFloat(hp)
        manaBar.xScale = CGFloat(mana)
        if level != lastLevel {
            lastLevel = level
            levelLabel.text = "\(level)"
        }
        selection.isHidden = !selected
        zPosition = selected ? 6 : 5
    }

    static let barrierColor = UIColor(red: 0.45, green: 0.85, blue: 1, alpha: 1)
    static let immuneColor = UIColor(red: 1, green: 0.8, blue: 0.25, alpha: 1)
    static let saveColor = UIColor(red: 1, green: 0.65, blue: 0.95, alpha: 1)

    /// Shows the hero's active buffs: a coloured ring and up to three small icons.
    func updateBuffs(_ buffs: [HeroBuff]) {
        shield.isHidden = buffs.isEmpty
        if buffs.isEmpty {
            if !buffNames.isEmpty {
                buffNames = []
                for icon in buffIcons { icon.isHidden = true }
            }
            return
        }
        // Spell immunity wins, then barriers.
        if buffs.contains(where: { $0.kind == "immune" }) {
            shield.strokeColor = Self.immuneColor
        } else if buffs.contains(where: { $0.kind == "barrier" }) {
            shield.strokeColor = Self.barrierColor
        } else {
            shield.strokeColor = Self.saveColor
        }
        var names: [String] = []
        for b in buffs where !names.contains(b.icon) { names.append(b.icon) }
        let changed = names != buffNames
        buffNames = names
        for (k, icon) in buffIcons.enumerated() {
            guard k < names.count else {
                icon.isHidden = true
                continue
            }
            icon.isHidden = false
            // Set the texture once it has loaded; until then a coloured square stands in.
            if changed || icon.texture == nil {
                if let tex = SpellIcons.shared.texture(names[k]) {
                    icon.texture = tex
                    icon.color = .white
                    icon.colorBlendFactor = 0
                } else {
                    icon.texture = nil
                    icon.color = shield.strokeColor
                }
            }
        }
    }

    /// Downloads the hero portrait and crops it to a circle.
    @MainActor
    func loadPortrait() async {
        guard let url = GameData.shared.heroImageURL(heroID),
              let (data, _) = try? await URLSession.shared.data(from: url),
              let img = UIImage(data: data) else { return }
        let side: CGFloat = 64
        let circle = UIGraphicsImageRenderer(size: CGSize(width: side, height: side)).image { _ in
            UIBezierPath(ovalIn: CGRect(x: 0, y: 0, width: side, height: side)).addClip()
            // Portraits are 16:9; fill the circle with the centre of the face.
            let h = side * 1.15
            let w = h * img.size.width / max(img.size.height, 1)
            img.draw(in: CGRect(x: (side - w) / 2, y: (side - h) / 2 + 2, width: w, height: h))
        }
        portrait.texture = SKTexture(image: circle)
        portrait.color = .white
        portrait.colorBlendFactor = 0
    }
}

/// A tower, barracks, Ancient, fountain or outpost.
final class BuildingMarker: SKNode {
    let maxHP: Int32
    private let body: SKSpriteNode
    private let hpBar = SKSpriteNode(color: .green, size: CGSize(width: 14, height: 2.5))
    private let teamColor: UIColor
    private var wasAlive = true

    init(building: TimelineBuilding) {
        maxHP = building.maxHp
        let radiant = building.team == 2
        teamColor = radiant ? UIColor(red: 0.35, green: 0.85, blue: 0.4, alpha: 1) : UIColor(red: 0.95, green: 0.35, blue: 0.3, alpha: 1)
        let size: CGFloat
        switch building.type {
        case "fort": size = 20
        case "fountain": size = 14
        case "barracks": size = 9
        case "outpost": size = 10
        default: size = 12
        }
        body = SKSpriteNode(texture: ReplayScene.square, size: CGSize(width: size, height: size))
        super.init()
        body.colorBlendFactor = 1
        body.color = building.type == "outpost" ? UIColor(white: 0.8, alpha: 1) : teamColor
        addChild(body)
        if building.type != "fountain" && building.type != "outpost" {
            hpBar.anchorPoint = CGPoint(x: 0, y: 0.5)
            hpBar.position = CGPoint(x: -7, y: -size / 2 - 3)
            addChild(hpBar)
        } else {
            hpBar.isHidden = true
        }
    }

    required init?(coder: NSCoder) { fatalError("not used") }

    func update(alive: Bool, hpFraction: CGFloat) {
        if alive != wasAlive {
            wasAlive = alive
            body.alpha = alive ? 1 : 0.25
            body.color = alive ? teamColor : UIColor(white: 0.4, alpha: 1)
            if !alive { hpBar.alpha = 0 } else { hpBar.alpha = 1 }
        }
        if alive { hpBar.xScale = max(0, min(1, hpFraction)) }
    }
}
