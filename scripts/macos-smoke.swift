import Foundation
import AVFoundation

// Local deterministic video for the packaged application's first-frame check.
let url = URL(fileURLWithPath: CommandLine.arguments[1])
let writer = try AVAssetWriter(outputURL: url, fileType: .mov)
let input = AVAssetWriterInput(mediaType: .video, outputSettings: [
    AVVideoCodecKey: AVVideoCodecType.h264, AVVideoWidthKey: 320, AVVideoHeightKey: 180
])
let adaptor = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: input,
    sourcePixelBufferAttributes: [kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
                                  kCVPixelBufferWidthKey as String: 320, kCVPixelBufferHeightKey as String: 180])
writer.add(input)
precondition(writer.startWriting())
writer.startSession(atSourceTime: .zero)
for index in 0..<100 {
    let deadline = Date().addingTimeInterval(15)
    while !input.isReadyForMoreMediaData {
        precondition(Date() < deadline && writer.status == .writing)
        Thread.sleep(forTimeInterval: 0.02)
    }
    var buffer: CVPixelBuffer?
    precondition(CVPixelBufferPoolCreatePixelBuffer(nil, adaptor.pixelBufferPool!, &buffer) == kCVReturnSuccess)
    let frame = buffer!
    CVPixelBufferLockBaseAddress(frame, [])
    memset(CVPixelBufferGetBaseAddress(frame), Int32(index * 2), CVPixelBufferGetBytesPerRow(frame) * 180)
    CVPixelBufferUnlockBaseAddress(frame, [])
    precondition(adaptor.append(frame, withPresentationTime: CMTime(value: Int64(index), timescale: 20)))
}
input.markAsFinished()
let done = DispatchSemaphore(value: 0)
writer.finishWriting { done.signal() }
precondition(done.wait(timeout: .now() + 30) == .success && writer.status == .completed)
