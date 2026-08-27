# Tennanova wire protocol v1

Single source of truth for messages exchanged between the macOS app and the Android app.
Both implementations must be changed together when this file changes.

## Transport

- **Mac is the server**, Android is the client. The phone roams; the Mac doesn't.
- One primary framed session carries control traffic: either a **TLS 1.2+ WebSocket** on
  LAN/USB or the authenticated encrypted Bluetooth stream described below. A mirror session
  adds one auxiliary pinned-TLS WebSocket for H.264 video; it never replaces the primary.
- **Text frames** = UTF-8 JSON control messages (below).
- **Binary frames** = content-addressed PNG assets or clipboard-image bytes, preceded by
  the matching `icon.data` or `clip.image` text header.
- Mirror video binary frames exist only on the auxiliary socket and are self-describing with the
  `TNMV` header below, so they cannot block notifications, calls, clipboard or files.
- Ping/pong records provide keepalive. The Android client pings every 20s and reconnects
  with bounded single-flight backoff when the connection fails.
- When the QR advertises `usbPort`, Android can connect to `127.0.0.1:usbPort`. The Mac app
  maintains the corresponding local `adb reverse` tunnel.
- The Mac reports **every** address it answers on, and Android walks the whole list. One
  address is not enough: on a hotspot the Mac's useful address is on the tether or
  `bridge` interface, and neither side can tell in advance which network is live. Connect
  timeouts are short (3s LAN, 1s USB) precisely because most of the list will be stale.
- Android binds each freshly discovered attempt to the exact `Network` on which mDNS
  found it. Remembered literal addresses fall back to the `Network` whose own subnet
  contains the target, and stay unbound when no network matches. Without this, a local-only
  Wi-Fi is unreachable whenever Android keeps cellular or a VPN as the default route.
- Android starts LAN and filtered BLE discovery concurrently. LAN claims immediately;
  Bluetooth waits 350 ms for an already-opening LAN route, then claims. USB starts after
  four seconds. With **Prefer USB**, USB gets a one-second head start before both wireless
  families launch. The first ready carrier wins and cancels every losing attempt.
- While offline, Android's **Connect now** action cancels the current retry/backoff and makes
  one low-latency Bluetooth-only attempt. That attempt claims immediately instead of waiting
  for the LAN grace period. Failure resumes the ordinary election without changing the saved
  transport preference; an authenticated LAN or USB session is never displaced.
- Public Wi-Fi AP isolation is bypassed locally with Bluetooth; neither app connects to a
  hosted service or emits internet DNS traffic.

## Discovery

- Mac publishes Bonjour service `_tennanova._tcp` on every local network. Its TXT record
  includes `spki`, allowing an already-paired phone to ignore other Tennanova Macs before
  connecting; TLS pinning remains the actual authentication check.
- Android uses the `NsdManager` `NetworkRequest` overload to browse every available
  `Network`, including local-only Wi-Fi, and retains the exact route with each result.
- The pairing QR embeds literal `host:port` addresses so pairing still works where mDNS is blocked.
- Discovery can relocate only the disconnected LAN endpoint after DHCP changes. The optional
  USB loopback endpoint remains independent.
- Mac advertises BLE service `7A6E4E4F-5641-4C41-4E2D-42544C453031`. Read-only characteristic
  `7A6E4E4F-5641-4C41-4E2D-4D4554413031` contains protocol byte `1`, a big-endian dynamic
  L2CAP PSM, and the raw 32-byte pinned SPKI hash. Android scans only for this service and
  refuses a characteristic whose SPKI differs from the pairing pin.
- **The phone's own tether interface has no Android `Network` object**, so even all-network
  NSD cannot browse it. When every known address has failed without a single connection,
  Android probes
  its directly-connected subnets (`/23` or narrower, ≤640 addresses, 400 ms each, at most
  once per 30 s) for the port. That is the only way to find a Mac that has just joined the
  hotspot with an address nobody has ever seen. A probe hit proves nothing on its own —
  the pin below still has to match before any session data moves.

## Pairing

1. On first launch the Mac generates a self-signed **RSA 2048** certificate (10y) and stores the
   PKCS#12 in the login Keychain.
   > EC keys are **not** usable here: `SecPKCS12Import` *crashes* (uncaught `NSException`,
   > not an error return) on EC keys on macOS 27. Verified. Use RSA.
