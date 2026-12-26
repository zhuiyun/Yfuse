// Export the Android launcher's original 水火既济 master, with macOS icon margins.
import AppKit

let source = URL(fileURLWithPath: CommandLine.arguments[1])
let output = URL(fileURLWithPath: CommandLine.arguments[2], isDirectory: true)
let iconset = output.appendingPathComponent("Yfuse.iconset", isDirectory: true)
let assets = output.appendingPathComponent("assets", isDirectory: true)
for directory in [iconset, assets] {
    try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
}
guard let artwork = NSImage(contentsOf: source) else { fatalError("Cannot load Yfuse SVG") }

func render(_ pixels: Int, inset: Bool) -> Data {
    let bitmap = NSBitmapImageRep(bitmapDataPlanes: nil, pixelsWide: pixels, pixelsHigh: pixels,
        bitsPerSample: 8, samplesPerPixel: 4, hasAlpha: true, isPlanar: false,
        colorSpaceName: .deviceRGB, bytesPerRow: 0, bitsPerPixel: 0)!
    let context = NSGraphicsContext(bitmapImageRep: bitmap)!
    NSGraphicsContext.saveGraphicsState()
    defer { NSGraphicsContext.restoreGraphicsState() }
    NSGraphicsContext.current = context
    context.imageInterpolation = .high
    let side = CGFloat(pixels)
    let canvas = NSRect(x: 0, y: 0, width: side, height: side)
    context.cgContext.clear(canvas)
    let margin = inset ? side * 0.10 : 0
    let frame = canvas.insetBy(dx: margin, dy: margin)
    let radius = frame.width * 0.22
    NSBezierPath(roundedRect: frame, xRadius: radius, yRadius: radius).addClip()
    artwork.draw(in: frame, from: .zero, operation: .sourceOver, fraction: 1)
    context.flushGraphics()
    return bitmap.representation(using: .png, properties: [:])!
}

for points in [16, 32, 128, 256, 512] {
    for scale in [1, 2] {
        let suffix = scale == 2 ? "@2x" : ""
        try render(points * scale, inset: true).write(
            to: iconset.appendingPathComponent("icon_\(points)x\(points)\(suffix).png"))
    }
}
try render(128, inset: false).write(to: assets.appendingPathComponent("yfuse-mark.png"))
