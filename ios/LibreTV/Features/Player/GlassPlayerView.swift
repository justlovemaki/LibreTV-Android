import AVFoundation
import AVKit
import MediaPlayer
import SwiftUI

/// 全能液态玻璃播放器控制器：管理 AVPlayer、PiP 画中画、倍速、跳过片头片尾、锁屏媒控与分辨率读取。
@MainActor
final class GlassPlayerController: NSObject, ObservableObject {
    @Published var isPlaying: Bool = false
    @Published var isBuffering: Bool = true
    @Published var currentTimeSec: Double = 0
    @Published var durationSec: Double = 0
    @Published var playbackRate: Float = 1.0
    @Published var fillScreen: Bool = false
    @Published var resolutionBadge: String = ""
    @Published var errorMessage: String?
    @Published var isPipSupported: Bool = false
    @Published var isPipActive: Bool = false

    let player = AVPlayer()
    private var timeObserver: Any?
    private var statusObservation: NSKeyValueObservation?
    private var endObserver: NSObjectProtocol?
    private var pipController: AVPictureInPictureController?
    private var appliedInitialSeek = false
    private var triggeredOutroSkip = false
    private var retriedWithProxy = false
    private var activeOriginalURL: URL?
    private var activeTitle: String = ""

    var onProgressReport: ((_ posMs: Int64, _ durMs: Int64) -> Void)?
    var onRequestNextEpisode: (() -> Void)?
    var onPlaybackFailed: (() -> Void)?
    var fallbackProxyUrl: String = ""
    var skipIntroSec: Int = 0
    var skipOutroSec: Int = 0
    var resumePositionMs: Int64 = 0
    private var lastReportedSec: Double = -10

    override init() {
        super.init()
        configureAudioSession()
        installObservers()
        setupRemoteCommands()
    }

    func load(url: URL, title: String, resumeMs: Int64 = 0, skipIntro: Int = 0, skipOutro: Int = 0, isProxyRetry: Bool = false) {
        errorMessage = nil
        isBuffering = true
        resolutionBadge = ""
        appliedInitialSeek = false
        triggeredOutroSkip = false
        if !isProxyRetry {
            retriedWithProxy = false
            activeOriginalURL = url
            activeTitle = title
        }
        resumePositionMs = resumeMs
        skipIntroSec = skipIntro
        skipOutroSec = skipOutro
        lastReportedSec = -10

        var headers: [String: String] = ["User-Agent": AppEndpoints.webUserAgent]
        if let scheme = url.scheme, let host = url.host {
            headers["Referer"] = "\(scheme)://\(host)/"
        }
        let asset = AVURLAsset(url: url, options: ["AVURLAssetHTTPHeaderFieldsKey": headers])
        let item = AVPlayerItem(asset: asset)
        item.preferredForwardBufferDuration = 12

        statusObservation?.invalidate()
        statusObservation = item.observe(\.status, options: [.new]) { [weak self] observed, _ in
            Task { @MainActor [weak self] in
                guard let self else { return }
                switch observed.status {
                case .readyToPlay:
                    self.isBuffering = false
                    let dur = observed.duration.seconds
                    if dur.isFinite && dur > 0 { self.durationSec = dur }
                    self.extractResolution(from: observed)
                    if !self.appliedInitialSeek {
                        self.appliedInitialSeek = true
                        let startSec = max(Double(self.resumePositionMs) / 1000.0, Double(self.skipIntroSec))
                        if startSec > 2 && (self.durationSec <= 0 || startSec < self.durationSec - 10) {
                            await self.seek(to: startSec)
                        }
                    }
                    self.player.playImmediately(atRate: self.playbackRate)
                    self.isPlaying = true
                    self.updateNowPlaying(title: title)
                case .failed:
                    if !self.retriedWithProxy,
                       !self.fallbackProxyUrl.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
                       let orig = self.activeOriginalURL,
                       let proxyURL = URL(string: HTTPClient.applyProxyTemplate(self.fallbackProxyUrl, targetUrl: orig.absoluteString)) {
                        self.retriedWithProxy = true
                        self.load(
                            url: proxyURL,
                            title: self.activeTitle,
                            resumeMs: self.resumePositionMs,
                            skipIntro: self.skipIntroSec,
                            skipOutro: self.skipOutroSec,
                            isProxyRetry: true
                        )
                        return
                    }
                    self.isBuffering = false
                    self.errorMessage = observed.error?.localizedDescription ?? "播放失败，请尝试切换片源"
                    self.onPlaybackFailed?()
                default:
                    break
                }
            }
        }

        if let endObserver { NotificationCenter.default.removeObserver(endObserver) }
        endObserver = NotificationCenter.default.addObserver(
            forName: .AVPlayerItemDidPlayToEndTime,
            object: item,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor [weak self] in
                self?.isPlaying = false
                self?.onRequestNextEpisode?()
            }
        }