2. The Mac displays a QR containing:
   ```json
   {"v":1,"host":"192.168.1.42","hosts":["192.168.1.42","192.168.43.37"],"port":18777,"usbPort":18777,"spki":"<base64 SHA-256 of server public key>","token":"<32-byte base64 one-time pairing token>"}
   ```
   `usbPort` and `hosts` are optional and additive within protocol v1. `usbPort` advertises
   the Android loopback port only; `host` and `port` always remain a LAN endpoint. `hosts`
   lists every address the Mac answers on, best first, and always repeats `host` as its
   first entry so an older phone build reading only `host` still pairs.
3. Android pins `spki` with a custom `X509TrustManager` — it trusts that key and nothing else.
   A pin mismatch is **fatal**: do not retry, surface it. (On macOS the connection reports
   `.waiting`, not `.failed`, on pin mismatch — treat it as fatal explicitly or it retries forever.)
4. Android sends `hello` carrying the one-time `token`. The Mac replies `hello.ack` with a
   long-lived `deviceToken` used for all later reconnects. The pairing token is then discarded.

### Bluetooth authentication and framing

The phone opens an insecure OS-level LE L2CAP channel; all authentication and encryption is
application-layer and uses the existing 32-byte pairing token (kind `1`) or device token
(kind `2`). The handshake has a ten-second deadline:

1. Android sends ASCII `TNBT`, version byte `1`, credential-kind byte, a 32-byte random client
   nonce, then `HMAC-SHA256(credential, "tennanova-bt-client-v1" || clientNonce || spki)`.
2. Mac verifies in constant time and returns a 32-byte server nonce plus
   `HMAC-SHA256(credential, "tennanova-bt-server-v1" || clientNonce || serverNonce || spki)`.
3. Both derive 64 bytes with HKDF-SHA256 using salt `clientNonce || serverNonce` and info
   `tennanova-bt-v1`. The first 32 bytes encrypt Android→Mac; the second encrypt Mac→Android.

Each record is a 32-bit big-endian ciphertext length followed by AES-256-GCM ciphertext and
16-byte tag. Plaintext begins with kind `1` text, `2` binary, `3` ping or `4` pong. The 12-byte
nonce is direction tag `CLNT`/`SRVR` plus a monotonically increasing 64-bit sequence. AAD is
`TNBT || version || direction || sequence || ciphertextLength`. Sequences advance only after
successful authentication, so tampering, replay and truncation are rejected. Frames use the
existing 25 MiB payload ceiling. Clipboard images are optimized toward 4 MiB when Bluetooth is
the active carrier; the 25 MiB validation ceiling remains for compatibility. Ping is sent every
20 seconds; 60 seconds without incoming bytes closes the session. Progress within a large record
counts as activity, so a slow image does not trip the keepalive while it is still arriving.

## Message envelope

Every message is a JSON object with at least:

```jsonc
{"v": 1, "type": "<name>"}
```

`v` is the protocol version. A peer receiving an unknown `v` must refuse the session and say so,
rather than guessing.

## Messages

### Session

```jsonc
// Android -> Mac, first message on every connection
{"v":1,"type":"hello","token":"<pairing token, first time only>",
 "deviceToken":"<long-lived token, subsequent connections>",
 "device":{"id":"stable-uuid","name":"Pixel 9","model":"Pixel 9","androidSdk":35,"battery":82},
 "capabilities":["clip.image.v1","mirror.video.v1","mirror.control.v1","media.control.v1"],"transport":"lan"}

// Mac -> Android
{"v":1,"type":"hello.ack","ok":true,"deviceToken":"<issued on first pair>",
 "macName":"Daniel's MacBook","hosts":["192.168.1.42","192.168.43.37"],"port":18777,
 "usbPort":18777,
 "capabilities":["clip.image.v1","mirror.video.v1","mirror.control.v1","media.control.v1"]}

// Mac -> Android, the address list changed mid-session (it joined a hotspot, say),
// or the USB tunnel came up or went away.
// Optional and ignorable: a phone that skips it simply keeps the hello.ack list.
{"v":1,"type":"mac.hosts","hosts":["192.168.1.42","192.168.43.37"],"port":18777,
 "usbPort":18777}

// Mac -> Android, refusal (bad token, version mismatch)
{"v":1,"type":"hello.nack","reason":"bad_token|version_mismatch"}

// Android -> Mac, optional state refresh (battery is also present in hello)
{"v":1,"type":"device.state","battery":74,"charging":true,"dnd":false,"transport":"usb"}
```

`transport` is `lan`, `bluetooth` or `usb`, and is additive within v1. Screen mirroring is offered
only when both mirror capabilities are present and the current route is `lan` or `usb`.

