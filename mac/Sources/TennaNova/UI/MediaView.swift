import SwiftUI
import AppKit

struct MediaView: View {
    @Environment(AppState.self) private var state

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Tenna.Spacing.xl) {
                PageHeader(title: "Media",
                           subtitle: "Control what is playing on your phone.",
                           symbol: "music.note")

                if let media = state.media.current {
                    NowPlayingCard(media: media)
                        .id(media.sessionId)
                } else {
                    empty
                }

                Caption("Playback and audio stay on your phone. Tennanova sends only "
                        + "the controls this player says it supports.")
            }
            .padding(Tenna.Spacing.xl)
            .frame(maxWidth: 820, alignment: .leading)
            .frame(maxWidth: .infinity, alignment: .center)
        }
        .navigationTitle("Media")
    }

    @ViewBuilder
    private var empty: some View {
        if !state.status.isConnected {
            FriendlyEmptyState(title: "Waiting for your phone",
                               message: "Media controls use the same secure connection. "
                                        + "They will return when your phone reconnects.",
                               symbol: "iphone.slash")
        } else if !state.supportsMedia {
            FriendlyEmptyState(title: "Media controls need an update",
                               message: "Install a newer Tennanova build on your Android "
                                        + "phone to control its playback here.",
                               symbol: "exclamationmark.triangle",
                               tint: .orange)
        } else {
            FriendlyEmptyState(title: "Nothing is playing",
                               message: "Start music, a podcast or another media app on "
                                        + "your phone and its controls will appear here.",
                               symbol: "music.note")
        }
    }
}

private struct NowPlayingCard: View {
    @Environment(AppState.self) private var state
    let media: MirroredMedia

    var body: some View {
        VStack(spacing: Tenna.Spacing.xl) {
            MediaArtwork(
                artwork: state.icons[media.artworkHash],
                appIcon: state.icons[media.appIconHash],
                size: 280
            )

            VStack(spacing: 5) {
                Text(media.displayTitle)
                    .font(.title2.weight(.semibold))
                    .lineLimit(2)
                    .multilineTextAlignment(.center)
                if let artist = media.artist {
                    Text(artist)
                        .font(.title3)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                if let album = media.album, album != media.artist {
                    Text(album)
                        .font(.callout)
                        .foregroundStyle(.tertiary)
                        .lineLimit(1)
                }
                Label(media.appLabel, systemImage: "iphone")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .padding(.top, 3)
            }

            MediaTimeline(media: media)

            MediaTransportControls(media: media, large: true)

            if let failure = media.failure {
                StatusRow(failure,
                          symbol: "exclamationmark.triangle.fill",
                          tint: .red)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        .padding(Tenna.Spacing.xl)
        .frame(maxWidth: .infinity)
        .groupedSurface()
    }
}

private struct MediaTimeline: View {
    @Environment(AppState.self) private var state
    let media: MirroredMedia
    @State private var seeking = false
    @State private var seekValue = 0.0

    var body: some View {
        if let duration = media.durationMs, duration > 0,
           media.positionMs != nil {
            TimelineView(.periodic(from: media.receivedAt, by: 1)) { context in
                let live = Double(media.position(at: context.date) ?? 0)
                    .clamped(to: 0...Double(duration))
                let shown = seeking ? seekValue : live

                VStack(spacing: 5) {
                    Slider(
                        value: Binding(
                            get: { shown },
                            set: { seekValue = $0 }
                        ),
                        in: 0...Double(duration),
                        onEditingChanged: { editing in
                            if editing {
                                seekValue = live
                                seeking = true
                            } else {
                                let target = Int64(seekValue.rounded())
                                    .clamped(to: 0...duration)
                                seeking = false
                                state.performMedia(.seek, positionMs: target)
                            }
                        }
                    )
                    .disabled(!media.canSeek)
                    .tint(Tenna.accent)
                    .accessibilityLabel("Playback position")
                    .accessibilityValue(Self.time(Int64(shown)))

                    HStack {
                        Text(Self.time(Int64(shown)))
                        Spacer()
                        Text("−(Self.time(max(0, duration - Int64(shown))))")
                    }
                    .font(.caption.monospacedDigit())
                    .foregroundStyle(.secondary)
                }
            }
        } else {
            Text(media.playback == .buffering ? "Buffering…" : "No seekable timeline")
                .font(.caption)
                .foregroundStyle(.secondary)
        }
    }

    static func time(_ milliseconds: Int64) -> String {
        let seconds = max(0, milliseconds / 1_000)
        if seconds >= 3_600 {
            return String(format: "%d:%02d:%02d", seconds / 3_600,
                          (seconds / 60) % 60, seconds % 60)
        }
        return String(format: "%d:%02d", seconds / 60, seconds % 60)
    }
}

/// Used by both the full pane and the compact menu-bar card.
struct MediaTransportControls: View {
    @Environment(AppState.self) private var state
    let media: MirroredMedia
    var large = false

    var body: some View {
        HStack(spacing: large ? 18 : 10) {
            transportButton("backward.end.fill", label: "Previous",
                            enabled: media.canPrevious) {
                state.performMedia(.previous)
            }

            Button {
                if media.isPlaying {
                    state.performMedia(.pause)
                } else {
                    state.performMedia(.play)
                }
            } label: {
                Image(systemName: media.isPlaying ? "pause.fill" : "play.fill")
                    .font(large ? .title2 : .body)
                    .frame(width: large ? 58 : 38, height: large ? 44 : 32)
            }
            .buttonStyle(.plain)
            .foregroundStyle(.white)
            .background(Tenna.accentFill, in: .capsule)
            .disabled(media.isPlaying ? !media.canPause : !media.canPlay)
            .opacity((media.isPlaying ? media.canPause : media.canPlay) ? 1 : 0.45)
            .accessibilityLabel(media.isPlaying ? "Pause" : "Play")

            transportButton("forward.end.fill", label: "Next", enabled: media.canNext) {
                state.performMedia(.next)
            }
        }
        .frame(maxWidth: .infinity)
    }

    private func transportButton(
        _ symbol: String,
        label: String,
        enabled: Bool,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            Image(systemName: symbol)
                .font(large ? .title3 : .callout)
                .frame(width: large ? 48 : 34, height: large ? 40 : 30)
        }
        .buttonStyle(.plain)
        .foregroundStyle(enabled ? .primary : .tertiary)
        .disabled(!enabled)
        .accessibilityLabel(label)
    }
}

struct MediaArtwork: View {
    let artwork: NSImage?
    let appIcon: NSImage?
    let size: CGFloat

    var body: some View {
        Group {
            if let image = artwork ?? appIcon {
                Image(nsImage: image)
                    .resizable()
                    .aspectRatio(contentMode: .fill)
            } else {
                Image(systemName: "music.note")
                    .font(.system(size: size * 0.32, weight: .semibold))
                    .foregroundStyle(Tenna.accent)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .background(Tenna.accent.opacity(0.12))
            }
        }
        .frame(width: size, height: size)
        .clipShape(.rect(cornerRadius: size * 0.09, style: .continuous))
        .overlay {
            RoundedRectangle(cornerRadius: size * 0.09, style: .continuous)
                .strokeBorder(.white.opacity(0.12), lineWidth: 0.8)
        }
        .shadow(color: .black.opacity(0.16), radius: size * 0.05, y: size * 0.025)
    }
}

private extension Comparable {
    func clamped(to range: ClosedRange<Self>) -> Self {
        min(max(self, range.lowerBound), range.upperBound)
    }
}