        player.replaceCurrentItem(with: item)
        player.play()
        updateNowPlaying(title: title)
    }

    func togglePlayPause() {
        if isPlaying {
            player.pause()
            isPlaying = false
        } else {
            player.playImmediately(atRate: playbackRate)
            isPlaying = true
        }
    }

    func setRate(_ rate: Float) {
        playbackRate = rate
        if isPlaying {
            player.rate = rate
        }
    }

    func seek(to seconds: Double) async {
        let clamped = max(0, durationSec > 0 ? min(seconds, durationSec) : seconds)
        let target = CMTime(seconds: clamped, preferredTimescale: 600)
        await player.seek(to: target, toleranceBefore: .zero, toleranceAfter: .zero)
        currentTimeSec = clamped
    }

    func seekBy(deltaSeconds: Double) {
        let target = currentTimeSec + deltaSeconds
        Task { await seek(to: target) }
    }

    func attachPlayerLayer(_ layer: AVPlayerLayer) {
        guard pipController == nil, AVPictureInPictureController.isPictureInPictureSupported() else { return }
        let pip = AVPictureInPictureController(playerLayer: layer)
        pip?.delegate = self
        pipController = pip
        isPipSupported = pip != nil
    }

    func togglePiP() {
        guard let pipController else { return }
        if pipController.isPictureInPictureActive {
            pipController.stopPictureInPicture()
        } else {
            pipController.startPictureInPicture()
        }
    }

    func stop() {
        player.pause()
        player.replaceCurrentItem(with: nil)
        isPlaying = false
        if let timeObserver {
            player.removeTimeObserver(timeObserver)
            self.timeObserver = nil
        }
        statusObservation?.invalidate()
        if let endObserver {
            NotificationCenter.default.removeObserver(endObserver)
            self.endObserver = nil
        }
    }

    private func installObservers() {
        let interval = CMTime(seconds: 0.5, preferredTimescale: 600)
        timeObserver = player.addPeriodicTimeObserver(forInterval: interval, queue: .main) { [weak self] time in
            Task { @MainActor [weak self] in
                guard let self else { return }
                let sec = time.seconds
                if sec.isFinite && sec >= 0 {
                    self.currentTimeSec = sec
                }
                if let dur = self.player.currentItem?.duration.seconds, dur.isFinite && dur > 0 {
                    self.durationSec = dur
                }
                self.isPlaying = self.player.timeControlStatus == .playing
                self.isBuffering = self.player.timeControlStatus == .waitingToPlayAtSpecifiedRate

                // 每 4 秒向持久化上报一次观看进度
                if abs(self.currentTimeSec - self.lastReportedSec) >= 4.0 && self.currentTimeSec > 1 {
                    self.lastReportedSec = self.currentTimeSec
                    self.onProgressReport?(Int64(self.currentTimeSec * 1000), Int64(self.durationSec * 1000))
                }

                // 自动跳过片尾并无缝切下一集
                if self.skipOutroSec > 0 && self.durationSec > Double(self.skipOutroSec + 15) && !self.triggeredOutroSkip {
                    let remaining = self.durationSec - self.currentTimeSec
                    if remaining <= Double(self.skipOutroSec) {
                        self.triggeredOutroSkip = true
                        self.onRequestNextEpisode?()
                    }
                }
            }
        }
    }

    private func extractResolution(from item: AVPlayerItem) {
        let size = item.presentationSize
        guard size.width > 0 && size.height > 0 else { return }
        let maxDim = max(size.width, size.height)
        if maxDim >= 3600 { resolutionBadge = "4K" }
        else if maxDim >= 2400 { resolutionBadge = "2K" }
        else if maxDim >= 1800 { resolutionBadge = "1080P" }
        else if maxDim >= 1200 { resolutionBadge = "720P" }
        else { resolutionBadge = "\(Int(size.height))P" }
    }

    private func configureAudioSession() {
        #if os(iOS) || os(tvOS)
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
        try? AVAudioSession.sharedInstance().setActive(true)
        #endif
    }

    private func setupRemoteCommands() {
        let center = MPRemoteCommandCenter.shared()
        center.playCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.player.play(); self?.isPlaying = true }
            return .success
        }
        center.pauseCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.player.pause(); self?.isPlaying = false }
            return .success
        }
    }

    private func updateNowPlaying(title: String) {
        var info: [String: Any] = [
            MPMediaItemPropertyTitle: title,
            MPNowPlayingInfoPropertyElapsedPlaybackTime: currentTimeSec,
            MPNowPlayingInfoPropertyPlaybackRate: isPlaying ? playbackRate : 0,
        ]
        if durationSec > 0 {
            info[MPMediaItemPropertyPlaybackDuration] = durationSec
        }
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
    }
}

