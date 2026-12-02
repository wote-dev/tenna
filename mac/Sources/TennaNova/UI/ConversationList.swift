import SwiftUI
import AppKit

/// Which of the two inboxes a thread belongs to.
///
/// This used to drive a segmented switch pinned above the list, with the unread counts
/// written into the segment labels — "Messages (21)". A full-width pill wearing its own
/// parentheses is not something macOS puts in a sidebar, and it made the two lists
/// mutually exclusive: a notification could not be glanced at without hiding the
/// conversations. They are two collapsible sections now, the way Mail arranges mailboxes,
/// so the reason the split exists — a day of deliveries pushing conversations off the
/// bottom — is answered by collapsing Notifications rather than by hiding Messages.
enum InboxTab: Hashable, CaseIterable {
    case messages
    case notifications

    var title: String {
        switch self {
        case .messages:      return "Messages"
        case .notifications: return "Notifications"
        }
    }
}

/// Pure search decision so filtering stays predictable and testable independently of UI.
enum InboxFilter {
    static func matches(_ thread: ConversationThread, query: String) -> Bool {
        let needle = normalized(query)
        guard !needle.isEmpty else { return true }

        let fields = [
            thread.title,
            thread.preview,
            thread.appLabel,
            thread.pkg,
            thread.smsAddress ?? ""
        ]
        return fields.contains { normalized($0).contains(needle) }
    }

    static func apply(_ threads: [ConversationThread], query: String) -> [ConversationThread] {
        threads.filter { matches($0, query: query) }
    }

    static func apply(tab: InboxTab,
                      messages: [ConversationThread],
                      notifications: [ConversationThread],
                      query: String) -> [ConversationThread] {
        apply(tab == .messages ? messages : notifications, query: query)
    }

    private static func normalized(_ value: String) -> String {
        value.folding(options: [.caseInsensitive, .diacriticInsensitive], locale: .current)
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }
}

/// The sidebar: the phone and calls pinned at the top, then one of the two inboxes.
///
/// The split between messages and notifications is not a new judgement — it is the one
/// the notifications themselves already carry. See `ConversationThread.isChat`.
///
/// `ConversationLog` sorts and counts; this only draws.
struct ConversationList: View {
    @Environment(AppState.self) private var state
    @Binding var selection: SidebarItem?
    let searchRequest: Int
    let compose: () -> Void
    @State private var showMessages = true
    @State private var showNotifications = true
    @State private var searchText = ""
    @FocusState private var searchFocused: Bool

    private func rows(_ tab: InboxTab) -> [ConversationThread] {
        InboxFilter.apply(tab: tab,
                          messages: state.history.conversations,
                          notifications: state.history.alerts,
                          query: searchText)
    }

    var body: some View {
        List(selection: $selection) {
            Section {
                deviceRow.tag(SidebarItem.device)
                callsRow.tag(SidebarItem.calls)
                mediaRow.tag(SidebarItem.media)
                filesRow.tag(SidebarItem.files)
            }

            if rows(.messages).isEmpty && rows(.notifications).isEmpty {
                Section { sidebarEmpty }
            } else {
                inbox(.messages, isExpanded: $showMessages,
                      unread: state.history.conversationUnread)
                inbox(.notifications, isExpanded: $showNotifications,
                      unread: state.history.alertUnread)
            }
        }
        .listStyle(.sidebar)
        .navigationTitle("Tennanova")
        .searchable(text: $searchText, placement: .sidebar, prompt: "Search inbox")
        .searchFocused($searchFocused)
        .toolbar {
            ToolbarItem {
                Button {
                    compose()
                } label: {
                    Label("New Message", systemImage: "square.and.pencil")
                }
                .disabled(!state.supportsSms)
                .help("Text someone new")
            }
        }
        // Selecting a thread from a Mac notification, or starting a new text, can land in
        // a collapsed section. Opening it keeps the sidebar from showing no selection at
        // all while the detail pane shows a thread.
        .onChange(of: selection) { _, new in
            guard case .thread(let key) = new,
                  let thread = state.history.log[key] else { return }
            if thread.isChat { showMessages = true } else { showNotifications = true }
        }
        .onChange(of: searchRequest) { _, _ in focusSearch() }
    }