`usbPort` is authoritative in exactly the same way `hosts` is: present means the `adb reverse`
tunnel is up, **absent means there is no USB tunnel right now** — not "unchanged". It has to
travel on the wire and not only in the pairing QR, because the tunnel normally comes up *after*
pairing: a phone is plugged in once it is already paired. A QR-only `usbPort` means a phone
paired while unplugged can never learn the USB endpoint, which on a network with AP client
isolation leaves it with no route to the Mac at all.

When the phone has no known `usbPort`, the USB family still probes `127.0.0.1:port`; that covers
a tunnel established after the last successful session. Wireless-first delays that probe for
four seconds, while Prefer USB launches it immediately.

`hosts` is the Mac's complete account of where it can be reached, so the phone **replaces**
its list with it rather than merging — that is what stops dead addresses accumulating as
the Mac moves between networks. Whichever address the live session is on stays at the front.
Addresses from mDNS or from a subnet probe are merged in instead, since those are hints
rather than the whole truth.

### Notifications

```jsonc
// Android -> Mac
{"v":1,"type":"notif.posted",
 "key":"0|com.whatsapp|1234|null|10123",   // StatusBarNotification.key, opaque, the identity
 "pkg":"com.whatsapp",
 "appLabel":"WhatsApp",
 "iconHash":"ab12cd…",                      // sha256 of the app icon PNG
 "avatarHash":"ef34ab…",                    // optional, sha256 of the sender's photo PNG
 "title":"Sam",
 "body":"are you close?",
 "when":1723900000000,
 "category":"msg",
 "senderName":"Sam",                        // optional, from MessagingStyle
 "conversationTitle":"Sam",                 // optional, the chat this belongs to
 "resync":true,                             // optional, present only on a reconnect replay
 "actions":[{"id":0,"label":"Reply","isReply":true},
            {"id":1,"label":"Mark as read","isReply":false}]}

// Android -> Mac, notification gone from the phone
{"v":1,"type":"notif.removed","key":"…"}

// Mac -> Android, user typed a reply into Notification Center or the window
{"v":1,"type":"notif.reply","key":"…","actionId":0,"text":"on my way",
 "clientId":"9F3B…"}                       // optional; echoed back in notif.reply.result

// Android -> Mac, what became of that reply. Requires notif.reply.offline.v1.
{"v":1,"type":"notif.reply.result","clientId":"9F3B…","key":"…","actionId":0,
 "ok":false,"error":"The app withdrew this conversation's reply."}

// Mac -> Android, user clicked a non-reply action button
{"v":1,"type":"notif.action","key":"…","actionId":1}

// Mac -> Android, user dismissed it on the Mac
{"v":1,"type":"notif.dismiss","key":"…"}
```

**Replying to a notification the phone no longer shows** — capability
`notif.reply.offline.v1`. Messaging apps withdraw their notification the moment the chat
is read on the phone, so by the time anyone looks at the Mac window nearly every
conversation has already been `notif.removed`. That does *not* mean the reply is gone: an
Android reply `PendingIntent` is not invalidated when its notification is cancelled, and
stays live until the posting app cancels the intent itself. A phone advertising this
capability therefore keeps each key's action list after removal (bounded, least-recently
used evicted first) instead of dropping it, and answers every `notif.reply` with a
`notif.reply.result`.

The Mac must not offer a composer for a removed conversation against a phone *without* the
capability — an older build has already thrown the actions away and would drop the reply in
silence. `ok:true` means the phone fired the intent, which is not proof the app accepted
it; only the phone mirroring the message back confirms that.

## SMS — capability `sms.v1`

The one messaging surface Android actually opens to a third-party app. WhatsApp, Signal and
the rest expose nothing but their notifications — no history, no way to start a
conversation — so a Mac-side chat for those can only ever be notification-shaped. The SMS
provider has no such limit: full thread history, and `SmsManager` sends to any number
*without* the app being the default SMS app. Only writing to the provider and MMS need that
role, and neither is done. **Text SMS only**; MMS is out of scope rather than half-supported.

Advertised only while the user has switched SMS on **and** granted `READ_SMS`/`SEND_SMS`, so
the Mac can tell "this build cannot" from "this phone has not been asked yet".

