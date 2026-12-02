import SwiftUI

/// Modern device dashboard: live hero card with connection status, transport & battery
/// pills, quick screen mirroring, active features summary, and clean route diagnostics.
struct DeviceView: View {
    @Environment(AppState.self) private var state
    @State private var showPairingAnyway = false
    @State private var confirmUnpair = false

    var body: some View {
        Group {
            if showPairingAnyway || !state.isPaired {
                pairing
            } else {
                dashboard
            }
        }
        .confirmationDialog("Unpair \(state.pairedDeviceName ?? "your phone")?",
                            isPresented: $confirmUnpair) {
            Button("Unpair", role: .destructive) { state.unpair() }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Tennanova will forget this phone and delete the conversations it "
                 + "mirrored. You will need to scan a new pairing code to reconnect.")
        }
        .navigationTitle(deviceName ?? "Phone")
        .navigationSubtitle(shortStatus)
        .toolbar { toolbar }
    }

    // MARK: Toolbar

    @ToolbarContentBuilder
    private var toolbar: some ToolbarContent {
        ToolbarItem(placement: .primaryAction) {
            Button {
                state.beginMirroring()
            } label: {
                Label("Mirror Phone", systemImage: "play.rectangle")
            }
            .disabled(!state.supportsMirroring || !state.mirror.canMirror)
            .help(mirrorDescription)
        }

        ToolbarSpacer(.fixed, placement: .primaryAction)

        ToolbarItem(placement: .primaryAction) {
            Menu {
                Button("Show Pairing Code") { showPairingAnyway = true }
                SettingsLink { Label("Settings…", systemImage: "gear") }
                if state.isPaired {
                    Divider()
                    Button("Unpair This Phone…", role: .destructive) { confirmUnpair = true }
                }
            } label: {
                Label("Device Actions", systemImage: "ellipsis")
            }
        }
    }

    // MARK: Dashboard

    private var dashboard: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Tenna.Spacing.l) {
                heroCard

                if state.status.isConnected {
                    featuresCard
                }

                connectionCard
            }
            .padding(Tenna.Spacing.xl)
            .frame(maxWidth: 680)
            .frame(maxWidth: .infinity, alignment: .center)
        }
    }

    private var heroCard: some View {
        let dotColor: Color = state.status.isConnected
            ? Tenna.connected
            : state.serverActivity.isAttempting ? .orange : .secondary

        return VStack(alignment: .leading, spacing: Tenna.Spacing.m) {
            HStack(alignment: .center, spacing: Tenna.Spacing.m) {
                SurfaceIcon(
                    symbol: state.status.isConnected ? "iphone.radiowaves.left.and.right" : "iphone",
                    tint: state.status.isConnected ? Tenna.connected : Tenna.accent,
                    size: 48,
                    style: .chip
                )

                VStack(alignment: .leading, spacing: 3) {
                    HStack(spacing: 8) {
                        Text(deviceName ?? "Paired Phone")
                            .font(.title2.weight(.semibold))
                            .lineLimit(1)
                        StatusDot(color: dotColor, size: 7)
                    }
                    Text(heroSubtitle)
                        .font(.callout)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }

                Spacer(minLength: 8)

                if state.status.isConnected && state.supportsMirroring {
                    Button {
                        state.beginMirroring()
                    } label: {
                        Label("Mirror Phone", systemImage: "play.rectangle.fill")
                    }
                    .buttonStyle(.glassProminent)
                    .controlSize(.large)
                    .disabled(!state.mirror.canMirror)
                    .help(mirrorDescription)
                }
            }

            HStack(spacing: Tenna.Spacing.s) {
                if state.status.isConnected {
                    StatusPill(
                        label: transportLabel,
                        symbol: transportSymbol,
                        tint: Tenna.connected
                    )
                    if let battery = state.battery {
                        StatusPill(
                            label: "\(battery)%\(state.charging ? " Charging" : "")",
                            symbol: state.charging ? "battery.100.bolt" : Tenna.batteryIcon(battery),
                            tint: battery < 15 ? .red : .secondary
                        )
                    }
                } else {
                    StatusPill(
                        label: state.serverActivity.label ?? "Waiting for phone",
                        symbol: state.serverActivity.isAttempting
                            ? "arrow.triangle.2.circlepath"
                            : "antenna.radiowaves.left.and.right",
                        tint: state.serverActivity.isAttempting ? .orange : .secondary
                    )
                }

                if let transfer = state.lastTransferStatus, state.status.isConnected {
                    StatusPill(
                        label: transfer,
                        symbol: "doc.on.clipboard",
                        tint: Tenna.accent
                    )
                }
            }
        }
        .padding(Tenna.Spacing.l)
        .frame(maxWidth: .infinity, alignment: .leading)
        .groupedSurface()
    }

    private var featuresCard: some View {
        TennaCard(title: "Active Features", symbol: "sparkles") {
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 180), spacing: Tenna.Spacing.s)],
                      alignment: .leading,
                      spacing: Tenna.Spacing.s) {
                FeatureTile(
                    title: state.supportsImageClipboard ? "Text & Image Clipboard" : "Text Clipboard",
                    symbol: "doc.on.clipboard",
                    available: true
                )
                FeatureTile(
                    title: "Notification Replies",
                    symbol: "bell.badge",
                    available: true
                )
                FeatureTile(
                    title: "Call Controls",
                    symbol: "phone",
                    available: state.supportsCalls
                )
                FeatureTile(
                    title: "File Transfer",
                    symbol: "folder",
                    available: state.supportsFileTransfer
                )
                FeatureTile(
                    title: "Screen Mirroring",
                    symbol: "rectangle.on.rectangle",
                    available: state.supportsMirroring && state.mirror.canMirror
                )
                FeatureTile(
                    title: "Media Controls",
                    symbol: "music.note",
                    available: state.supportsMedia
                )
            }
        }
    }

    private var connectionCard: some View {
        TennaCard(title: "Connection Routes", symbol: "network") {
            VStack(spacing: Tenna.Spacing.s) {
                if !state.status.isConnected {
                    ConnectionAttemptRow(style: .form)
                    Divider()
                }
                ReachabilityRows(style: .form)
            }
            if !state.status.isConnected {
                Divider().padding(.vertical, 2)
                HStack(alignment: .center, spacing: Tenna.Spacing.m) {
                    Caption("Make sure both devices are on the same Wi-Fi, near each other for Bluetooth, or connected by USB.")
                    Spacer(minLength: 0)
                    Button("Show Pairing Code") { showPairingAnyway = true }
                        .buttonStyle(.glass)
                }
            }
        }
    }

    // MARK: Pairing

    private var pairing: some View {
        ScrollView {
            VStack(spacing: Tenna.Spacing.l) {
                SurfaceIcon(symbol: "qrcode.viewfinder", size: 56, style: .chip)
                VStack(spacing: Tenna.Spacing.xs) {
                    Text("Scan with Tennanova on your phone")
                        .font(.title3.weight(.semibold))
                    Text("The code securely introduces this Mac and your phone.")
                        .font(.callout)
                        .foregroundStyle(.secondary)
                }

                PairingCode(size: 240)
                    .frame(maxWidth: 290)

                VStack(alignment: .leading, spacing: Tenna.Spacing.s) {
                    PairingStep(number: 1, text: "Open Tennanova on Android.")
                    PairingStep(number: 2, text: "Tap Scan pairing code.")
                    PairingStep(number: 3, text: "Approve the one-time setup prompts.")
                }
                .frame(maxWidth: 380, alignment: .leading)

                VStack(alignment: .leading, spacing: Tenna.Spacing.s) {
                    ConnectionAttemptRow()
                    ReachabilityRows()
                }
                .frame(maxWidth: 380, alignment: .leading)

                if state.isPaired {
                    Button("Back to Device") { showPairingAnyway = false }
                        .buttonStyle(.glass)
                }
            }
            .padding(Tenna.Spacing.xl)
            .frame(maxWidth: 500)
            .groupedSurface()
            .padding(Tenna.Spacing.xl)
            .frame(maxWidth: .infinity, alignment: .center)
        }
    }

    // MARK: Derived text

    private var deviceName: String? {
        state.pairedDevice?.name ?? state.pairedDeviceName
    }

    private var heroSubtitle: String {
        if let device = state.pairedDevice {
            var parts: [String] = []
            if let model = device.model, model != device.name { parts.append(model) }
            if let sdk = device.androidSdk { parts.append("Android \(Self.androidVersion(sdk: sdk))") }
            if !parts.isEmpty { return parts.joined(separator: " · ") }
        }
        return shortStatus
    }

    private var transportLabel: String {
        switch state.connectionTransport {
        case .bluetooth: return "Bluetooth"
        case .usb:       return "USB"
        default:         return "Wi-Fi"
        }
    }

    private var transportSymbol: String {
        switch state.connectionTransport {
        case .bluetooth: return "wave.3.right"
        case .usb:       return "cable.connector"
        default:         return "wifi"
        }
    }

    private var shortStatus: String {
        switch state.status {
        case .connected:
            return state.connectionTransport == .bluetooth
                ? "Connected over Bluetooth"
                : state.connectionTransport == .usb ? "Connected by USB" : "Connected over Wi-Fi"
        case .starting:         return "Starting…"
        case .failed(let why):  return why
        case .waitingForPhone:
            return state.serverActivity.label
                ?? (state.isPaired ? "Waiting for this phone" : "No phone paired yet")
        }
    }

    static func androidVersion(sdk: Int) -> String {
        switch sdk {
        case 33: return "13"
        case 34: return "14"
        case 35: return "15"
        case 36: return "16"
        default: return "API \(sdk)"
        }
    }

    private var mirrorDescription: String {
        if !state.supportsMirroring {
            return "Update Tennanova on your phone to add screen mirroring."
        }
        if !state.mirror.canMirror {
            return "Screen video needs local Wi-Fi or USB; Bluetooth carries everything except mirroring."
        }
        return "View and control your phone in a separate window. Android asks for capture approval every time."
    }
}

