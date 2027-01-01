import SwiftUI

/// 60fps 上半屏 Canvas 弹幕渲染器（永不遮挡底部字幕，支持滚动/顶部/底部模式、透明度和速度调节）。
struct DanmakuOverlayView: View {
    let items: [DanmakuItem]
    let currentTimeMs: Int64
    let isPlaying: Bool
    let playbackRate: Double
    let settings: DanmakuSettings

    var body: some View {
        TimelineView(.animation(paused: !isPlaying || !settings.enabled || items.isEmpty)) { _ in
            Canvas { context, size in
                guard settings.enabled, !items.isEmpty, size.width > 40, size.height > 40 else { return }

                let scrollDurationMs = Int64(7_800.0 / max(0.5, settings.speedFactor * max(0.5, playbackRate)))
                let staticDurationMs: Int64 = 4_000
                let windowStart = currentTimeMs - max(scrollDurationMs, staticDurationMs)
                let windowEnd = currentTimeMs + 100

                // 二分定位活跃时间窗口，O(log N + K) 零卡顿
                let startIdx = lowerBound(items, targetMs: windowStart)
                let maxY = size.height * 0.52
                let trackHeight = CGFloat(settings.fontSize) * 1.48
                let trackCount = max(2, min(settings.maxTracks, Int(maxY / max(18, trackHeight))))

                var rendered = 0
                var idx = startIdx
                while idx < items.count && rendered < 45 {
                    let dm = items[idx]
                    idx += 1
                    if dm.timeMs > windowEnd { break }

                    let elapsed = currentTimeMs - dm.timeMs
                    guard elapsed >= 0 else { continue }

                    let isTopOrBottom = (dm.mode == 4 || dm.mode == 5)
                    if isTopOrBottom && settings.hideTopBottom { continue }

                    let duration = isTopOrBottom ? staticDurationMs : scrollDurationMs
                    guard elapsed <= duration else { continue }

                    let r = Double((dm.color >> 16) & 0xFF) / 255.0
                    let g = Double((dm.color >> 8) & 0xFF) / 255.0
                    let b = Double(dm.color & 0xFF) / 255.0
                    let color = Color(red: r, green: g, blue: b).opacity(settings.opacity)

                    let textView = Text(dm.text)
                        .font(.system(size: CGFloat(settings.fontSize), weight: .semibold))
                        .foregroundStyle(color)

                    let resolved = context.resolve(textView)
                    let textSize = resolved.measure(in: CGSize(width: size.width * 2, height: trackHeight))
                    let track = abs(dm.id.hashValue) % trackCount
                    let y = 10 + CGFloat(track) * trackHeight

                    let x: CGFloat
                    if isTopOrBottom {
                        x = (size.width - textSize.width) / 2
                    } else {
                        let progress = CGFloat(elapsed) / CGFloat(max(1, duration))
                        x = size.width - progress * (size.width + textSize.width + 24)
                    }

                    // 轻量黑色描边阴影保证高亮画面下依然清晰
                    let shadowText = Text(dm.text)
                        .font(.system(size: CGFloat(settings.fontSize), weight: .semibold))
                        .foregroundStyle(Color.black.opacity(settings.opacity * 0.72))
                    context.draw(context.resolve(shadowText), at: CGPoint(x: x + 1, y: y + 1), anchor: .topLeading)
                    context.draw(resolved, at: CGPoint(x: x, y: y), anchor: .topLeading)
                    rendered += 1
                }
            }
        }
        .allowsHitTesting(false)
    }

    private func lowerBound(_ array: [DanmakuItem], targetMs: Int64) -> Int {
        var lo = 0
        var hi = array.count
        while lo < hi {
            let mid = (lo + hi) / 2
            if array[mid].timeMs < targetMs { lo = mid + 1 } else { hi = mid }
        }
        return lo
    }
}