extension GlassPlayerController: AVPictureInPictureControllerDelegate {
    nonisolated func pictureInPictureControllerWillStartPictureInPicture(_ pictureInPictureController: AVPictureInPictureController) {
        Task { @MainActor in self.isPipActive = true }
    }

    nonisolated func pictureInPictureControllerDidStopPictureInPicture(_ pictureInPictureController: AVPictureInPictureController) {
        Task { @MainActor in self.isPipActive = false }
    }
}

// MARK: - AVPlayerLayer UIViewRepresentable

#if canImport(UIKit)
final class PlayerSurfaceUIView: UIView {
    override static var layerClass: AnyClass { AVPlayerLayer.self }
    var playerLayer: AVPlayerLayer { layer as! AVPlayerLayer }
}

struct AVPlayerLayerView: UIViewRepresentable {
    let controller: GlassPlayerController
    let fillScreen: Bool

    func makeUIView(context: Context) -> PlayerSurfaceUIView {
        let v = PlayerSurfaceUIView()
        v.backgroundColor = .black
        v.playerLayer.player = controller.player
        v.playerLayer.videoGravity = fillScreen ? .resizeAspectFill : .resizeAspect
        controller.attachPlayerLayer(v.playerLayer)
        return v
    }

    func updateUIView(_ uiView: PlayerSurfaceUIView, context: Context) {
        uiView.playerLayer.videoGravity = fillScreen ? .resizeAspectFill : .resizeAspect
    }
}

struct AirPlayRouteButton: UIViewRepresentable {
    func makeUIView(context: Context) -> AVRoutePickerView {
        let v = AVRoutePickerView()
        v.tintColor = .white
        v.activeTintColor = UIColor(red: 0.22, green: 0.74, blue: 0.97, alpha: 1)
        #if os(iOS)
        v.prioritizesVideoDevices = true
        #endif
        return v
    }

    func updateUIView(_ uiView: AVRoutePickerView, context: Context) {}
}

#if os(iOS)
/// 通过隐藏的 `MPVolumeView` 控制真实系统音量，避免遮挡画面的系统大图标同时平滑调节音量。
@MainActor
final class SystemVolumeController {
    static let shared = SystemVolumeController()
    private let volumeView = MPVolumeView(frame: CGRect(x: -1000, y: -1000, width: 1, height: 1))

    var currentVolume: Float {
        slider?.value ?? AVAudioSession.sharedInstance().outputVolume
    }

    private var slider: UISlider? {
        volumeView.subviews.compactMap { $0 as? UISlider }.first
    }

    func attachIfNeeded() {
        guard volumeView.superview == nil,
              let scene = UIApplication.shared.connectedScenes.first as? UIWindowScene,
              let window = scene.windows.first else { return }
        volumeView.alpha = 0.001
        volumeView.isUserInteractionEnabled = false
        window.addSubview(volumeView)
    }

    func setVolume(_ value: Float) {
        attachIfNeeded()
        let clamped = min(max(value, 0), 1)
        slider?.setValue(clamped, animated: false)
        slider?.sendActions(for: .touchUpInside)
    }
}
#endif
#endif

// MARK: - Full Liquid Glass Player View