private struct FeatureTile: View {
    let title: String
    let symbol: String
    let available: Bool

    var body: some View {
        HStack(spacing: Tenna.Spacing.s) {
            Image(systemName: available ? symbol : "minus.circle")
                .font(.system(size: 13, weight: .semibold))
                .foregroundStyle(available ? AnyShapeStyle(Tenna.accent) : AnyShapeStyle(.tertiary))
                .frame(width: 24, height: 24)
                .background(
                    (available ? Tenna.accent : Color.secondary).opacity(0.11),
                    in: .rect(cornerRadius: 7, style: .continuous)
                )
            Text(title)
                .font(.callout)
                .foregroundStyle(available ? .primary : .secondary)
                .lineLimit(1)
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 8)
        .background(.background.tertiary.opacity(0.6),
                    in: .rect(cornerRadius: Tenna.Radius.small, style: .continuous))
    }
}

private struct PairingStep: View {
    let number: Int
    let text: String

    var body: some View {
        HStack(spacing: Tenna.Spacing.s) {
            Text("\(number)")
                .font(.caption.weight(.bold))
                .foregroundStyle(Tenna.accent)
                .frame(width: 22, height: 22)
                .background(Tenna.accent.opacity(0.13), in: .circle)
            Text(text).font(.callout)
        }
    }
}
