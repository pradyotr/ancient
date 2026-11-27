// swift-tools-version:5.9
import PackageDescription

// Pure Foundation code shared by the app: the replay timeline model, playback math and formatting.
// It must build on Linux (CI runs `swift test` on ubuntu), so no SwiftUI/UIKit/SpriteKit here.
let package = Package(
    name: "AncientCore",
    platforms: [.iOS(.v17), .macOS(.v13)],
    products: [
        .library(name: "AncientCore", targets: ["AncientCore"]),
    ],
    targets: [
        .target(name: "AncientCore"),
        .testTarget(name: "AncientCoreTests", dependencies: ["AncientCore"]),
    ]
)
