import SwiftUI

/// Pairing, reachability, battery and capabilities, as a Mac settings pane rather than a
/// grid of cards.
///
/// This used to be a `LazyVGrid` of five bordered, drop-shadowed cards on a painted
/// gradient, with the primary action ("Mirror Phone") buried inside one of them and the
/// battery printed twice. It is now a grouped `Form` — the shape System Settings and every
/// first-party info pane uses — with the actions in the window's toolbar where a Mac user
/// looks for them. Connection machinery stays in `AppState`; this view only gives that
/// state hierarchy.
struct DeviceView: View {
    @Environment(AppState.self) private var state
    @State private var showPairingAnyway = false
    @State private var confirmUnpair = false

    var body: some View {
        Group {
            if showPairingAnyway || !state.isPaired {
                pairing
            } else {
                form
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

    /// The two actions that used to sit in a footer row and inside a card. `ToolbarSpacer`
    /// splits them into two glass groups — primary action, then overflow — which is how
    /// Tahoe separates "the thing you came here to do" from "everything else".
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

    // MARK: Connected / waiting

    private var form: some View {
        Form {
            if state.status.isConnected {
                Section("Connection") {
                    ReachabilityRows(style: .form)
                    if let transfer = state.lastTransferStatus {
                        StatusFormRow(name: "Last transfer", value: transfer)
                    }
                }

                Section("Phone") { phoneRows }

                Section {
                    CapabilityRow(state.supportsImageClipboard
                                  ? "Clipboard, including images" : "Clipboard, text only",
                                  symbol: "doc.on.clipboard", available: true)
                    CapabilityRow("Notification replies", symbol: "bell.badge", available: true)
                    CapabilityRow("Call controls", symbol: "phone", available: state.supportsCalls)
                    CapabilityRow("File transfer", symbol: "folder",
                                  available: state.supportsFileTransfer)
                    CapabilityRow("Screen mirroring", symbol: "rectangle.on.rectangle",
                                  available: state.supportsMirroring)
                } header: {
                    Text("Features")
                } footer: {
                    Caption(mirrorDescription)
                }
            } else {
                Section("Connection") {
                    ConnectionAttemptRow(style: .form)
                    ReachabilityRows(style: .form)
                }

                Section {
                    Caption("Your phone must be able to reach one of the routes above. Some "
                            + "networks block device-to-device traffic; USB or the phone's "
                            + "hotspot gets around that.")
                    Button("Show Pairing Code") { showPairingAnyway = true }
                } header: {
                    Text("If it stays offline")
                }
            }
        }
        .formStyle(.grouped)
    }

    @ViewBuilder
    private var phoneRows: some View {
        if let battery = state.battery {
            StatusFormRow(name: "Battery",
                          value: "\(battery)%\(state.charging ? " — charging" : "")",
                          tint: battery < 15 ? .red : nil)
        }
        if let device = state.pairedDevice {
            if let model = device.model, model != device.name {
                StatusFormRow(name: "Model", value: model, tint: .primary)
            }
            if let sdk = device.androidSdk {
                StatusFormRow(name: "Android",
                              value: Self.androidVersion(sdk: sdk),
                              detail: "API level \(sdk)",
                              tint: .primary)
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

                PairingCode(size: 250)
                    .frame(maxWidth: 300)

                VStack(alignment: .leading, spacing: Tenna.Spacing.s) {
                    PairingStep(number: 1, text: "Open Tennanova on Android.")
                    PairingStep(number: 2, text: "Choose Scan pairing code.")
                    PairingStep(number: 3, text: "Approve the one-time Android setup prompts.")
                }
                .frame(maxWidth: 420, alignment: .leading)

                VStack(alignment: .leading, spacing: Tenna.Spacing.s) {
                    ConnectionAttemptRow()
                    ReachabilityRows()
                }
                .frame(maxWidth: 420, alignment: .leading)

                if state.isPaired {
                    Button("Back to Device") { showPairingAnyway = false }
                        .buttonStyle(.glass)
                }
            }
            .padding(Tenna.Spacing.xl)
            .frame(maxWidth: 520)
            .groupedSurface()
            .padding(Tenna.Spacing.xl)
            .frame(maxWidth: .infinity, alignment: .center)
        }
    }

    // MARK: Derived text

    private var deviceName: String? {
        state.pairedDevice?.name ?? state.pairedDeviceName
    }

    private var shortStatus: String {
        switch state.status {
        case .connected:
            return state.connectionTransport == .bluetooth
                ? "Connected over Bluetooth" : "Connected and ready"
        case .starting:         return "Starting…"
        case .failed(let why):  return why
        case .waitingForPhone:
            return state.serverActivity.label
                ?? (state.isPaired ? "Waiting for this phone" : "No phone paired yet")
        }
    }

    /// The phone reports an API level, not a platform version, and "Android 36" is not a
    /// thing that exists. Known levels get their real version; anything newer than this
    /// table says so honestly rather than guessing.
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

/// One thing this pairing supports, or does not.
///
/// There used to be a green `checkmark.circle.fill` in a trailing column against every
/// available row. Five green ticks in a stack reads as a feature-comparison chart on a
/// marketing page, not as the state of a device: the tick told you nothing the row's own
/// presence did not. Absence is now the only thing marked.
private struct CapabilityRow: View {
    let text: String
    let symbol: String
    let available: Bool

    init(_ text: String, symbol: String, available: Bool) {
        self.text = text
        self.symbol = symbol
        self.available = available
    }

    var body: some View {
        Label {
            HStack(spacing: Tenna.Spacing.s) {
                Text(text)
                Spacer(minLength: 0)
                if !available {
                    Text("Unavailable")
                        .font(.caption)
                        .foregroundStyle(.tertiary)
                }
            }
        } icon: {
            Image(systemName: available ? symbol : "minus.circle")
                .foregroundStyle(available ? AnyShapeStyle(Tenna.accent)
                                           : AnyShapeStyle(.tertiary))
        }
        .foregroundStyle(available ? AnyShapeStyle(.primary) : AnyShapeStyle(.secondary))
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
