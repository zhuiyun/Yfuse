// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "YfuseIOS",
    platforms: [
        .iOS(.v16),
        .macOS(.v13),
    ],
    products: [
        .library(name: "YfuseIOSCore", targets: ["YfuseIOSCore"]),
    ],
    targets: [
        .target(
            name: "YfuseIOSCore",
            path: "Sources/YfuseIOSCore"
        ),
        .testTarget(
            name: "YfuseIOSCoreTests",
            dependencies: ["YfuseIOSCore"],
            path: "Tests/YfuseIOSCoreTests"
        ),
    ]
)