struct GlassPlayerView: View {
    let streamURL: URL
    let title: String
    var isLive: Bool = false
    var isFullscreen: Bool = false
    var fallbackProxyUrl: String = ""
    var resumePositionMs: Int64 = 0
    var skipIntroSec: Int = 0
    var skipOutroSec: Int = 0
    var danmakuItems: [DanmakuItem] = []
    var danmakuLabel: String? = nil
    var danmakuSettings: DanmakuSettings = DanmakuSettings()
    var onToggleDanmaku: (() -> Void)? = nil
    var onProgressReport: ((_ posMs: Int64, _ durMs: Int64) -> Void)? = nil
    var onRequestNextEpisode: (() -> Void)? = nil
    var onPlaybackFailed: (() -> Void)? = nil
    var onRequestFullscreen: (() -> Void)? = nil
    var onMarkSkipIntro: ((Int) -> Void)? = nil
    var onMarkSkipOutro: ((Int) -> Void)? = nil

    @StateObject private var controller = GlassPlayerController()
    @State private var showHud = true
    @State private var isDraggingSlider = false
    @State private var sliderValue: Double = 0
    @State private var gestureHint: String?
    @State private var longPressBoost = false
    @State private var dragStartBrightness: CGFloat?
    @State private var dragStartVolume: Float?
    @State private var landscapeLocked: Bool = true
    @State private var hudHideTask: Task<Void, Never>?

    private let rates: [Float] = [0.75, 1.0, 1.25, 1.5, 2.0, 2.5]

