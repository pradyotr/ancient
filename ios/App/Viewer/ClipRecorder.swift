import AncientCore
import AVKit
import Photos
import ReplayKit
import SwiftUI
import UniformTypeIdentifiers

/// Records the replay viewer to a video clip with ReplayKit. ReplayKit records only this app's screen,
/// so the clip shows exactly what the user does: pans, zooms, selections and panels. The microphone is off.
@MainActor
final class ClipRecorder: ObservableObject {
    enum State: Equatable {
        case idle
        case starting
        case recording(since: Date)
        case finishing
    }

    struct Clip: Identifiable {
        let url: URL
        var id: URL { url }
    }

    @Published private(set) var state: State = .idle
    /// The finished clip, shown in a sheet.
    @Published var clip: Clip?
    @Published var error: String?

    private var fileName = "Ancient clip"

    var isRecording: Bool {
        if case .recording = state { return true }
        return false
    }

    /// Starts recording. iOS asks the user for permission the first time.
    func start(fileName: String) {
        guard state == .idle else { return }
        let recorder = RPScreenRecorder.shared()
        guard recorder.isAvailable else {
            error = "Screen recording isn't available right now. Check Screen Time restrictions or stop other recordings."
            return
        }
        recorder.isMicrophoneEnabled = false
        self.fileName = fileName
        state = .starting
        recorder.startRecording { [weak self] err in
            let message = err?.localizedDescription
            Task { @MainActor in
                guard let self else { return }
                if let message {
                    self.state = .idle
                    self.error = "Couldn't start the clip: \(message)"
                } else {
                    self.state = .recording(since: Date())
                }
            }
        }
    }

    /// Ends the recording and shows the clip.
    func stop() {
        guard isRecording else { return }
        state = .finishing
        let url = Self.clipsFolder().appendingPathComponent(fileName + ".mp4")
        try? FileManager.default.removeItem(at: url)
        RPScreenRecorder.shared().stopRecording(withOutput: url) { [weak self] err in
            let message = err?.localizedDescription
            Task { @MainActor in
                guard let self else { return }
                self.state = .idle
                if let message {
                    self.error = "Couldn't save the clip: \(message)"
                } else {
                    self.clip = Clip(url: url)
                }
            }
        }
    }

    /// Stops and throws away a recording, e.g. when the viewer closes.
    func cancel() {
        guard state != .idle else { return }
        state = .idle
        let recorder = RPScreenRecorder.shared()
        guard recorder.isRecording else { return }
        let url = Self.clipsFolder().appendingPathComponent("discarded.mp4")
        recorder.stopRecording(withOutput: url) { _ in
            try? FileManager.default.removeItem(at: url)
        }
    }

    /// Deletes the clip file after the sheet closes. A clip saved to Photos is a copy there.
    func clipClosed(_ clip: Clip) {
        try? FileManager.default.removeItem(at: clip.url)
    }

    private static func clipsFolder() -> URL {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("Clips", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    /// Saves a video to the photo library. Returns an error message, or nil on success.
    static func saveToPhotos(_ url: URL) async -> String? {
        let status = await PHPhotoLibrary.requestAuthorization(for: .addOnly)
        guard status == .authorized || status == .limited else {
            return "Ancient isn't allowed to add to Photos. Allow it in Settings › Ancient › Photos."
        }
        do {
            try await PHPhotoLibrary.shared().performChanges {
                _ = PHAssetChangeRequest.creationRequestForAssetFromVideo(atFileURL: url)
            }
            return nil
        } catch {
            return "Couldn't save to Photos: \(error.localizedDescription)"
        }
    }
}

/// The clip button in the viewer's top bar. It keeps its size and shape in every state, so the top bar
/// doesn't move: a clapper to start, a red circle with a stop square while recording.
struct ClipButton: View {
    @ObservedObject var recorder: ClipRecorder
    var start: () -> Void

    var body: some View {
        Button {
            switch recorder.state {
            case .idle: start()
            case .recording: recorder.stop()
            case .starting, .finishing: break
            }
        } label: {
            ZStack {
                switch recorder.state {
                case .idle:
                    Image(systemName: "movieclapper").font(.headline)
                case .recording:
                    Image(systemName: "stop.fill").font(.subheadline)
                case .starting, .finishing:
                    ProgressView().tint(.white)
                }
            }
            .frame(width: 34, height: 34)
            .background {
                if recorder.isRecording {
                    Circle().fill(Color.red)
                } else {
                    Circle().fill(.ultraThinMaterial)
                }
            }
        }
        .disabled(recorder.state == .starting || recorder.state == .finishing)
        .accessibilityLabel(recorder.isRecording ? "End clip" : "Record clip")
    }
}

/// A clip shared as a video (so Messages, WhatsApp and others send it as a video, not a file).
struct ClipVideo: Transferable {
    let url: URL

    static var transferRepresentation: some TransferRepresentation {
        FileRepresentation(exportedContentType: .mpeg4Movie) { SentTransferredFile($0.url) }
    }
}

/// Plays a finished clip and offers to save or share it.
struct ClipSheet: View {
    let clip: ClipRecorder.Clip

    @Environment(\.dismiss) private var dismiss
    @State private var player: AVPlayer
    @State private var saving = false
    @State private var saved = false
    @State private var message: String?

    init(clip: ClipRecorder.Clip) {
        self.clip = clip
        _player = State(initialValue: AVPlayer(url: clip.url))
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 14) {
                VideoPlayer(player: player)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .clipShape(RoundedRectangle(cornerRadius: 10))
                if let message {
                    Text(message).font(.footnote).foregroundStyle(.secondary).multilineTextAlignment(.center)
                }
                HStack(spacing: 12) {
                    Button {
                        Task {
                            saving = true
                            let err = await ClipRecorder.saveToPhotos(clip.url)
                            saving = false
                            saved = err == nil
                            message = err ?? "Saved to Photos."
                        }
                    } label: {
                        Label(saved ? "Saved" : "Save to Photos", systemImage: saved ? "checkmark" : "square.and.arrow.down")
                            .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.borderedProminent)
                    .disabled(saving || saved)

                    ShareLink(item: ClipVideo(url: clip.url), preview: SharePreview("Replay clip")) {
                        Label("Share", systemImage: "square.and.arrow.up").frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.bordered)
                }
            }
            .padding()
            .navigationTitle("Clip")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                // The clip file is deleted on close; save or share it first to keep it.
                ToolbarItem(placement: .confirmationAction) {
                    Button("Close") { dismiss() }
                }
            }
        }
        .onAppear { player.play() }
        .onDisappear { player.pause() }
    }
}
