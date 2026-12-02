// swift-tools-version: 5.9
import PackageDescription

// Protocolo e testes independentes. Não inclui OpenPGP, Tor ou o app SwiftUI.
let package = Package(
    name: "PrivmsgCore",
    platforms: [.iOS(.v16)],
    products: [.library(name: "PrivmsgCore", targets: ["PrivmsgCore"])],
    targets: [
        .target(name: "PrivmsgCore", path: "Sources/PrivmsgCore"),
        .testTarget(name: "PrivmsgCoreTests", dependencies: ["PrivmsgCore"], path: "Tests/PrivmsgCoreTests")
    ]
)