```jsonc
// Android -> Mac, the conversation list, after hello.ack
{"v":1,"type":"sms.threads","threads":[
  {"id":42,"address":"+61491570006","displayName":"Sam",
   "snippet":"see you at 8","when":1723900000000,"unread":3}]}

// Mac -> Android, open a conversation (beforeId pages further back)
{"v":1,"type":"sms.thread.request","threadId":42,"beforeId":991,"limit":100}

// Android -> Mac, one page, oldest first. complete=false means more history remains.
{"v":1,"type":"sms.messages","threadId":42,"complete":true,"messages":[
  {"id":992,"threadId":42,"address":"+61491570006","displayName":"Sam",
   "body":"are you close?","when":1723900000000,"outgoing":false,"read":true}]}

// Android -> Mac, one new message, pushed live by a ContentObserver
{"v":1,"type":"sms.received","message":{…}}

// Mac -> Android, send
{"v":1,"type":"sms.send","address":"+61491570006","body":"five minutes","clientId":"9F3B…"}

// Android -> Mac, what the radio said
{"v":1,"type":"sms.send.result","clientId":"9F3B…","ok":false,"error":"The phone's radio is off."}
```

`displayName` is resolved **on the phone**, which already holds `READ_CONTACTS` for it.
That is why there is no contacts protocol here and no contact cache on the Mac.

`outgoing` means "the user sent this", not "this device sent it": a text typed on the phone
and one typed on the Mac read identically in a transcript.

**Duplicate suppression, and the detail that would otherwise ruin this.** Every incoming
text raises both a provider row *and* a notification. While `sms.v1` is active the phone
must also drop notifications from `Telephony.Sms.getDefaultSmsPackage(context)` — the SMS
channel owns those conversations, and mirroring both shows every message twice.

Unlike `notif.reply`, an SMS really can reach `confirmed`: the provider row the phone writes
comes back as `sms.received` and reconciles the optimistic bubble by body and time.

**Android sending rules** — these exist to stop duplicates and noise:
- Skip `FLAG_GROUP_SUMMARY` (the single biggest source of duplicate notifications).
- Skip `FLAG_ONGOING_EVENT` and foreground-service notifications.
- Skip Tennanova's own notifications (feedback loop).
- Skip packages the user has muted in settings.
- Prefer `EXTRA_BIG_TEXT` over `EXTRA_TEXT` for the body; fall back to `EXTRA_TEXT_LINES`.
- After `hello.ack` the phone replays every active notification so a fresh Mac is complete.
  Those carry `"resync":true`, and the Mac shows one only if it has never shown it before —
  otherwise a flapping socket would re-alert cards the user has already read.

**How the Mac draws a card** — thumbnail, then `senderName ?? title ?? appLabel`, then
`conversationTitle` when it differs from that title, then `body`. The app label is
deliberately *not* placed between the sender and the message: the thumbnail is the app
icon, so the name would only repeat what the picture already says. It survives as the
title only when a notification carries nothing better.

**Avatars** — `avatarHash` is the sender's photo, taken from the notification's
MessagingStyle person or its large icon. It travels over the same `icon.request` /
`icon.data` pair as `iconHash`; that channel is just hash-to-PNG and does not care what the
picture is of. The Mac currently does not display it: macOS always draws Tennanova's own
icon in the card header, so the attachment thumbnail is the only place a card can say which
app it came from, and that job goes to `iconHash`. Neither hash is part of the Mac's
duplicate fingerprint: a picture that arrives after the card was shown must never make the
next notification alert twice.

## Calls — capability `call.v1`

**Android does not let a third-party app capture voice-call audio.** `CAPTURE_AUDIO_OUTPUT` is
privileged, and the accessibility workaround was closed in 2022. So the Mac is a *control
surface*: it rings, it names the caller, and it answers, declines and hangs up. The audio
stays on the phone or on whatever Bluetooth headset the phone is already using. Every
surface that offers a call button says so, rather than letting a user pick up on the Mac
and then wonder why the room is silent.

Calls arrive as **notifications**, not as a telephony API. That is deliberate and it is
what makes this work for WhatsApp, Signal and Telegram calls as well as cellular ones: a
call is the one thing every app on Android must post a notification for. It also costs no
permission at all — the notification listener is already granted.

`call.v1` is advertised while the user has calls switched on. `canAnswer` / `canDecline` /
`canHangUp` then say, per call, what this phone can actually do about *that* call, which is
not the same question: a notification carrying no answer intent on a phone without
`ANSWER_PHONE_CALLS` can be shown and not answered.