    var body: some View {
        ZStack {
            Color.black

            AVPlayerLayerView(controller: controller, fillScreen: controller.fillScreen)

            if !isLive && danmakuSettings.enabled && !danmakuItems.isEmpty {
                DanmakuOverlayView(
                    items: danmakuItems,
                    currentTimeMs: Int64(controller.currentTimeSec * 1000),
                    isPlaying: controller.isPlaying,
                    playbackRate: Double(controller.playbackRate),
                    settings: danmakuSettings
                )
            }

            // 手势透明捕获层（单击显隐 HUD、长按 2x 快进、水平拖进度、左半屏亮度 / 右半屏真实系统音量）
            #if os(iOS)
            GeometryReader { geo in
                Color.clear
                    .contentShape(Rectangle())
                    .onTapGesture {
                        withAnimation(.easeInOut(duration: 0.2)) { showHud.toggle() }
                        if showHud { scheduleHudAutoHide() }
                    }
                    .onLongPressGesture(minimumDuration: 0.4, pressing: { pressing in
                        if !isLive {
                            longPressBoost = pressing
                            controller.setRate(pressing ? 2.0 : 1.0)
                            gestureHint = pressing ? "2.0x 倍速快进中" : nil
                        }
                    }, perform: {})
                    .gesture(
                        DragGesture(minimumDistance: 16)
                            .onChanged { value in
                                let dx = value.translation.width
                                let dy = value.translation.height
                                if !isLive && abs(dx) > abs(dy) {
                                    let delta = Double(dx) * 0.25
                                    let target = max(0, min(controller.durationSec, controller.currentTimeSec + delta))
                                    gestureHint = "\(formatTime(target)) / \(formatTime(controller.durationSec))"
                                } else if abs(dy) > abs(dx) {
                                    let deltaRatio = Float(-dy / max(180, geo.size.height * 0.7))
                                    if value.startLocation.x < geo.size.width * 0.5 {
                                        let base = dragStartBrightness ?? UIScreen.main.brightness
                                        if dragStartBrightness == nil { dragStartBrightness = base }
                                        let next = min(max(base + CGFloat(deltaRatio), 0.05), 1.0)
                                        UIScreen.main.brightness = next
                                        gestureHint = "亮度 \(Int(next * 100))%"
                                    } else {
                                        let base = dragStartVolume ?? SystemVolumeController.shared.currentVolume
                                        if dragStartVolume == nil { dragStartVolume = base }
                                        let next = min(max(base + deltaRatio, 0.0), 1.0)
                                        SystemVolumeController.shared.setVolume(next)
                                        gestureHint = "音量 \(Int(next * 100))%"
                                    }
                                }
                            }
                            .onEnded { value in
                                let dx = value.translation.width
                                let dy = value.translation.height
                                if !isLive && abs(dx) > abs(dy) {
                                    controller.seekBy(deltaSeconds: Double(dx) * 0.25)
                                }
                                dragStartBrightness = nil
                                dragStartVolume = nil
                                gestureHint = nil
                            }
                    )
            }
            #endif

            // 缓冲与报错提示
            if controller.isBuffering && controller.errorMessage == nil {
                ProgressView()
                    .tint(GlassPalette.accent)
                    .scaleEffect(1.2)
            }
            if let err = controller.errorMessage {
                VStack(spacing: 8) {
                    Image(systemName: "exclamationmark.triangle.fill")
                        .font(.title2)
                        .foregroundStyle(.orange)
                    Text(err)
                        .font(.caption)
                        .foregroundStyle(.white)
                        .multilineTextAlignment(.center)
                }
                .padding(14)
                .glassCard(cornerRadius: 14)
            }

            if let hint = gestureHint {
                Text(hint)
                    .font(.subheadline.bold())
                    .foregroundStyle(.white)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .background(.ultraThinMaterial, in: Capsule())
            }

            // 极简纯图标液态玻璃 HUD
            if showHud {
                VStack {
                    // 顶栏
                    HStack(spacing: 10) {
                        Text(title)
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.white)
                            .lineLimit(1)

                        if !controller.resolutionBadge.isEmpty {
                            Text(controller.resolutionBadge)
                                .font(.caption2.bold())
                                .foregroundStyle(GlassPalette.accentGlow)
                                .padding(.horizontal, 6)
                                .padding(.vertical, 2)
                                .background(Color.white.opacity(0.14), in: Capsule())
                        }

                        if let danmakuLabel, !danmakuLabel.isEmpty {
                            Text(danmakuLabel)
                                .font(.caption2)
                                .foregroundStyle(.white.opacity(0.85))
                                .padding(.horizontal, 6)
                                .padding(.vertical, 2)
                                .background(Color.white.opacity(0.12), in: Capsule())
                        }

                        Spacer()

                        if !isLive, let onToggleDanmaku {
                            hudIconButton(systemName: danmakuSettings.enabled ? "captions.bubble.fill" : "captions.bubble") {
                                onToggleDanmaku()
                            }
                        }

                        if controller.isPipSupported {
                            hudIconButton(systemName: "pip.enter") {
                                controller.togglePiP()
                            }
                        }

                        AirPlayRouteButton()
                            .frame(width: 28, height: 28)

                        #if os(iOS)
                        if isFullscreen {
                            hudIconButton(systemName: landscapeLocked ? "lock.rotation" : "rotate.right") {
                                landscapeLocked.toggle()
                                AppOrientationDelegate.apply(mask: landscapeLocked ? .landscape : .allButUpsideDown)
                                gestureHint = landscapeLocked ? "已锁定横屏" : "已跟随重力旋转"
                                Task {
                                    try? await Task.sleep(nanoseconds: 1_400_000_000)
                                    gestureHint = nil
                                }
                            }
                        }
                        #endif

                        hudIconButton(systemName: controller.fillScreen ? "arrow.down.right.and.arrow.up.left" : "arrow.up.left.and.arrow.down.right") {
                            controller.fillScreen.toggle()
                        }
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(LinearGradient(colors: [.black.opacity(0.65), .clear], startPoint: .top, endPoint: .bottom))

                    Spacer()

                    // 底栏
                    VStack(spacing: 6) {
                        if !isLive && controller.durationSec > 0 {
                            #if os(iOS)
                            Slider(
                                value: Binding(
                                    get: { isDraggingSlider ? sliderValue : controller.currentTimeSec },
                                    set: { sliderValue = $0 }
                                ),
                                in: 0...max(1, controller.durationSec),
                                onEditingChanged: { editing in
                                    isDraggingSlider = editing
                                    if !editing {
                                        Task { await controller.seek(to: sliderValue) }
                                    }
                                }
                            )
                            .tint(GlassPalette.accent)
                            #endif
                        }

                        HStack(spacing: 12) {
                            hudIconButton(systemName: controller.isPlaying ? "pause.fill" : "play.fill") {
                                controller.togglePlayPause()
                            }

                            if !isLive {
                                hudIconButton(systemName: "gobackward.15") { controller.seekBy(deltaSeconds: -15) }
                                hudIconButton(systemName: "goforward.15") { controller.seekBy(deltaSeconds: 15) }

                                Text("\(formatTime(controller.currentTimeSec)) / \(formatTime(controller.durationSec))")
                                    .font(.caption2.monospacedDigit())
                                    .foregroundStyle(.white.opacity(0.9))
                            } else {
                                Text("LIVE")
                                    .font(.caption2.bold())
                                    .foregroundStyle(.red)
                                    .padding(.horizontal, 6)
                                    .padding(.vertical, 2)
                                    .background(Color.red.opacity(0.2), in: Capsule())
                            }

                            Spacer()

                            if !isLive {
                                #if os(iOS)
                                Menu {
                                    ForEach(rates, id: \.self) { r in
                                        Button("\(String(format: "%.2gx", r))") {
                                            controller.setRate(r)
                                        }
                                    }
                                    if let onMarkSkipIntro {
                                        Divider()
                                        Button("设当前为片头点 (\(Int(controller.currentTimeSec))s)") {
                                            onMarkSkipIntro(Int(controller.currentTimeSec))
                                        }
                                    }
                                    if let onMarkSkipOutro, controller.durationSec > controller.currentTimeSec {
                                        let rem = Int(controller.durationSec - controller.currentTimeSec)
                                        Button("设剩余时长为片尾 (\(rem)s)") {
                                            onMarkSkipOutro(rem)
                                        }
                                    }
                                } label: {
                                    Text(String(format: "%.2gx", controller.playbackRate))
                                        .font(.caption2.bold())
                                        .foregroundStyle(.white)
                                        .padding(.horizontal, 8)
                                        .padding(.vertical, 4)
                                        .background(.ultraThinMaterial, in: Capsule())
                                }
                                #else
                                Button(String(format: "%.2gx", controller.playbackRate)) {
                                    let idx = rates.firstIndex(of: controller.playbackRate) ?? 1
                                    controller.setRate(rates[(idx + 1) % rates.count])
                                }
                                .font(.caption2.bold())
                                .buttonStyle(.bordered)
                                #endif
                            }

                            if let onRequestNextEpisode, !isLive {
                                hudIconButton(systemName: "forward.end.fill") { onRequestNextEpisode() }
                            }

                            if let onRequestFullscreen {
                                hudIconButton(systemName: "rectangle.expand.vertical") { onRequestFullscreen() }
                            }
                        }
                    }
                    .padding(.horizontal, 12)
                    .padding(.bottom, 10)
                    .padding(.top, 14)
                    .background(LinearGradient(colors: [.clear, .black.opacity(0.72)], startPoint: .top, endPoint: .bottom))
                }
            }
        }
        .onAppear {
            #if os(iOS)
            SystemVolumeController.shared.attachIfNeeded()
            if isFullscreen {
                AppOrientationDelegate.apply(mask: .landscape)
            }
            #endif
            wireAndLoad()
            scheduleHudAutoHide()
        }
        .onChange(of: streamURL) { _ in
            wireAndLoad()
        }
        .onDisappear {
            hudHideTask?.cancel()
            #if os(iOS)
            if isFullscreen {
                AppOrientationDelegate.apply(mask: .allButUpsideDown)
            }
            #endif
            if !isLive && controller.currentTimeSec > 2 {
                onProgressReport?(Int64(controller.currentTimeSec * 1000), Int64(controller.durationSec * 1000))
            }
            controller.stop()
        }
    }

