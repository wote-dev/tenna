import SwiftUI

/// The handful of things every Tennanova view agrees on.
///
/// The UI folder had no shared layer at all: `MenuBarView` repeated the same
/// caption-Label-with-a-tint construction six times and the same wrapping incantation
/// eight. Two views could get away with that; a window, a sidebar, a transcript and a
/// device pane cannot. `android/.../ui/TennaTheme.kt` is the visual reference.
///
/// The colour list is deliberately short. An earlier version of this file also owned the
/// window's background — a tinted base under three radial glows — and every surface in the
/// app was a bordered, drop-shadowed card floating on top of it. That is a web dashboard,
/// not a Mac window. The background is now the system's, the cards are flat grouped fills,
/// and what remains here is the accent, the two fills that need fixed contrast, and the
/// substitutes used when someone turns transparency off.
enum Tenna {
    /// The brand sky, matching `TennaTheme.kt`'s `primary`, so the two apps read as one
    /// product. Tints, dots and monograms only — see ``accentFill`` for anything that
    /// carries white text.
    static let accent = dynamic(
        light: NSColor(srgbRed: 0.008, green: 0.451, blue: 0.690, alpha: 1),  // #0273B0
        dark:  NSColor(srgbRed: 0.490, green: 0.827, blue: 0.988, alpha: 1)   // #7DD3FC
    )

    /// The accent as a *fill behind white text* — message bubbles, unread badges.
    ///
    /// It does not follow the appearance, and that is the point. ``accent`` goes pale in
    /// dark mode so it stays visible as a tint on a dark ground, but white on that pale
    /// blue is about 1.6:1. Anything with white on top needs the fixed dark value, which
    /// carries white at 5.15:1.
    static let accentFill = Color(.sRGB, red: 0.008, green: 0.451, blue: 0.690, opacity: 1)

    /// Live connected state — emerald in light mode, bright mint-green in dark mode.
    static let connected = dynamic(
        light: NSColor(srgbRed: 0.086, green: 0.639, blue: 0.290, alpha: 1),  // #16A34A
        dark:  NSColor(srgbRed: 0.290, green: 0.871, blue: 0.502, alpha: 1)   // #4ADE80
    )

    /// Picks between two values by appearance.
    static func dynamic(light: NSColor, dark: NSColor) -> Color {
        Color(nsColor: NSColor(name: nil) { appearance in
            appearance.bestMatch(from: [.aqua, .darkAqua]) == .darkAqua ? dark : light
        })
    }

    /// The hairline still wanted by the few things that clip an image — an avatar, the QR
    /// frame. Grouped surfaces draw no border at all; a fill and a border together are what
    /// made the old cards look pasted on.
    static let surfaceBorder = dynamic(
        light: NSColor(srgbRed: 0.08, green: 0.12, blue: 0.20, alpha: 0.11),
        dark:  NSColor(white: 1, alpha: 0.18)
    )

    /// What every translucent surface becomes under Accessibility → Reduce transparency.
    static let opaqueSurface = dynamic(
        light: NSColor(srgbRed: 0.965, green: 0.975, blue: 0.990, alpha: 1),
        dark:  NSColor(srgbRed: 0.090, green: 0.108, blue: 0.155, alpha: 1)
    )

    static let separator = dynamic(
        light: NSColor(srgbRed: 0.08, green: 0.12, blue: 0.20, alpha: 0.10),
        dark:  NSColor(white: 1, alpha: 0.10)
    )

    /// The fill behind a message from the other person.
    ///
    /// A flat `primary.opacity(0.09)` reads on a dark ground and all but disappears on a
    /// light one, which left incoming bubbles shapeless.
    static let incomingBubble = dynamic(
        light: NSColor(srgbRed: 0.06, green: 0.09, blue: 0.16, alpha: 0.10),
        dark:  NSColor(white: 1, alpha: 0.11)
    )

    /// Padding and stack spacing, so a layout is described in steps rather than in whatever
    /// number looked right that afternoon. The old file had none, and the call sites drifted
    /// across 5, 6, 7, 8, 9, 10, 12, 14, 18, 20, 22, 24, 28 and 36.
    enum Spacing {
        static let xs: CGFloat = 4
        static let s: CGFloat = 8
        static let m: CGFloat = 12
        static let l: CGFloat = 16
        static let xl: CGFloat = 24
        static let xxl: CGFloat = 32
    }

