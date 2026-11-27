import AncientCore
import SpriteKit
import UIKit

/// Ability and item icons as SpriteKit textures, downloaded once and kept in memory.
/// Used from the main thread only: SpriteKit calls update(_:) there and downloads hop back to main.
final class SpellIcons {
    static let shared = SpellIcons()

    private var textures: [String: SKTexture] = [:]
    /// Names being downloaded, or that failed (so they aren't retried every frame).
    private var requested: Set<String> = []

    /// The icon if it has loaded; otherwise starts loading it and returns nil.
    func texture(_ name: String) -> SKTexture? {
        if let t = textures[name] { return t }
        load(name)
        return nil
    }

    static func url(_ name: String) -> URL? {
        let base = "https://cdn.cloudflare.steamstatic.com/apps/dota2/images/dota_react/"
        if name.hasPrefix("item_") {
            return URL(string: base + "items/" + String(name.dropFirst(5)) + ".png")
        }
        return URL(string: base + "abilities/" + name + ".png")
    }

    private func load(_ name: String) {
        guard !requested.contains(name), let url = Self.url(name) else { return }
        requested.insert(name)
        URLSession.shared.dataTask(with: url) { data, _, _ in
            guard let data, let img = UIImage(data: data) else { return }
            let rounded = Self.rounded(img)
            DispatchQueue.main.async {
                SpellIcons.shared.textures[name] = SKTexture(image: rounded)
            }
        }.resume()
    }

    /// Crops to a square (item icons are wider than tall) with rounded corners.
    private static func rounded(_ img: UIImage) -> UIImage {
        let side: CGFloat = 64
        return UIGraphicsImageRenderer(size: CGSize(width: side, height: side)).image { _ in
            UIBezierPath(roundedRect: CGRect(x: 0, y: 0, width: side, height: side), cornerRadius: 10).addClip()
            let w = img.size.width, h = img.size.height
            let scale = side / max(min(w, h), 1)
            let dw = w * scale, dh = h * scale
            img.draw(in: CGRect(x: (side - dw) / 2, y: (side - dh) / 2, width: dw, height: dh))
        }
    }
}

/// Draws recent ability and item casts on the map:
/// - unit-targeted: a line from the caster and the icon on the target;
/// - point and no-target spells with an area: the area as a circle with the icon in the centre;
/// - other point spells (Blink, Mars' spear ...): a line to the point and the icon there;
/// - vector-targeted: the icon moving along the vector;
/// - no-target spells without an area: the icon pops up above the caster.
final class SpellRenderer {
    private let areaLayer: SKNode
    private let topLayer: SKNode
    private var areas: [SKSpriteNode] = []
    private var lines: [SKSpriteNode] = []
    private var icons: [SpellIconNode] = []

    static let radiant = UIColor(red: 0.40, green: 0.90, blue: 0.45, alpha: 1)
    static let dire = UIColor(red: 0.95, green: 0.32, blue: 0.28, alpha: 1)
    static let areaTexture = SpellRenderer.makeAreaTexture()
    static let pixel = SpellRenderer.makePixel()

    /// - Parameters:
    ///   - areaLayer: below the heroes, for spell areas.
    ///   - topLayer: above the heroes, for lines and icons.
    init(areaLayer: SKNode, topLayer: SKNode) {
        self.areaLayer = areaLayer
        self.topLayer = topLayer
    }