    private func wireAndLoad() {
        controller.fallbackProxyUrl = fallbackProxyUrl
        controller.onProgressReport = onProgressReport
        controller.onRequestNextEpisode = onRequestNextEpisode
        controller.onPlaybackFailed = onPlaybackFailed
        controller.load(
            url: streamURL,
            title: title,
            resumeMs: isLive ? 0 : resumePositionMs,
            skipIntro: isLive ? 0 : skipIntroSec,
            skipOutro: isLive ? 0 : skipOutroSec
        )
    }

    private func hudIconButton(systemName: String, action: @escaping () -> Void) -> some View {
        Button(action: {
            action()
            scheduleHudAutoHide()
        }) {
            Image(systemName: systemName)
                .font(.system(size: 14, weight: .semibold))
                .foregroundStyle(.white)
                .frame(width: 30, height: 30)
                .background(.ultraThinMaterial, in: Circle())
        }
        .buttonStyle(.plain)
    }

    private func scheduleHudAutoHide() {
        hudHideTask?.cancel()
        hudHideTask = Task {
            try? await Task.sleep(nanoseconds: 4_500_000_000)
            if !Task.isCancelled && controller.isPlaying && !isDraggingSlider {
                withAnimation(.easeOut(duration: 0.25)) { showHud = false }
            }
        }
    }

    private func formatTime(_ sec: Double) -> String {
        guard sec.isFinite && sec >= 0 else { return "00:00" }
        let total = Int(sec)
        let h = total / 3600
        let m = (total % 3600) / 60
        let s = total % 60
        return h > 0 ? String(format: "%d:%02d:%02d", h, m, s) : String(format: "%02d:%02d", m, s)
    }
}