    /// Radii for *free-standing* shapes. Anything nested inside another rounded container
    /// should use `ConcentricRectangle(corners: .concentric)` instead, so the inner curve is
    /// derived from the outer one rather than guessed at.
    enum Radius {
        static let small: CGFloat = 10
        static let medium: CGFloat = 14
        static let large: CGFloat = 20
    }

    static func batteryIcon(_ level: Int) -> String {
        switch level {
        case ..<15:  return "battery.25"
        case ..<50:  return "battery.50"
        case ..<85:  return "battery.75"
        default:     return "battery.100"
        }
    }

    /// Sidebar timestamps: a time for today, a word for yesterday, a date beyond that.
    /// A relative style ("2 hours ago") reads worse in a narrow column and re-renders
    /// every minute for no gain.
    static func shortStamp(_ date: Date, calendar: Calendar = .current) -> String {
        if calendar.isDateInToday(date) {
            return date.formatted(date: .omitted, time: .shortened)
        }
        if calendar.isDateInYesterday(date) { return "Yesterday" }
        return date.formatted(.dateTime.month(.abbreviated).day())
    }

    /// Android package name → something a person recognises, for the rare thread whose
    /// notifications never carried an app label.
    static func appName(_ pkg: String, fallback: String) -> String {
        fallback.isEmpty ? (pkg.split(separator: ".").last.map(String.init) ?? pkg) : fallback
    }
}

// MARK: - Surfaces

/// A block of grouped content: a fill, a radius, and nothing else.
///
/// No border and no shadow, deliberately. Those were the two things making every card in
/// this app look like it had been dropped on top of the window rather than built into it.
/// The system draws the window and the sidebar; content sits *in* that, one step lighter.
struct GroupedSurface: ViewModifier {
    var cornerRadius: CGFloat = Tenna.Radius.large
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    func body(content: Content) -> some View {
        content.background(
            reduceTransparency ? AnyShapeStyle(Tenna.opaqueSurface)
                               : AnyShapeStyle(.background.secondary),
            in: .rect(cornerRadius: cornerRadius, style: .continuous))
    }
}

/// Liquid Glass, reserved for things that genuinely float above the content: the call
/// banner, the drop overlay, the mirror window's controls. Cards do not get this — a
/// screenful of equally shiny surfaces has no hierarchy left to read.
struct FloatingGlass: ViewModifier {
    var cornerRadius: CGFloat = Tenna.Radius.medium
    var interactive = true

    func body(content: Content) -> some View {
        content.glassEffect(interactive ? .regular.interactive() : .regular,
                            in: .rect(cornerRadius: cornerRadius, style: .continuous))
    }
}

extension View {
    func groupedSurface(cornerRadius: CGFloat = Tenna.Radius.large) -> some View {
        modifier(GroupedSurface(cornerRadius: cornerRadius))
    }

    func floatingGlass(cornerRadius: CGFloat = Tenna.Radius.medium,
                       interactive: Bool = true) -> some View {
        modifier(FloatingGlass(cornerRadius: cornerRadius, interactive: interactive))
    }
}

// MARK: - Cards

/// A titled block of content. Four views used to declare their own private version of this
/// — `DashboardCard`, `CallCard`'s wrapper, `TransferCard`'s, `NowPlayingCard`'s — each with
/// its own padding and its own corner radius.
struct TennaCard<Content: View>: View {
    var title: String?
    var symbol: String?
    var minHeight: CGFloat?
    @ViewBuilder let content: () -> Content

    init(title: String? = nil,
         symbol: String? = nil,
         minHeight: CGFloat? = nil,
         @ViewBuilder content: @escaping () -> Content) {
        self.title = title
        self.symbol = symbol
        self.minHeight = minHeight
        self.content = content
    }

    var body: some View {
        VStack(alignment: .leading, spacing: Tenna.Spacing.m) {
            if let title {
                Label {
                    Text(title)
                } icon: {
                    if let symbol { Image(systemName: symbol) }
                }
                .font(.headline)
                .symbolRenderingMode(.hierarchical)
            }
            content()
        }
        .padding(Tenna.Spacing.l)
        .frame(maxWidth: .infinity, minHeight: minHeight, alignment: .topLeading)
        .groupedSurface()
    }
}