    /// One collapsible inbox. The unread count is a `.badge` on the header, which is where
    /// macOS puts a section's count and how it stays visible while the section is shut.
    ///
    /// An empty section is omitted rather than shown empty: a lone "Notifications" header
    /// with nothing under it reads as something broken, not as good news.
    @ViewBuilder
    private func inbox(_ tab: InboxTab,
                       isExpanded: Binding<Bool>,
                       unread: Int) -> some View {
        let threads = rows(tab)
        if !threads.isEmpty {
            Section(isExpanded: isExpanded) {
                ForEach(threads) { thread in
                    ConversationRow(thread: thread)
                        .tag(SidebarItem.thread(thread.id))
                }
            } header: {
                Text(tab.title)
                    .badge(unread)
            }
        }
    }

    private var emptyMessage: String {
        if !searchText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            return "Nothing matches “\(searchText)”."
        }
        guard state.status.isConnected else {
            return "Connect your phone to start mirroring what it shows you."
        }
        return "Texts, chats and everything else your phone shows you — deliveries, "
             + "backups, app alerts — will appear here."
    }

    private func focusSearch() { searchFocused = true }

    private var sidebarEmpty: some View {
        VStack(alignment: .leading, spacing: 7) {
            Image(systemName: searchText.isEmpty ? "tray" : "magnifyingglass")
                .font(.title3)
                .foregroundStyle(Tenna.accent)
            Text(emptyMessage)
                .font(.caption)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
        }
        .padding(.vertical, 10)
        .selectionDisabled()
    }

    /// The way in to the Files pane.
    ///
    /// These four pinned rows used to be two-line: a title over a `.caption` subtitle,
    /// behind a 34pt tinted icon chip. Four of those stacked under a search field is what
    /// a web app's navigation looks like. A Mac sidebar row is a bare symbol and one line,
    /// with its state carried by whatever sits on the right — a badge, a battery glyph, a
    /// pulsing symbol. The subtitle is not lost; it is the row's tooltip.
    private var filesRow: some View {
        let moving = state.transfers.running.count
        return Label {
            HStack(spacing: Tenna.Spacing.s) {
                Text("Files")
                Spacer(minLength: 0)
                if state.transfers.unseen > 0 {
                    UnreadBadge(count: state.transfers.unseen)
                }
            }
        } icon: {
            Image(systemName: moving > 0 ? "arrow.up.arrow.down.circle.fill" : "folder")
                .symbolEffect(.pulse, isActive: moving > 0)
        }
        .help(filesSubtitle)
    }

    private var filesSubtitle: String {
        let moving = state.transfers.running.count
        if moving == 1 { return "1 transfer running" }
        if moving > 1 { return "\(moving) transfers running" }
        if !state.supportsFileTransfer { return "Not supported by this phone" }
        return "Drop files here to send them"
    }

    private var callsRow: some View {
        Label {
            HStack(spacing: Tenna.Spacing.s) {
                Text("Calls")
                Spacer(minLength: 0)
                if state.calls.missedCount > 0 {
                    UnreadBadge(count: state.calls.missedCount)
                }
            }
        } icon: {
            Image(systemName: state.calls.isRinging ? "phone.badge.waveform.fill" : "phone")
                .symbolEffect(.pulse, isActive: state.calls.isRinging)
        }
        .help(callsSubtitle)
    }

    private var callsSubtitle: String {
        if let call = state.calls.current {
            switch call.state {
            case .ringing: return "\(call.title) is calling"
            case .active:  return "On a call with \(call.title)"
            case .ended:   break
            }
        }
        if let last = state.calls.recents.first {
            return last.isMissed ? "Missed · \(last.title)" : last.title
        }
        if !state.supportsCalls { return "Off on your phone" }
        return "Ready when your phone rings"
    }

    private var mediaRow: some View {
        let playing = state.media.current?.isPlaying == true
        return Label {
            Text("Media")
        } icon: {
            Image(systemName: playing ? "waveform" : "music.note")
                .symbolEffect(.pulse, isActive: playing)
        }
        .help(mediaSubtitle)
    }

    private var mediaSubtitle: String {
        if let media = state.media.current { return media.displayTitle }
        if !state.status.isConnected { return "Waiting for your phone" }
        if !state.supportsMedia { return "Not supported by this phone" }
        return "Nothing playing"
    }

    private var deviceRow: some View {
        let dotColor: Color = state.status.isConnected
            ? Tenna.connected
            : state.serverActivity.isAttempting ? .orange : .secondary
        return Label {
            HStack(spacing: 6) {
                Text(state.pairedDeviceName ?? "Phone")
                    .lineLimit(1)
                Circle()
                    .fill(dotColor)
                    .frame(width: 7, height: 7)
                Spacer(minLength: 0)
                if let battery = state.battery {
                    HStack(spacing: 3) {
                        Text("\(battery)%")
                            .font(.caption2)
                            .monospacedDigit()
                        Image(systemName: Tenna.batteryIcon(battery))
                    }
                    .foregroundStyle(battery < 15 ? .red : .secondary)
                    .help("\(battery)%\(state.charging ? " — charging" : "")")
                }
            }
        } icon: {
            Image(systemName: state.status.isConnected ? "iphone" : "iphone.slash")
        }
        .help(deviceSubtitle)
    }

    private var deviceSubtitle: String {
        if state.status.isConnected { return "Connected" }
        if state.serverActivity.isAttempting { return "Connecting…" }
        return state.isPaired ? "Waiting" : "Not paired"
    }
}