    /// - Parameters:
    ///   - life: how long (game seconds) a cast stays on the map.
    ///   - ms: world units per screen point, to keep icons and lines the same size on screen.
    ///   - hero: current position of the hero in a slot, nil if dead or unknown.
    ///   - team: team of the player in a slot.
    func update(casts: [SpellCast], t: Double, life: Double, ms: CGFloat,
                hero: (Int) -> CGPoint?, team: (Int) -> Int) {
        var nArea = 0, nLine = 0, nIcon = 0
        // No-target icons above the same hero are placed side by side.
        var popups: [Int: Int] = [:]

        for c in casts {
            let age = max(0, t - c.t)
            let p = min(1, age / max(life, 0.1))
            let fade = CGFloat(1 - p * p * p)
            let color = team(c.caster) == 2 ? Self.radiant : Self.dire
            let casterPos = hero(c.caster) ?? CGPoint(x: Double(c.x), y: Double(c.y))
            let point = CGPoint(x: Double(c.x), y: Double(c.y))

            func line(_ a: CGPoint, _ b: CGPoint, alpha: CGFloat) {
                let len = hypot(b.x - a.x, b.y - a.y)
                guard len > 1 else { return }
                let s = sprite(&lines, &nLine, layer: topLayer, texture: Self.pixel)
                s.anchorPoint = CGPoint(x: 0, y: 0.5)
                s.position = a
                s.size = CGSize(width: len, height: 2 * ms)
                s.zRotation = atan2(b.y - a.y, b.x - a.x)
                s.color = color
                s.alpha = alpha * fade
            }
            func area(_ center: CGPoint) {
                let s = sprite(&areas, &nArea, layer: areaLayer, texture: Self.areaTexture)
                s.position = center
                let d = CGFloat(c.radius * 2)
                s.size = CGSize(width: d, height: d)
                s.color = color
                s.alpha = 0.85 * fade
            }
            func icon(_ at: CGPoint, size: CGFloat = 22) {
                if nIcon == icons.count {
                    let n = SpellIconNode()
                    topLayer.addChild(n)
                    icons.append(n)
                }
                let n = icons[nIcon]
                nIcon += 1
                n.isHidden = false
                n.position = at
                n.setScale(ms * size / 22)
                n.alpha = fade
                n.show(name: c.name, color: color)
            }
            func popup() {
                let k = popups[c.caster, default: 0]
                popups[c.caster] = k + 1
                let rise = CGFloat(min(age, 0.6) / 0.6) * 6
                icon(CGPoint(x: casterPos.x + CGFloat(k) * 24 * ms, y: casterPos.y + (38 + rise) * ms), size: 20)
            }

            switch c.kind {
            case .unit:
                let target = c.target >= 0 ? (hero(c.target) ?? point) : point
                if c.target == c.caster {
                    popup()
                } else {
                    line(casterPos, target, alpha: 0.8)
                    // On the target, offset a little so the hero's portrait stays visible.
                    icon(CGPoint(x: target.x + 12 * ms, y: target.y + 12 * ms))
                }
            case .point:
                line(casterPos, point, alpha: 0.45)
                if c.radius > 0 { area(point) }
                icon(point)
            case .vector:
                let end = CGPoint(x: Double(c.x2), y: Double(c.y2))
                line(point, end, alpha: 0.5)
                let f = CGFloat(min(1, age / max(life * 0.7, 0.1)))
                icon(CGPoint(x: point.x + (end.x - point.x) * f, y: point.y + (end.y - point.y) * f))
            case .noTarget:
                if c.radius > 0 {
                    area(point)
                    icon(point)
                } else {
                    popup()
                }
            }
        }
        for k in nArea..<areas.count { areas[k].isHidden = true }
        for k in nLine..<lines.count { lines[k].isHidden = true }
        for k in nIcon..<icons.count { icons[k].isHidden = true }
    }

    private func sprite(_ pool: inout [SKSpriteNode], _ n: inout Int, layer: SKNode, texture: SKTexture) -> SKSpriteNode {
        if n == pool.count {
            let s = SKSpriteNode(texture: texture)
            s.colorBlendFactor = 1
            layer.addChild(s)
            pool.append(s)
        }
        let s = pool[n]
        n += 1
        s.isHidden = false
        return s
    }

    /// A filled disc with a solid rim, tinted per team.
    private static func makeAreaTexture() -> SKTexture {
        let size: CGFloat = 256
        let img = UIGraphicsImageRenderer(size: CGSize(width: size, height: size)).image { ctx in
            let rect = CGRect(x: 4, y: 4, width: size - 8, height: size - 8)
            UIColor(white: 1, alpha: 0.22).setFill()
            ctx.cgContext.fillEllipse(in: rect)
            UIColor.white.setStroke()
            ctx.cgContext.setLineWidth(5)
            ctx.cgContext.strokeEllipse(in: rect)
        }
        return SKTexture(image: img)
    }

    private static func makePixel() -> SKTexture {
        let img = UIGraphicsImageRenderer(size: CGSize(width: 4, height: 4)).image { ctx in
            UIColor.white.setFill()
            ctx.fill(CGRect(x: 0, y: 0, width: 4, height: 4))
        }
        return SKTexture(image: img)
    }
}

/// An ability or item icon with a team-coloured frame. 22 points wide at scale 1.
final class SpellIconNode: SKNode {
    private let frameNode = SKSpriteNode(texture: ReplayScene.square, size: CGSize(width: 22, height: 22))
    private let image = SKSpriteNode(color: UIColor(white: 0.15, alpha: 1), size: CGSize(width: 19, height: 19))
    private var iconName: String?

    override init() {
        super.init()
        frameNode.colorBlendFactor = 1
        addChild(frameNode)
        image.zPosition = 1
        addChild(image)
    }

    required init?(coder: NSCoder) { fatalError("not used") }

    func show(name: String, color: UIColor) {
        frameNode.color = color
        if iconName != name || image.texture == nil {
            iconName = name
            if let tex = SpellIcons.shared.texture(name) {
                image.texture = tex
                image.color = .white
                image.colorBlendFactor = 0
            } else {
                image.texture = nil
                image.color = UIColor(white: 0.15, alpha: 1)
            }
        }
    }
}