```jsonc
// Android -> Mac, on every change to a call. `ended` is the last one for that id.
{"v":1,"type":"call.state",
 "id":"0|com.samsung.android.dialer|1|null|1000", // opaque, stable for the call's life
 "state":"ringing|active|ended",
 "direction":"incoming|outgoing",
 "pkg":"com.samsung.android.dialer",
 "appLabel":"Phone",
 "iconHash":"ab12cd…",                 // optional, the app icon, same channel as notifications
 "avatarHash":"ef34ab…",                // optional, the caller's photo
 "displayName":"Sam",                   // optional, resolved on the phone
 "number":"+61491570006",               // optional
 "video":false,
 "when":1723900000000,
 "canAnswer":true, "canDecline":true, "canHangUp":false,
 "resync":true,                         // optional, present only on a reconnect replay
 "actions":[{"id":2,"label":"Message","isReply":false}]}

// Mac -> Android
{"v":1,"type":"call.action","id":"…","action":"answer|decline|hangup","clientId":"9F3B…"}

// Android -> Mac, what became of it
{"v":1,"type":"call.action.result","clientId":"9F3B…","id":"…","action":"answer",
 "ok":false,"error":"This phone cannot answer calls from the Mac yet."}
```

`actions` are the notification's *other* buttons — "Message", "Remind me". They are fired
with the existing **`notif.action`**, whose `key` is this call's `id`: a call's actions are
retained under the same key as any other notification's, so calls needed no second action
channel of their own.

Answer and decline are **not** in that list. They are resolved on the phone, in this order,
and `canAnswer`/`canDecline` report whether any of it will actually work:

1. `Notification.EXTRA_ANSWER_INTENT` / `EXTRA_DECLINE_INTENT` / `EXTRA_HANG_UP_INTENT` —
   the `CallStyle` intents. Present for anything built against API 31+, and they are the
   app's own buttons, so they do exactly what pressing them on the phone does.
2. `TelecomManager.acceptRingingCall()` / `endCall()`, which need the optional
   `ANSWER_PHONE_CALLS` grant and work only for calls Telecom manages — cellular ones, and
   VoIP apps that register a `ConnectionService`. This is the fallback for a dialer whose
   notification carries no intents.

There is deliberately no mute: muting a call needs an `InCallService`, which needs the
default-dialer role, and a dead button is worse than an absent one.

**A call is not a conversation.** It never enters the thread log — `notif.posted` is not
sent for a notification that classified as a call, or every ring would also leave a chat
row that can never be replied to. `state:"ended"` is sent when the phone withdraws the
notification, which is what ending a call does.

**Direction and state** come from `Notification.EXTRA_CALL_TYPE` when the notification is a
`CallStyle` one (`1` incoming → ringing, `2` ongoing → active, `3` screening → ringing).
Without it, an ongoing-flagged call notification is active and anything else is ringing.
Android never states the *direction*, so the phone infers it from how the call was first
seen — ringing means arriving — and the Mac uses it only to label a row in its recents.

**One call can arrive under two ids.** Some dialers do not update their notification when a
call is answered: they cancel it and post a fresh one. On the wire that is an `ended`
immediately followed by an unrelated `active`, which read literally is a missed call plus a
call from nowhere. The Mac folds a new call into the one that ended moments earlier when
the caller matches, so this stays one call — and one that was answered, not missed.

## Media controls — capability `media.control.v1`

The notification-listener grant already lets Android enumerate and control active
`MediaSession`s; there is no additional permission or phone-side toggle. Both peers must
advertise the capability. Android then publishes exactly one session: the first playing or
buffering session in the system's priority order, otherwise the first active session.

```jsonc
// Android -> Mac, complete replacement state on session, metadata or playback changes
{"v":1,"type":"media.state",
 "sessionId":"opaque-per-selected-session",
 "pkg":"com.spotify.music","appLabel":"Spotify",
 "appIconHash":"ab12cd…","artworkHash":"ef34ab…",
 "title":"Northern Lights","artist":"The Satellites","album":"Night Drive",
 "state":"playing|paused|buffering|stopped",
 "positionMs":30000,"durationMs":180000,"speed":1.0,
 "actions":["play","pause","previous","next","seek"]}

// Android -> Mac, no active session remains
{"v":1,"type":"media.cleared"}

// Mac -> Android. positionMs is present only for seek.
{"v":1,"type":"media.command","clientId":"9F3B…","sessionId":"…",
 "action":"play|pause|previous|next|seek","positionMs":42000}

// Android -> Mac. ok means the framework command was dispatched; the next media.state
// remains authoritative about what the player actually did.
{"v":1,"type":"media.command.result","clientId":"9F3B…","sessionId":"…",
 "action":"seek","ok":false,"error":"That media session is no longer active."}
```

