import SwiftUI

/// Liquid Glassmorphism 视觉令牌与通用玻璃组件（对齐 Android `GlassTheme.kt`）。
enum GlassPalette {
    static let backgroundTop = Color(red: 0.04, green: 0.06, blue: 0.11)
    static let backgroundBottom = Color(red: 0.02, green: 0.03, blue: 0.07)
    static let accent = Color(red: 0.22, green: 0.74, blue: 0.97)
    static let accentGlow = Color(red: 0.56, green: 0.87, blue: 0.99)
    static let border = Color.white.opacity(0.16)
    static let borderSelected = accent.opacity(0.75)
    static let textPrimary = Color.white
    static let textSecondary = Color.white.opacity(0.76)
    static let textMuted = Color.white.opacity(0.52)
}

struct GlassBackgroundView: View {
    var body: some View {
        ZStack {
            LinearGradient(
                colors: [GlassPalette.backgroundTop, GlassPalette.backgroundBottom],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
            RadialGradient(
                colors: [GlassPalette.accent.opacity(0.18), .clear],
                center: .topTrailing,
                startRadius: 20,
                endRadius: 420
            )
        }
        .ignoresSafeArea()
    }
}

struct GlassCardModifier: ViewModifier {
    var cornerRadius: CGFloat = 16
    var selected: Bool = false

    func body(content: Content) -> some View {
        content
            .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                    .strokeBorder(selected ? GlassPalette.borderSelected : GlassPalette.border, lineWidth: selected ? 1.5 : 0.8)
            )
    }
}

extension View {
    func glassCard(cornerRadius: CGFloat = 16, selected: Bool = false) -> some View {
        modifier(GlassCardModifier(cornerRadius: cornerRadius, selected: selected))
    }
}

struct GlassPillTab: View {
    let title: String
    let selected: Bool
    var badge: String? = nil
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 4) {
                Text(title)
                    .font(.subheadline.weight(selected ? .semibold : .medium))
                    .foregroundStyle(selected ? GlassPalette.textPrimary : GlassPalette.textSecondary)
                    .lineLimit(1)
                if let badge, !badge.isEmpty {
                    Text(badge)
                        .font(.caption2.bold())
                        .foregroundStyle(GlassPalette.accentGlow)
                }
            }
            .padding(.horizontal, 13)
            .padding(.vertical, 7)
            .background(
                selected ? GlassPalette.accent.opacity(0.28) : Color.white.opacity(0.08),
                in: Capsule()
            )
            .overlay(
                Capsule().strokeBorder(selected ? GlassPalette.borderSelected : GlassPalette.border, lineWidth: 1)
            )
        }
        .buttonStyle(.plain)
    }
}

struct PosterCardView: View {
    let title: String
    let coverURL: String?
    var subtitle: String? = nil
    var topBadge: String? = nil
    var bottomBadge: String? = nil
    var progress: Double? = nil

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            ZStack {
                GlassAsyncImage(urlString: coverURL)
            }
            .aspectRatio(2 / 3, contentMode: .fit)
            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
            .overlay(alignment: .topLeading) {
                if let topBadge, !topBadge.isEmpty {
                    Text(topBadge)
                        .font(.caption2.bold())
                        .foregroundStyle(.white)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 3)
                        .background(.black.opacity(0.65), in: Capsule())
                        .padding(6)
                }
            }
            .overlay(alignment: .bottomTrailing) {
                if let bottomBadge, !bottomBadge.isEmpty {
                    Text(bottomBadge)
                        .font(.caption2.weight(.medium))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 3)
                        .background(.black.opacity(0.65), in: Capsule())
                        .padding(6)
                }
            }
            .overlay(alignment: .bottom) {
                if let progress, progress > 0.01 {
                    GeometryReader { geo in
                        ZStack(alignment: .leading) {
                            Rectangle().fill(Color.black.opacity(0.45))
                            Rectangle()
                                .fill(GlassPalette.accent)
                                .frame(width: geo.size.width * min(max(progress, 0), 1))
                        }
                    }
                    .frame(height: 3)
                }
            }
            .overlay(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .strokeBorder(GlassPalette.border, lineWidth: 0.7)
            )

            Text(title)
                .font(.caption.weight(.semibold))
                .foregroundStyle(GlassPalette.textPrimary)
                .lineLimit(1)

            if let subtitle, !subtitle.isEmpty {
                Text(subtitle)
                    .font(.caption2)
                    .foregroundStyle(GlassPalette.textMuted)
                    .lineLimit(1)
            }
        }
    }
}