private extension NSView {
    func firstDescendant<T: NSView>(of type: T.Type) -> T? {
        if let match = self as? T { return match }
        for child in subviews {
            if let match = child.firstDescendant(of: type) { return match }
        }
        return nil
    }
}

struct ConversationRow: View {
    @Environment(AppState.self) private var state
    let thread: ConversationThread

    var body: some View {
        HStack(alignment: .top, spacing: 10) {
            Avatar(image: state.icons[thread.latest?.avatarHash] ?? state.icons[thread.iconHash],
                   monogram: thread.title.monogram,
                   size: 36)

            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                    Text(thread.title)
                        .lineLimit(1)
                        .fontWeight(thread.unreadCount > 0 ? .semibold : .regular)
                    Spacer(minLength: 0)
                    Text(Tenna.shortStamp(thread.lastActivity))
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }

                HStack(alignment: .top, spacing: 6) {
                    Text(thread.preview)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                    Spacer(minLength: 0)
                    if thread.unreadCount > 0 {
                        UnreadBadge(count: thread.unreadCount)
                    }
                }

                Text(thread.id.isSms
                     ? "Text message"
                     : Tenna.appName(thread.pkg, fallback: thread.appLabel))
                    .font(.caption2)
                    .foregroundStyle(.tertiary)
            }
        }
        .padding(.vertical, 5)
    }
}

struct UnreadBadge: View {
    let count: Int

    var body: some View {
        Text(count > 99 ? "99+" : "\(count)")
            .font(.caption2.weight(.semibold))
            .monospacedDigit()
            .foregroundStyle(.white)
            .padding(.horizontal, 6)
            .padding(.vertical, 1)
            .background(Tenna.accentFill, in: .capsule)
    }
}

/// Starting a conversation with a number that has no thread yet — the thing a notification
/// mirror fundamentally cannot do, and the reason the SMS channel exists.
struct NewMessageSheet: View {
    @Environment(\.dismiss) private var dismiss
    let onStart: (String) -> Void

    @State private var address = ""
    @FocusState private var focused: Bool

    private var canStart: Bool {
        SmsAddressMatch.normalize(address).contains(where: \.isNumber)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: Tenna.Spacing.l) {
            PageHeader(title: "New text message",
                       subtitle: "Start an SMS conversation through your phone.",
                       symbol: "message.fill")
            Caption("Texts go out through your phone's radio. Picture messages are not "
                    + "supported — those stay on the phone.")

            TextField("Phone number", text: $address)
                .textFieldStyle(.roundedBorder)
                .controlSize(.large)
                .focused($focused)
                .onSubmit(start)

            HStack {
                Spacer()
                Button("Cancel") { dismiss() }
                    .keyboardShortcut(.cancelAction)
                Button("Start", action: start)
                    .keyboardShortcut(.defaultAction)
                    .disabled(!canStart)
                    .buttonStyle(.glassProminent)
            }
        }
        .padding(Tenna.Spacing.xl)
        .frame(width: 400)
        .onAppear { focused = true }
    }

    private func start() {
        guard canStart else { return }
        onStart(address.trimmingCharacters(in: .whitespacesAndNewlines))
        dismiss()
    }
}
