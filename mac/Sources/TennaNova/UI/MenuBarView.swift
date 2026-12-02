import SwiftUI

/// Compact, modern menu bar popover with live status, transport/battery pills,
/// quick mirroring, and recent clipboard/message activity.
struct MenuBarView: View {
    @Environment(AppState.self) private var state
    @Environment(\.openWindow) private var openWindow

    var body: some View {
        VStack(alignment: .leading, spacing: Tenna.Spacing.m) {
            header

            if let call = state.calls.current {
                liveCall(call)
                    .padding(Tenna.Spacing.m)
                    .groupedSurface(cornerRadius: Tenna.Radius.medium)
            }

            if let media = state.media.current {
                nowPlaying(media)
                    .padding(Tenna.Spacing.m)
                    .groupedSurface(cornerRadius: Tenna.Radius.medium)
            }

            if state.status.isConnected {
                connectedSection
            } else {
                waitingBody
                    .padding(Tenna.Spacing.m)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .groupedSurface(cornerRadius: Tenna.Radius.medium)
            }

            actionButtons

            Divider()

            HStack(spacing: Tenna.Spacing.m) {
                if state.isPaired {
                    Button("Unpair") { state.unpair() }
                        .buttonStyle(.plain)
                        .foregroundStyle(.secondary)
                }
                SettingsLink()
                    .buttonStyle(.plain)
                    .foregroundStyle(.secondary)
                Spacer()
                Button("Quit") { NSApplication.shared.terminate(nil) }
                    .buttonStyle(.plain)
                    .foregroundStyle(.secondary)
            }
            .font(.caption)
        }
        .padding(Tenna.Spacing.l)
        .frame(width: 316)
    }

    // MARK: Header

    private var header: some View {
        let dotColor: Color = state.status.isConnected
            ? Tenna.connected
            : state.serverActivity.isAttempting ? .orange : .secondary

        return HStack(spacing: Tenna.Spacing.m) {
            SurfaceIcon(
                symbol: state.status.isConnected ? "iphone.radiowaves.left.and.right" : "iphone.slash",
                tint: state.status.isConnected ? Tenna.connected : .secondary,
                size: 36,
                style: .chip
            )
            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 6) {
                    Text(state.pairedDevice?.name ?? state.pairedDeviceName ?? "Tennanova")
                        .font(.headline)
                        .lineLimit(1)
                    StatusDot(color: dotColor, size: 6)
                }
                Text(headerStatus)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            Spacer(minLength: 0)
            if state.history.totalUnread > 0 {
                UnreadBadge(count: state.history.totalUnread)
            }
        }
    }

    private var headerStatus: String {
        if state.status.isConnected {
            switch state.connectionTransport {
            case .bluetooth: return "Connected · Bluetooth"
            case .usb:       return "Connected · USB"
            default:         return "Connected · Wi-Fi"
            }
        }
        if let attempt = state.serverActivity.label { return attempt }
        return state.isPaired ? "Waiting for phone" : "Not paired yet"
    }

    // MARK: Connected

    @ViewBuilder
    private var connectedSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 6) {
                StatusPill(
                    label: transportName,
                    symbol: transportSymbol,
                    tint: Tenna.connected
                )
                if let battery = state.battery {
                    StatusPill(
                        label: "\(battery)%\(state.charging ? " · Charging" : "")",
                        symbol: state.charging ? "battery.100.bolt" : Tenna.batteryIcon(battery),
                        tint: battery < 15 ? .red : .secondary
                    )
                }
                Spacer(minLength: 0)
            }

            if let transfer = state.lastTransferStatus {
                StatusRow(transfer, symbol: "doc.on.clipboard", tint: Tenna.accent)
            }
            if let latest = state.history.threads.first, let message = latest.latest {
                StatusRow("\(latest.title): \(message.body)", symbol: "bubble.left")
            }
        }
        .padding(Tenna.Spacing.m)
        .frame(maxWidth: .infinity, alignment: .leading)
        .groupedSurface(cornerRadius: Tenna.Radius.medium)
    }

    private var transportName: String {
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

    // MARK: Actions

    @ViewBuilder
    private var actionButtons: some View {
        if state.status.isConnected && state.supportsMirroring {
            HStack(spacing: Tenna.Spacing.s) {
                Button {
                    openWindow(id: AppScene.mainWindow)
                    NSApp.activate(ignoringOtherApps: true)
                } label: {
                    Label("Open", systemImage: "macwindow")
                        .frame(maxWidth: .infinity)
                }
                .keyboardShortcut(.defaultAction)
                .controlSize(.large)
                .buttonStyle(.glassProminent)

                Button {
                    state.beginMirroring()
                } label: {
                    Label("Mirror", systemImage: "play.rectangle")
                        .frame(maxWidth: .infinity)
                }
                .controlSize(.large)
                .buttonStyle(.glass)
                .disabled(!state.mirror.canMirror)
            }
        } else {
            Button {
                openWindow(id: AppScene.mainWindow)
                NSApp.activate(ignoringOtherApps: true)
            } label: {
                Label(state.isPaired ? "Open Tennanova" : "Pair a phone…",
                      systemImage: state.isPaired ? "macwindow" : "qrcode")
                    .frame(maxWidth: .infinity)
            }
            .keyboardShortcut(.defaultAction)
            .controlSize(.large)
            .buttonStyle(.glassProminent)
        }
    }

    // MARK: Live Call & Media

    @ViewBuilder
    private func liveCall(_ call: MirroredCall) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 8) {
                Avatar(image: state.icons[call.avatarHash] ?? state.icons[call.iconHash],
                       monogram: call.title.monogram, size: 28)
                VStack(alignment: .leading, spacing: 1) {
                    Text(call.title).fontWeight(.semibold).lineLimit(1)
                    CallStatusLine(call: call)
                }
                Spacer(minLength: 0)
            }
            HStack(spacing: 8) {
                if call.canAnswer {
                    Button {
                        state.perform(.answer, on: call)
                    } label: {
                        Label("Answer", systemImage: "phone.fill")
                            .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.glassProminent)
                    .tint(.green)
                }
                if call.canDecline {
                    Button(role: .destructive) {
                        state.perform(.decline, on: call)
                    } label: {
                        Label("Decline", systemImage: "phone.down.fill")
                            .frame(maxWidth: .infinity)
                    }
                }
                if call.canHangUp {
                    Button(role: .destructive) {
                        state.perform(.hangup, on: call)
                    } label: {
                        Label("Hang up", systemImage: "phone.down.fill")
                            .frame(maxWidth: .infinity)
                    }
                }
            }
            Caption("Audio stays on your phone.")
        }
    }

    private func nowPlaying(_ media: MirroredMedia) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 10) {
                MediaArtwork(artwork: state.icons[media.artworkHash],
                             appIcon: state.icons[media.appIconHash],
                             size: 46)
                VStack(alignment: .leading, spacing: 2) {
                    Text(media.displayTitle)
                        .fontWeight(.semibold)
                        .lineLimit(1)
                    Text(media.displaySubtitle)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                    Text(media.appLabel)
                        .font(.caption2)
                        .foregroundStyle(.tertiary)
                        .lineLimit(1)
                }
                Spacer(minLength: 0)
            }
            MediaTransportControls(media: media)
            if let failure = media.failure {
                StatusRow(failure, symbol: "exclamationmark.triangle.fill", tint: .red)
            }
        }
    }

    private var waitingBody: some View {
        VStack(alignment: .leading, spacing: 8) {
            ConnectionAttemptRow()
            ReachabilityRows()
        }
    }
}