/// A heading, an optional plain-text action beside it, and a divided run of rows below.
/// `CallsView` and `TransfersView` had this construction byte for byte.
struct TennaListCard<Content: View>: View {
    let title: String
    var actionTitle: String?
    var action: (() -> Void)?
    @ViewBuilder let content: () -> Content

    init(_ title: String,
         actionTitle: String? = nil,
         action: (() -> Void)? = nil,
         @ViewBuilder content: @escaping () -> Content) {
        self.title = title
        self.actionTitle = actionTitle
        self.action = action
        self.content = content
    }

    var body: some View {
        VStack(alignment: .leading, spacing: Tenna.Spacing.s) {
            HStack {
                Text(title).font(.headline)
                Spacer()
                if let actionTitle, let action {
                    Button(actionTitle, action: action)
                        .buttonStyle(.plain)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
            VStack(spacing: 0) { content() }
                .padding(.horizontal, Tenna.Spacing.m)
                .padding(.vertical, Tenna.Spacing.xs)
                .groupedSurface()
        }
    }
}

// MARK: - Atoms

/// A symbol at a deliberate size and tint.
///
/// The chip — a filled, bordered rounded square behind the glyph — used to be the only
/// option, and it was applied to every sidebar row and every page header. Twelve tinted
/// blue squares down the left edge of a window is what an Android or web app looks like;
/// a Mac sidebar is bare symbols. The chip is now opt-in, and earns its place only where
/// a single icon is carrying a whole empty state.
struct SurfaceIcon: View {
    enum Style {
        case plain
        case chip
    }

    let symbol: String
    var tint: Color = Tenna.accent
    var size: CGFloat = 42
    var style: Style = .plain

    var body: some View {
        switch style {
        case .plain:
            Image(systemName: symbol)
                .font(.system(size: size * 0.52, weight: .regular))
                .foregroundStyle(tint)
                .symbolRenderingMode(.hierarchical)
                .frame(width: size, height: size)
        case .chip:
            Image(systemName: symbol)
                .font(.system(size: size * 0.40, weight: .semibold))
                .foregroundStyle(tint)
                .frame(width: size, height: size)
                .background(tint.opacity(0.13), in: .rect(cornerRadius: size * 0.32,
                                                          style: .continuous))
        }
    }
}

struct PageHeader: View {
    let title: String
    let subtitle: String
    let symbol: String
    var tint: Color = Tenna.accent

    var body: some View {
        HStack(alignment: .center, spacing: Tenna.Spacing.m) {
            SurfaceIcon(symbol: symbol, tint: tint, size: 40)
            VStack(alignment: .leading, spacing: 3) {
                Text(title)
                    .font(.title2.weight(.semibold))
                Text(subtitle)
                    .font(.callout)
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }
}

/// The system's empty state. This used to be a hand-built card — icon chip, headline,
/// centred prose, its own surface — which is exactly what `ContentUnavailableView` is, only
/// drawn by the app instead of by AppKit.
struct FriendlyEmptyState: View {
    let title: String
    let message: String
    let symbol: String
    var tint: Color = Tenna.accent

    var body: some View {
        ContentUnavailableView {
            Label {
                Text(title)
            } icon: {
                Image(systemName: symbol).foregroundStyle(tint)
            }
        } description: {
            Text(message)
        }
        .frame(maxWidth: .infinity)
    }
}

/// How a piece of connection status wants to be drawn.
///
/// The Device pane is a grouped `Form`, where a row is a label on the left and its value on
/// the right. The menu bar popover has no room for two columns and reads better as a symbol
/// and a sentence. Same facts, two shapes — and they must never disagree, which is why both
/// come out of one view rather than being written twice.
enum TennaRowStyle {
    case status
    case form
}

/// One line of status: a symbol, a sentence, a tint.
///
/// The `fixedSize` is not decoration — without it these truncate to a single line inside a
/// 280pt popover, and the sentence explaining what went wrong is the half that disappears.
///
/// The line cap is not decoration either, and it is the more expensive lesson. `fixedSize`
/// makes a view report the height its text needs *at its ideal width*, and inside a
/// `NavigationSplitView` that width is not yet resolved when the split view measures its
/// panes. A 140-character sentence measured at a near-zero width is a hundred-odd lines
/// tall, and the split view believed it: it sized its panes to 1636pt inside a 640pt
/// window, drawing the sidebar and the transcript entirely above the visible area. The
/// cap bounds that measurement. It is generous enough that nothing here truncates at any
/// width these views are actually drawn at.
struct StatusRow: View {
    let text: String
    let symbol: String
    var tint: Color = .secondary
    var font: Font = .caption

    static let maxLines = 6

    init(_ text: String, symbol: String, tint: Color = .secondary, font: Font = .caption) {
        self.text = text
        self.symbol = symbol
        self.tint = tint
        self.font = font
    }

    var body: some View {
        Label(text, systemImage: symbol)
            .font(font)
            .foregroundStyle(tint)
            .lineLimit(Self.maxLines)
            .fixedSize(horizontal: false, vertical: true)
    }
}

/// A `Form` row: a short name, a short value, and the long sentence behind both as a
/// tooltip. The full sentences ("Connect your phone by USB, or use LAN") are what a person
/// needs when something is wrong and pure noise when nothing is.
struct StatusFormRow: View {
    let name: String
    let value: String
    var detail: String?
    var tint: Color?

    var body: some View {
        LabeledContent(name) {
            Text(value)
                .foregroundStyle(tint ?? .secondary)
                .lineLimit(2)
                .multilineTextAlignment(.trailing)
        }
        .help(detail ?? value)
    }
}

/// Explanatory prose, which wraps rather than truncating. Line-capped for the reason
/// described on `StatusRow`.
struct Caption: View {
    let text: String

    static let maxLines = 8

    init(_ text: String) { self.text = text }

    var body: some View {
        Text(text)
            .font(.caption2)
            .foregroundStyle(.secondary)
            .lineLimit(Self.maxLines)
            .fixedSize(horizontal: false, vertical: true)
    }
}

/// Where this Mac can be reached, in the order the phone will try. Shared because the
/// menu bar and the Device pane must never disagree about it.
struct ReachabilityRows: View {
    @Environment(AppState.self) private var state
    var showHosts = true
    var style: TennaRowStyle = .status

    var body: some View {
        switch style {
        case .status:
            if showHosts {
                StatusRow(hostSentence, symbol: "network")
            }
            StatusRow(state.usbStatus.label,
                      symbol: state.usbStatus.isReady ? "cable.connector" : "wifi",
                      tint: state.usbStatus.isReady ? Tenna.accent : .secondary)
            StatusRow(state.bluetoothStatus.label,
                      symbol: state.bluetoothStatus.isReady ? "wave.3.right" : "wave.3.right.circle",
                      tint: state.bluetoothStatus.isReady ? Tenna.accent : .secondary)

        case .form:
            if showHosts {
                StatusFormRow(name: "Address",
                              value: state.advertisedHosts.isEmpty
                                  ? "Waiting for an address"
                                  : state.advertisedHosts.joined(separator: ", "),
                              detail: hostSentence,
                              tint: state.advertisedHosts.isEmpty ? .secondary : .primary)
            }
            StatusFormRow(name: "USB",
                          value: state.usbStatus.summary,
                          detail: state.usbStatus.label,
                          tint: state.usbStatus.isReady ? Tenna.accent : nil)
            StatusFormRow(name: "Bluetooth",
                          value: state.bluetoothStatus.summary,
                          detail: state.bluetoothStatus.label,
                          tint: state.bluetoothStatus.isReady ? Tenna.accent : nil)
        }
    }

    private var hostSentence: String {
        state.advertisedHosts.isEmpty
            ? "Waiting for a local network address."
            : "Ready on \(state.advertisedHosts.joined(separator: ", "))"
    }
}

/// What the server is doing right now, or that it is doing nothing and waiting.
struct ConnectionAttemptRow: View {
    @Environment(AppState.self) private var state
    var style: TennaRowStyle = .status

    var body: some View {
        switch style {
        case .status:
            if let attempt = state.serverActivity.label {
                StatusRow(attempt,
                          symbol: state.serverActivity.isAttempting
                              ? "arrow.triangle.2.circlepath"
                              : "exclamationmark.triangle",
                          tint: state.serverActivity.isAttempting ? .orange : .red)
            } else {
                StatusRow("Listening for a phone connection…",
                          symbol: "antenna.radiowaves.left.and.right")
            }

        case .form:
            StatusFormRow(name: "Status",
                          value: state.serverActivity.label ?? "Listening",
                          detail: state.serverActivity.label
                              ?? "Listening for a phone connection.",
                          tint: state.serverActivity.isAttempting ? .orange
                                : state.serverActivity.label == nil ? nil : .red)
        }
    }
}

/// Compact tinted pill for transport, battery, or feature status.
struct StatusPill: View {
    let label: String
    var symbol: String?
    var tint: Color = Tenna.accent

    var body: some View {
        HStack(spacing: 5) {
            if let symbol {
                Image(systemName: symbol)
                    .font(.system(size: 11, weight: .semibold))
            }
            Text(label)
                .font(.caption.weight(.semibold))
        }
        .foregroundStyle(tint)
        .padding(.horizontal, 9)
        .padding(.vertical, 4)
        .background(tint.opacity(0.13), in: .capsule)
    }
}

/// Small live-status dot with a subtle halo.
struct StatusDot: View {
    let color: Color
    var size: CGFloat = 8

    var body: some View {
        ZStack {
            Circle()
                .fill(color.opacity(0.22))
                .frame(width: size * 2, height: size * 2)
            Circle()
                .fill(color)
                .frame(width: size, height: size)
        }
    }
}

/// The pairing QR and its copy-to-clipboard escape hatch.
struct PairingCode: View {
    @Environment(AppState.self) private var state
    var size: CGFloat = 200
    @State private var copied = false

    var body: some View {
        VStack(spacing: Tenna.Spacing.s) {
            if let img = QRCode.image(from: state.pairingPayload) {
                Image(nsImage: img)
                    // Nearest-neighbour: a QR is the one image that interpolation makes
                    // measurably harder for a camera to read.
                    .interpolation(.none)
                    .resizable()
                    .frame(width: size, height: size)
                    // Fixed white in both appearances, deliberately: a QR needs its light
                    // modules light and its quiet zone white, or a camera cannot read it.
                    .background(Color.white)
                    .padding(Tenna.Spacing.s)
                    .background(Color.white,
                                in: .rect(cornerRadius: Tenna.Radius.large, style: .continuous))
                    .overlay {
                        RoundedRectangle(cornerRadius: Tenna.Radius.large, style: .continuous)
                            .strokeBorder(Color.black.opacity(0.08), lineWidth: 1)
                    }
            } else {
                Text("Could not generate the pairing code.")
                    .font(.caption)
                    .foregroundStyle(.red)
            }

            Button {
                NSPasteboard.general.clearContents()
                NSPasteboard.general.setString(state.pairingPayload, forType: .string)
                copied = true
                DispatchQueue.main.asyncAfter(deadline: .now() + 2) { copied = false }
            } label: {
                Label(copied ? "Copied" : "Copy pairing code",
                      systemImage: copied ? "checkmark" : "doc.on.doc")
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(.glass)
        }
        .frame(maxWidth: .infinity)
    }
}

/// A thread's picture: the sender's photo when the phone has sent one, the app's icon
/// otherwise, and a tinted monogram when neither has arrived yet.
///
/// The fallback matters more than it looks. Icons are requested only after the message
/// they belong to is already on screen, so the first sighting of any app or contact is
/// always drawn without one.
struct Avatar: View {
    let image: NSImage?
    let monogram: String
    var size: CGFloat = 30

    var body: some View {
        Group {
            if let image {
                Image(nsImage: image)
                    .resizable()
                    .aspectRatio(contentMode: .fill)
            } else {
                Tenna.accent.opacity(0.18)
                    .overlay(
                        Text(monogram)
                            .font(.system(size: size * 0.42, weight: .medium))
                            .foregroundStyle(Tenna.accent)
                    )
            }
        }
        .frame(width: size, height: size)
        .clipShape(.rect(cornerRadius: size * 0.32, style: .continuous))
        .overlay {
            RoundedRectangle(cornerRadius: size * 0.32, style: .continuous)
                .strokeBorder(Tenna.surfaceBorder, lineWidth: 0.7)
        }
    }
}

extension String {
    /// First letter of the first two words — "Sam Whitfield" → "SW", "WhatsApp" → "W".
    var monogram: String {
        let words = split(separator: " ").prefix(2)
        let letters = words.compactMap { $0.first.map(String.init) }
        return letters.isEmpty ? "?" : letters.joined().uppercased()
    }
}