`sessionId` changes whenever the selected Android session token changes. Android rejects a
command carrying an older id rather than applying a late click to a replacement player. It
also rejects actions absent from the session's own `PlaybackState` bitmask and seeks outside
the reported duration.

`positionMs` is an anchor. The Mac advances it from receive time using `speed` only while
the wire state is `playing`, clamps it to `durationMs`, and sends one seek when slider editing
ends. No per-second messages are needed. Audio, volume, macOS media keys and macOS Control
Center are not part of this capability; playback remains on the phone.

Album artwork is reduced to at most 512×512 and crosses the same content-addressed PNG
channel as app icons and avatars. No artwork URI is fetched over the network.

## Image assets

App icons, avatars and media artwork are content-addressed by hash so each picture crosses
the wire once, ever.

```jsonc
// Mac -> Android, "I don't have this PNG cached"
{"v":1,"type":"icon.request","hash":"ab12cd…"}

// Android -> Mac, immediately followed by ONE binary frame with the PNG bytes
{"v":1,"type":"icon.data","hash":"ab12cd…","bytes":4096}
```

The Mac caches to `~/Library/Caches/com.tennanova.mac/icons/<hash>.png`.

## Clipboard

```jsonc
// either direction
{"v":1,"type":"clip.update","format":"text","body":"…","origin":"android|mac","seq":41}
```

Peers advertise `clip.image.v1` before either side sends images. An image header is
immediately followed by one binary frame of exactly `bytes` bytes:

```jsonc
{"v":1,"type":"clip.image","origin":"android|mac","seq":42,
 "mime":"image/png","bytes":145281,"sha256":"<lowercase hex>","name":"shot.png"}
```

- One image is transferred at a time; multi-item clips are not supported. Generic files
  have their own channel — see [Files](#files--capability-filev1) — and the clipboard
  deliberately does not grow into one.
- Image payloads are capped at 25 MiB. Sources above that are optimized before sending.
- Receivers validate the advertised length and SHA-256 before publishing the image clipboard.
- Android publishes received images as a scoped `content://` stream rather than a filename.

- `origin` + `seq` identify clipboard events. Receivers combine those fields with content hashes,
  pasteboard change counts, or URI fingerprints to suppress echoes.
- **Neither side sends a peer content that peer is already known to hold**, and content it *sent
  us* counts exactly as much as content we sent it. Every `setPrimaryClip` makes Android raise its
  own "Copied" panel, so a clip that started on the phone and came back on the next `hello` push
  showed the user a second panel for one copy. Both ends therefore track one fingerprint of "what
  the peer has", updated on send *and* on receive, and the Mac notes the bytes that actually
  landed on its pasteboard rather than the ones that arrived — a phone JPEG is re-encoded to PNG
  on the way in, and the re-encoded bytes are what a later push would carry.
- A `clip.update` carrying `"origin":"android"` is our own copy coming home; Android drops it
  rather than applying it. An absent `origin` is still tolerated.
- Text remains compatible with peers that do not advertise image capability.
- **Mac → Android needs no Android permission** — `OP_WRITE_CLIPBOARD` is unconditional in AOSP.
- **Android → Mac requires Tennanova's one-time Accessibility grant.** The service detects an
  explicit copy signal, briefly owns a non-touchable Accessibility overlay to satisfy Android's
  focused-UID clipboard rule, reads one clip through public APIs, and removes the overlay.
  That overlay takes window focus but sets `FLAG_ALT_FOCUSABLE_IM` and
  `SOFT_INPUT_STATE_UNCHANGED`, so it never becomes the input method's target: without both, every
  clipboard read unbinds the IME from whatever the user was typing in and the keyboard drops, in
  every app on the phone.
- Copy detection must not treat typing as an interaction a copy could follow. A caret move
  (`fromIndex == toIndex`) and a tap into a text field both *disarm* the heuristic that reads a
  SystemUI window event as a copy chip; only a selected range or a tap on something that is not an
  editor arms it. Otherwise the overlay opens several times a second while the user types.
- Accessibility is not a direct clipboard exemption. Capture is disabled unless the session is
  authenticated, and **Share → Tennanova** is the fallback when an app exposes no copy signal.
- Clipboard does not sync while the phone is locked (`isDeviceLocked` short-circuits reads in
  `ClipboardService`). This is expected, not a bug.

## Screen mirroring — capabilities `mirror.video.v1` and `mirror.control.v1`

Mirroring is capability-gated, local-only, and supports one paired phone and one session. Either
peer may start: the Mac sends `mirror.request`; the Android dashboard publishes the same state
transition itself. Android's public `MediaProjection` prompt is required for every session.

### Primary control socket

```jsonc
// Mac -> Android
{"v":1,"type":"mirror.request","requestId":"<uuid>"}

// Android -> Mac. requestId is retained from the request; sessionId appears after approval.
{"v":1,"type":"mirror.state","requestId":"<uuid>","state":"approval_required",
 "controlAvailable":false}
{"v":1,"type":"mirror.state","requestId":"<uuid>","sessionId":"<uuid>",
 "state":"starting","controlAvailable":true}

// Either peer stops. sessionId may be absent while approval is still pending.
{"v":1,"type":"mirror.stop","sessionId":"<uuid>"}

// Mac -> Android input. Coordinates are normalized to the captured display.
{"v":1,"type":"mirror.input","sessionId":"<uuid>","inputId":"<uuid>",
 "kind":"tap","x":0.4,"y":0.6}
{"v":1,"type":"mirror.input","sessionId":"<uuid>","inputId":"<uuid>",
 "kind":"swipe","durationMs":240,
 "points":[{"x":0.5,"y":0.8,"t":0},{"x":0.5,"y":0.2,"t":1}]}
{"v":1,"type":"mirror.input","sessionId":"<uuid>","inputId":"<uuid>",
 "kind":"global","action":"back"}

// Android -> Mac
{"v":1,"type":"mirror.input.result","sessionId":"<uuid>","inputId":"<uuid>",
 "ok":false,"error":"control_unavailable"}

// Mac -> Android after a decoder flush or backlog recovery
{"v":1,"type":"mirror.keyframe.request","sessionId":"<uuid>"}
```

States are exactly `idle`, `approval_required`, `starting`, `streaming`, `stopping`, `stopped`
and `error`. A supplied state reason is one of `user`, `window_closed`, `permission_denied`,
`phone_locked`, `projection_stopped`, `transport_lost`, `not_local`, `encoder_failed` or
`control_unavailable`.

Tap coordinates and every swipe point must be finite and inside `0...1`. A swipe contains 2–32
points, monotonic normalized `t`, and a duration clamped to 80–1000 ms. Global action is `back`,
`home` or `recents`. Android accepts input only for the current session ID, serializes gesture
dispatch, and reports every result. Pointer events in the Mac window's letterbox are ignored.

### Auxiliary video socket

The auxiliary WebSocket uses the same pinned certificate and LAN/USB endpoint selection. It
authenticates before any video data:

```jsonc
// Android -> Mac
{"v":1,"type":"mirror.stream.hello","deviceId":"<paired id>",
 "deviceToken":"<paired token>","sessionId":"<announced active session>"}
// Mac -> Android
{"v":1,"type":"mirror.stream.ack","ok":true}
// Android -> Mac, before frames and whenever rotation creates a new generation
{"v":1,"type":"mirror.config","sessionId":"<uuid>","generation":2,"codec":"h264",
 "width":1080,"height":1920,"rotation":0,"sps":"<base64>","pps":"<base64>"}
```

The Mac retains one primary session and one auxiliary mirror stream. The stream must match the
paired `deviceToken` and a `sessionId` already announced on the primary connection. Authenticating
it never replaces the primary session.

Each H.264 access unit occupies one WebSocket binary frame. Integers are unsigned big-endian:

| Bytes | Meaning |
|---:|---|
| 0–3 | ASCII `TNMV` |
| 4 | packet version `1` |
| 5 | flags; bit 0 is keyframe, all other bits are zero |
| 6–7 | encoder generation |
| 8–11 | sequence number |
| 12–19 | presentation timestamp in microseconds |
| 20… | Annex-B H.264 access unit |

The encoder is Baseline H.264, surface-input, up to 30 fps, one-second keyframe interval, no
B-frames, and a 1920-pixel long-edge cap with even dimensions. Initial bitrate derives from pixel
count and is clamped to 2–8 Mbps. Two samples above 1 MiB queued reduce it by 25%; ten seconds
below 256 KiB increase it by 10%. Above 2 MiB, Android discards output until a requested keyframe.

Rotation reuses the existing `MediaProjection`, replaces/resizes its virtual-display surface,
reconfigures the encoder, and increments `generation`; the Mac flushes old-generation frames.
Capture stops on user stop, window close, projection revocation, phone lock, unpair, or ten seconds
without a direct video route. Secure/DRM windows may be blank. There is no audio, keyboard input,
multi-touch, Bluetooth video, remote unlock, recording or screen-off capture.

Android Accessibility gesture injection is optional and occurs only within an active,
user-approved mirror session. Tennanova continues to set `canRetrieveWindowContent=false` and
never reads the Android window-content tree; without Accessibility, video continues view-only.

## Files — capability `file.v1`

Generic file transfer, both directions, over the same socket. The clipboard carries one image
at a time and stays that way; this is the channel for everything else.

Advertised by both ends. A peer that does not advertise `file.v1` is never sent a `file.*`
message, and a sender whose peer lacks it says so rather than queueing bytes nobody will read.

```jsonc
// sender -> receiver, one file. Queued files are offered one at a time per direction.
{"v":1,"type":"file.offer","id":"9F3B…","name":"screen-20250817-005420.mp4",
 "bytes":14417920,"mime":"video/mp4","sha256":"<lowercase hex>","modified":1723900000000}

// receiver -> sender: go ahead, and from where. offset > 0 resumes a partial file.
{"v":1,"type":"file.begin","id":"9F3B…","offset":0}

// sender -> receiver, immediately followed by ONE binary frame of exactly `bytes` bytes
{"v":1,"type":"file.chunk","id":"9F3B…","offset":3145728,"bytes":262144}

// receiver -> sender, every 4 chunks and after the last one
{"v":1,"type":"file.ack","id":"9F3B…","received":3407872}

// sender -> receiver: that was the last chunk
{"v":1,"type":"file.done","id":"9F3B…"}

// receiver -> sender, after hashing what actually landed
{"v":1,"type":"file.result","id":"9F3B…","ok":true}
{"v":1,"type":"file.result","id":"9F3B…","ok":false,"error":"checksum mismatch"}

// either direction, at any point
{"v":1,"type":"file.cancel","id":"9F3B…","reason":"user|too_large|disk|unsupported|gone|protocol"}
```

**Chunks are 262144 bytes** (the last one is short). A whole-file frame was not an option and
the size is bounded for Bluetooth backpressure and stays below OkHttp's outbound queue limit.
256 KiB also means a 14 MB video moves the progress bar 55 times instead of once.

**A `file.chunk` header and its binary frame are one indivisible pair**, exactly as
`icon.data` and `clip.image` already are. Both senders guarantee it — the Mac queues both
frames inside one block on its serial connection queue, Android sends both under one lock — and
both receivers depend on it, because a binary frame carries no id of its own and is attributed
to the last header that asked for one. That is also why a receiver kills the session on a
second binary-expecting header while one is still outstanding: the alternative is silently
writing one transfer's bytes into another's file.

**Flow control is the ack window.** The sender may have at most 16 chunks (4 MiB) unacked, and
`file.ack` is what returns credit. It doubles as the resume point and as the sender's own
progress figure, so a sender's percentage reflects what the receiver actually wrote rather than
what the sender queued.

**`sha256` covers the whole file and travels in the offer, not the completion.** The sender
therefore reads the file once before the first byte moves — visible as a *Preparing* state on
a large file — and in exchange a resumed transfer can be *verified* rather than assumed: a
partial is only continued when `id`, `sha256` and `bytes` all match what is being re-offered.
The receiver hashes what it wrote and answers `file.result`; a mismatch is reported, and the
file is not published.

**Files are capped at 2 GiB.** A larger `bytes` is answered with
`file.cancel reason:"too_large"`. The receiver also checks free space before answering
`file.begin`, and refuses with `reason:"disk"` rather than filling a disk and failing at 99%.

**A disconnect pauses a transfer; it does not fail it.** Both ends keep the partial file and
the offer. After the next `hello.ack` the sender re-offers the same `id`, the receiver answers
with the offset it already holds, and the transfer continues. `file.cancel reason:"gone"` is
what a sender sends when the source file has disappeared underneath it in the meantime.

**Names arrive off the wire and are not trusted.** A receiver stages every transfer under its
own `id`, never under the peer's filename, and sanitises the name only at the point of
publishing: no path separators, no `..`, no NUL, no leading dot, length capped, and the
resolved path confirmed to still be inside the destination directory.

**Where files land.** The Mac writes to `~/Downloads`, de-duplicating a colliding name the way
a browser does. Android publishes into the public `Downloads` collection through `MediaStore`,
which on API 33+ needs no storage permission; it stages in its own cache directory first, which
is what lets a resume survive the app being killed.

## Versioning

Additive fields and fully capability-gated message families are fine within `v:1` — receivers
must ignore unknown keys and never send a gated family to a peer that did not advertise it. Any
change to the meaning of an existing field, or an unconditional new message a peer must understand
to behave correctly, requires bumping `v`.
