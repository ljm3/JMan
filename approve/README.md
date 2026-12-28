# Approve (Android app)

Native Android client for the Approve page at ljm3.me/approve — everything
the site can do, on the phone. Built at Luddy's direction on November 8,
2026: review what awaits approval wherever he is, instead of at the desk.

- Application ID: `net.aniello.approve`
- Label: "Approve"
- Version: 1.0 (versionCode 1)
- minSdk 26 / targetSdk 34 / compileSdk 34, Kotlin, no Jetpack Compose —
  programmatic views, the same construction as the Daily Reports Player.

## What it does

- Signs in with the same dashboard credentials as the website (HTTP Basic,
  username "luddy"), stored encrypted on-device (Android Keystore via
  security-crypto; any encrypted-store failure deletes the poisoned file
  and falls back to a plain private store — the player's lesson).
- Lists every entry awaiting approval, newest first: kind chip, status,
  season/episode, full date, and duration.
- Detail view per entry:
  - Audio and video entries play in an embedded player fed by a
    MediaController bound to a MediaSessionService (audio focus,
    becoming-noisy pause, wake lock) — playback survives phone calls and
    Bluetooth handoffs. Video renders in the player surface; some future
    entries will be video, and the app is ready for them.
  - Text-only entries (newsletters) show their text with no player.
  - Description, script (episodes show the "Pre-Approved Script" when one
    exists), sources, and artifacts, all readable in place.
  - Actions in the site's order: Adjust / Edit / Approve for episodes;
    Pre-Adjust / Pre-Edit / Pre-Approve for Wednesday content entries;
    breaker placeholders carry Include / Leave out. Approve confirms use
    the site's exact words ("Commence Publish Activity?" for episodes;
    "Pre-Approve this content for Saturday production?" for content).
  - A Download link for the media file.
- After every successful action the app refetches and re-renders the full
  entry list — no stale state (the Daily Reports Player v1.28 lesson).
  Any 401 returns the app to the sign-in screen.

## Server side (Worker `podcast-media`)

All routes sit behind the dashboard Basic Auth, same as the page:

- `GET /approve/api/entries` — full entry list from the R2 drafts
  manifest (kind, category, title, dates, media type, description,
  script, sources, artifacts, status, placeholder state).
- `GET /approve/media/<file>` — serves the entry's media from
  `drafts/<file>` with the content type by extension (audio and video).
- `GET /approve/app-version.json` — R2 `approve/app-version.json`.
- `GET /approve/approve.apk` — R2 `software/approve.apk` (one APK
  object, two doors, the player's pattern).
- Actions reuse the page's endpoints unchanged: POST
  `/approve/api/description`, `/approve/api/adjustment`,
  `/approve/api/approve`, `/approve/api/script`, `/approve/api/placeholder`.

## Signing

Dedicated keystore `signing/approve.jks`, alias "approve"; passwords in
`signing/signing.properties` (mode 600; the keystore is mode 600 too).
**Every future update MUST be signed with this same keystore**, or
Android will refuse the update. Signing material NEVER goes to GitHub.

Signer certificate SHA-256 (v1.0):
44d4b1d19e1fcb5d10199dc8e98e7bc6371d9d86d39f9e240ccfb8af36dc302e

## Build and publish

```sh
cd ~/workspace/apps/approve
~/workspace/apps/toolchain/build.sh :app:assembleRelease
# APK lands in app/build/outputs/apk/release/app-release.apk
```

Builds run OFFLINE against `~/workspace/apps/toolchain/local-maven`
(Gradle cannot download in the sandbox; new dependencies are fetched
with `fetch_closure.py` first). Always verify the artifact before
publishing: `aapt2 dump badging` for package/version, SHA-256 of the
file, and `apksigner verify --print-certs` for the signer.

Publish (one APK object, two doors; version JSON to BOTH keys):

```sh
cp app/build/outputs/apk/release/app-release.apk release/approve.apk
cf.py r2-put <acct> software/approve.apk release/approve.apk
cf.py r2-put <acct> software/approve-version.json release/approve-version.json
cf.py r2-put <acct> approve/app-version.json release/approve-version.json
```

Then verify live: `https://software.aniello.net/apps/approve.apk`
hashes identically to the local release copy, and
`https://software.aniello.net/apps/approve-version.json` returns the
new version JSON.

## Self-update

The app checks for updates on start (throttled to once a minute) and
from the list screen's "Check for Updates" button. Version check tries
`https://ljm3.me/approve/app-version.json` (Basic auth) first, then the
public `https://software.aniello.net/apps/approve-version.json`; the
APK download tries `https://ljm3.me/approve/approve.apk` (auth), then
`https://software.aniello.net/apps/approve.apk`. Install goes through
the classic installer with a relaunch-after-update marker, exactly as
the player does.

## Build notes (v1.0)

- `MainActivity` extends plain `android.app.Activity` (the player's
  pattern, framework Material theme) — NOT AppCompatActivity:
  appcompat is not in the offline repo and nothing here needs it.
- media3-ui 1.4.1 pulls `androidx.recyclerview:recyclerview:1.3.0`,
  which the media3-ui closure fetch missed once (transient); fetching
  `androidx.recyclerview:recyclerview:1.3.0` directly completed it.
- Version-code comparisons use `optLong`/`longVersionCode`
  consistently — Int/Long mixing fails compilation.
- PlaybackService resolves the Authorization header FRESH per request
  (ResolvingDataSource) instead of capturing it at service creation,
  so a sign-in change takes effect for playback immediately.

## Release history

- **1.16 (versionCode 17)** — 2026-11-09. Issue markers
  now show their Found/Done resolution history under
  the note — one line per correction pass, oldest
  first — matching the Approve page (the resolutions
  live on the marker in the drafts manifest, written by
  each correction pass through publish_draft.py's
  resolve command). Display only; no endpoint or action
  changes. APK 6,129,877 bytes, SHA-256
  8c5a4a5e79965fa8010497fd2aefa3460a776e8c42fea7498917569bb8f846e2,
  signed with the "approve" keystore; published to
  `software/approve.apk` with the version JSON at both
  R2 keys; live download verified byte-identical.

- **1.15 (versionCode 16)** — 2026-11-09. The Adjust /
  Pre-Adjust helper button is renamed "Correct Markers"
  (was "Correct per Marker") at Luddy's direction; the
  note it fills into the adjustment box matches the new
  wording. The Approve page's button was renamed the
  same morning (builder change, page rebuilt and
  re-uploaded). APK 6,129,621 bytes, SHA-256
  0039e4e343a2857d09a79679e039b542514c8516697c9705758d384fafb80d86,
  signed with the "approve" keystore; published to
  `software/approve.apk` with the version JSON at both
  R2 keys; live download verified byte-identical.

- **1.14 (versionCode 15)** — 2026-11-09. Three display
  changes at Luddy's direction the same morning: the
  Adjust, Edit, Approve, and Mark issue buttons get
  rounded corners (10dp radius, the control strip's
  radius; the rounding is opt-in on the shared button
  factory, so every other button is unchanged), Back to
  the List becomes a pill (the app's existing pill
  button), and every status label is capitalized —
  "Adjustment Requested", "Pre-Adjustment Requested",
  "Publish Commenced", "Awaiting Your Approval",
  "Awaiting Pre-Approval", "Left Out" — in the app and,
  for consistency, on the Approve page (builder badges,
  live state updates, and the adjustment-note label;
  page rebuilt and re-uploaded the same morning). APK
  6,129,657 bytes, SHA-256
  9aed7099e7b535dbf1a5546513a1dc7652f207d79fa64c0bd7d7201132c209bb,
  signed with the "approve" keystore; published to
  `software/approve.apk` with the version JSON at both
  R2 keys; live download verified byte-identical.

- **1.13 (versionCode 14)** — 2026-11-09. Status-label
  fix Luddy flagged the same morning ("App still shows
  adj req"): once corrected audio was re-listed, the
  entry's status label kept reading "Adjustment
  requested" (gold and bold on the entry screen) next to
  the separate "Awaiting Correction Approval" badge.
  The label itself now carries the correction state —
  awaiting-correction entries read "Awaiting Correction
  Approval" on the list (gold, bold) and on the entry
  screen, and the duplicate badge views are gone. The
  app also re-fetches the entries whenever it returns to
  the foreground (list re-renders when it is the screen
  showing), so state changes that land while the app is
  backgrounded appear without a manual Refresh. APK
  6,129,233 bytes, SHA-256 593cd445…, approve
  keystore; published and live-verified the standard
  way.
- **1.12 (versionCode 13)** — 2026-11-09. The app is
  renamed Approve Player, at Luddy's direction
  ("Let's name it the Approve Player") — a display-name
  change only: the launcher label, the sign-in screen
  title, the list header title, and the update prompt
  now say Approve Player, and the Approve page's
  <title> and sidebar title changed to match. The
  package (net.aniello.approve), the /approve routes,
  R2 keys, file names, and signing are untouched, so
  the app updates in place; the Approve / Pre-Approve
  ACTION keeps the verb exactly as it was. APK
  6,129,425 bytes, SHA-256 f68d9ca5…, approve
  keystore; published and live-verified the standard
  way.
- **1.11 (versionCode 12)** — 2026-11-09. Two marker-row
  changes Luddy directed the same morning, mirrored on
  the Approve page in the same pass. First, the marker
  controls shrink to plain squares so the note text gets
  the room: the time chip is slimmer (12sp, tighter
  padding), Edit becomes a pencil glyph (✎) in a fixed
  30dp × 30dp square, and the × close is a fixed
  24dp × 24dp square just large enough to see the mark
  (page parity: 26px Edit square, 22px close square,
  12px time chip). Second, tapping a marker time now
  starts playback ten seconds BEFORE the marker — by
  the time he taps, he has just heard the issue, so it
  is usually just before — clamped at zero, play
  behavior otherwise unchanged (the page seeks
  Math.max(0, pos - 10) the same way). Seek behavior
  apart from the pre-roll and all marker endpoints
  unchanged; no Worker change. APK 6,129,461 bytes,
  SHA-256 2534de04…, approve keystore; published and
  live-verified the standard way.
- **1.10 (versionCode 11)** — 2026-11-09. Marker note
  editing, at Luddy's direction ("Allow markers text edits
  after input. Might be to find a word or identify specific
  words."), mirrored from the Approve page (built the same
  day): each marker row gains an Edit action beside ✕,
  opening a dialog in the app's style with the note
  prefilled; Save posts to the Worker's new
  POST /approve/api/marker-edit and the entry view
  refreshes through the standard postAction refetch. Only
  the note text changes — the marker's position never
  moves. Server side: the Worker stamps edited_at on the
  marker (id, position_secs, created_at untouched; same
  1–2000-char limits and decided-entry 409 as marker
  add/delete; Worker deployment
  4b4478002b554a678476c940690f2929), and the 5-minute
  actions watch re-hands an edited marker to the parent
  exactly once as a MARKERS block carrying the updated
  text, so a refinement reaches the correction flow even
  when the marker itself was already reported. APK
  6,129,185 bytes, SHA-256 1212ada5…, approve keystore;
  published and live-verified the standard way.
- **1.9 (versionCode 10)** — 2026-11-09. Two additions
  Luddy directed the night of November 8–9, mirrored from
  the Approve page (built the same night): the Adjust and
  Pre-Adjust dialogs gain a "Correct per Marker" button
  on the left of the note area — one tap fills the note
  with exactly "Correct per Marker" when the markers on
  an entry are the problem set to solve (the note stays
  editable; Send is unchanged) — and a corrected entry
  whose audio awaits Luddy's correction approval carries
  an "Awaiting Correction Approval" badge at the far
  right of its header, in the list cards and on the entry
  screen, driven by the drafts manifest's new
  corrected_at / awaiting_correction_approval fields
  (Worker deployment 146098de6be24f4b89bbe1c9094735f3
  carries them through both approve APIs and clears the
  state server-side on approval or a fresh adjustment).
  APK 6,128,781 bytes, SHA-256 cea39fd5…, approve
  keystore; published and live-verified the standard way.
- **1.8 (versionCode 9)** — 2026-11-08. Luddy: v1.7's bar
  still did not show movement; "Controls should be the same
  as on the daily player, if possible." The strip is now a
  mirror of the Daily Reports Player's Now Playing panel:
  time text at the strip's right (the player's nowTime
  position), SeekBar max 1000 with per-mille progress
  (refreshProgress semantics copied), 15dp-style spacing,
  and the five-button row ⏮ / −15s / ▶⏸ / +15s / ⏭ built
  with the player's controlButton metrics (13.5sp, 43dp min
  height, rounded GradientDrawable, #1b2637 fill) — primary
  in this app's gold with dark text instead of the player's
  blue. Play handler copied from the player: on STATE_IDLE
  or STATE_ENDED it reloads the entry, prepares, and plays.
  Seek maps per-mille × duration (player duration, entry
  duration_secs fallback). The strip time text is driven by
  the same updatePositionLabel as the footer readout, so
  movement is visible numerically beside the bar. APK
  6,127,889 bytes, SHA-256 59800af2…, approve keystore;
  published and live-verified the standard way.
- **1.7 (versionCode 8)** — 2026-11-08. Luddy reported the
  status (progress) bar still did not move visually in 1.6 —
  "same as when was in video box." Diagnosis: serveFile serves
  proper ranges (206/Content-Range/Accept-Ranges) and the
  PlaybackService is a functional mirror of the Daily player's
  working service (only the data-source factory differs), so
  the frozen element in BOTH placements was the media3 control
  view's own progress display. Fix: the strip below the window
  is now app-built — a Play/Pause actionButton and a SeekBar
  driven by updatePositionLabel() (the 500ms ticker + Player
  events; bar scale = player duration, falling back to the
  entry's duration_secs; drag seeks via controller.seekTo).
  PlayerControlView and its binding are removed entirely. Also:
  Player.Listener.onPlayerError now writes "Playback problem:
  <message>" to the status line, toasts, and records to Diag —
  through 1.6 a playback error froze every visual with no
  on-screen explanation. APK 6,126,629 bytes, SHA-256
  e3196cbd…, approve keystore; published and live-verified the
  standard way.
- **1.6 (versionCode 7)** — 2026-11-08. Luddy, same day: "we
  don't need the spinning component. Just the logo in that
  window is fine, and the status bar and controls should be
  below that window, not in it" — then "No shield required...
  just the logo image in the window." Changes: (1) all spin code
  removed (animator, updateSpin/stopSpin); (2) the badge/stage
  overlay removed — for audio entries the PlayerView's artwork
  IS the window image (the show cover once fetched; AE logo
  placeholder), player height 200dp; (3) PlayerView
  useController=false and a PlayerControlView strip (CARD
  background, showTimeoutMs=0 so it never auto-hides) sits
  directly below the window for both audio and video, bound to
  the controller at build and again in the connect listener
  (controlView field). The pinned bottom status line + Mark
  footer from 1.4 is unchanged. First build attempt failed on an
  unresolved PANEL constant (this app's panel color is CARD) —
  fixed before the successful build. APK 6,125,189 bytes,
  SHA-256 15cfe5b8…, approve keystore; published and
  live-verified the standard way.
- **1.5 (versionCode 6)** — 2026-11-08. Luddy: "It should show
  the show logo" + "the logo as a shield, spinning, to prove
  video." Audio entries now carry a round shield badge over the
  player center showing the entry's OWN show cover
  (coverUrlFor(): category → https://podcasts.aniello.net/covers/
  <show>-cover.png, the feeds' images, all six verified live).
  fetchArtwork() fetches public, downscales to 512px, caches in
  memory + cacheDir; refreshEntries prefetches all covers so they
  are ready at open. The badge spins (ObjectAnimator rotation,
  14s/rev, linear, infinite) only while the controller isPlaying
  — updateSpin() driven by the Player.Listener — and freezes on
  pause; stopSpin() is folded into stopPositionTicker(). The
  cover also becomes PlayerView.defaultArtwork and the media
  metadata artworkData (loadMediaFor uses cached art, AE logo
  fallback; the AE logo is also the badge placeholder). Video
  entries unchanged (their own video fills the surface, no
  badge). APK 6,126,053 bytes, SHA-256 c72497d2…, approve
  keystore; published and live-verified the standard way.
- **1.4 (versionCode 5)** — 2026-11-08. From Luddy's first
  on-device testing. (1) Position readout fix: it never elapsed
  because startPositionTicker() called stopPositionTicker(), which
  nulls positionLabel for teardown — the ticker ran against a
  nulled label from v1.1 on. Start no longer routes through stop;
  the readout also refreshes on Player.Listener events, and the
  controller-connect path now loads the open entry's media (an
  entry opened before connect previously never loaded). Media
  loading is factored into loadMediaFor(). (2) Status line (the
  readout) + Mark button moved to a fixed footer pinned at the
  bottom of the detail screen — readout directly above Mark,
  visible without scrolling; it leaves only with the lock screen,
  screen saver, or full screen. Markers list stays in the scroll
  content. (3) Status bar: icon appearance set explicitly (light
  icons; WindowInsetsController on API 30+, legacy flag below)
  instead of SYSTEM_UI_FLAG_VISIBLE; the app never hides the bar.
  (4) AE logo as visual: PlayerView defaultArtwork = ae_logo for
  audio entries, artworkData on the media metadata (notification),
  audio player height 96dp → 200dp. APK 6,123,385 bytes, SHA-256
  38ae446d5bd01f2888e6c02df1cb1f52cab0c1faf415f9f0cd0d4bdb2c6f7ce0,
  approve keystore; published and live-verified the standard way.
- **1.3 (versionCode 4)** — 2026-11-08. Luddy's direction: the
  Options menu's sign-in item moved to the top of the list and
  renamed "User" (was "Account — Change Sign-In", last). Menu order
  is now User / Refresh / Check for Updates, mirroring the Daily
  app's Settings menu. APK 6,121,965 bytes, SHA-256
  d887033b5544217c0b1c6be8b566ecdeee0c8b2e8494f3bedf87cece548f7024,
  approve keystore; published and live-verified the standard way.
- **1.2 (versionCode 3)** — 2026-11-08. Luddy's direction: the
  button options moved to the upper right like the Daily Reports
  Player — an "Options" pill in the Daily Settings-button format
  (fully rounded, thin border, gold thickening at the tap) opening a
  button menu (Refresh / Check for Updates / Account — Change
  Sign-In; Close in the footer). The list header mirrors the Daily
  header: logo left, title + version in a center-gravity stack, pill
  at the right. The installed version sits under the Approve title
  in the Daily format — "Version:  " + versionName read from the
  package, 12sp subtext, no font padding — on the list and sign-in
  screens; the old bottom buttons and footer version line are gone.
  APK 6,121,989 bytes, SHA-256
  f6011c4fec695d144d5001e09fa04b42c78b7e19d1b0248555d8c4bfaa8ea1d5,
  signed with the "approve" keystore; published to
  `software/approve.apk` with the version JSON at both R2 keys; live
  download verified byte-identical. (The first build attempt was cut
  by an interleaved score ping; the rerun in the background
  completed cleanly — see Luddy's hold-notifications rule of the
  same day.)
- **1.1 (versionCode 2)** — 2026-11-08. Luddy's direction: the
  status bar stays visible at all times, an always-on playback
  position readout sits under the player (half-second ticker off the
  MediaController; it never auto-hides like the player controller),
  and the issue-marker system: a "⚑ Mark issue at this position"
  button opens a note dialog titled with the captured position and
  posts to `/approve/api/marker`; markers render under the player —
  tap a marker's time to seek and play, ✕ deletes via
  `/approve/api/marker-delete`. Markers live on the drafts-manifest
  entry, shared with the Approve page (the same system was built into
  ljm3.me/approve the same day). APK 6,120,729 bytes, SHA-256
  c2e9d600f7a7dc61402459f1983e85db23031441b549a38004eda475cc3ee8bc,
  signed with the "approve" keystore; published to
  `software/approve.apk` with the version JSON at both R2 keys; live
  download verified byte-identical.
- **1.0 (versionCode 1)** — 2026-11-08. First release. APK 6,117,937
  bytes, SHA-256
  5fc2c5368387b1ef2ff74a09903a6390035788a49b7b4dee47f74e4ec91eb17d,
  signed with the "approve" keystore. Published to
  `software/approve.apk` on software.aniello.net with
  `approve-version.json` at both R2 keys; live download verified
  byte-identical. Awaiting Luddy's on-device test — his sign-in is the
  first authenticated exercise of the app endpoints (the sandbox
  cannot complete native HTTP Basic Auth).

- **1.17 (versionCode 18)** — 2026-11-09. The update
  check now also runs when the app returns to the
  foreground (onResume, keeping the 60-second throttle
  and the once-per-version prompt rule), mirroring the
  Daily Reports Player. Diagnosis: the check ran only
  in onCreate, and this app's process lives across
  uses, so the v1.14–v1.16 updates never offered
  themselves — Luddy flagged that Approve did not
  auto-update like the Player. Reaching 1.17 takes one
  manual Check for Updates; from 1.17 on, updates
  offer themselves on return to the app. APK 6,129,937
  bytes, SHA-256
  3cd47058eb66f87d2fd3e589f90d7d659b71c6ba2ac3a0e54785ba6d8e1e0e67,
  signed with the "approve" keystore; published to
  `software/approve.apk` with the version JSON at both
  R2 keys; live download verified byte-identical.

## Distribution (2026-11-09)
- Landing-page tile live on https://software.aniello.net (added at
  Luddy's direction on November 9, 2026, after he installed v1.17):
  mirrors the Daily Reports Player tile, with the version shown next
  to the download link injected at serve time from
  software/approve-version.json (Worker deployment
  328347d4771d445c8217bf019e78de7c).
- GitHub mirror: the v1.17 source stands under approve/ in the public
  repo ljm3/JMan (commit df7ca381ae77c2d2199ac7a31d6731857c56f88f) as a
  review/fork copy — the live app stays on Cloudflare. Text snapshot
  only: the signing keystore, signing.properties, launcher/logo PNGs,
  the gradle-wrapper jar, and the APK are never included. Sync record:
  ~/workspace/apps.muse-github-snapshot-sync.json.

- **1.18 (versionCode 19)** — 2026-11-14. Script follow-along
  highlight, at Luddy's direction, matching the Approve page (which
  went live the same morning): while an entry plays, the sentence
  being spoken turns gold (rgb 242,205,126) and bold in the detail's
  script view. Sentences are split on terminal punctuation (a split
  requires a following space/newline/end, so decimals and "U.S." do
  not split) and timed by their share of the script's total word
  count against the playback fraction; updateScriptHighlight runs
  off the existing half-second position ticker, and while playing
  the detail scrolls so the live sentence stays in sight (paused
  seeks still move the highlight without scrolling). Spans are
  applied to a SpannableString copy of the script; references clear
  on leaving the detail. APK 6,132,697 bytes, SHA-256
  3f08af4136a33e1f13f6ff60ad2e4aaf858e79a2f11156f7905cd4fe887b5b65,
  signed with the "approve" keystore; published to
  software/approve.apk with the version JSON at both R2 keys; live
  download verified byte-identical. Awaiting Luddy's on-device
  verification; the GitHub snapshot follows it.

- **1.19 (versionCode 20)** — 2026-11-14. Fix for the 1.18 script
  highlight never painting on Luddy's phone (reported 2026-11-14,
  ~6:40 AM ET: "No script highlight occurring in approve app"). The
  1.18 code read the script text back out of the TextView and cast
  it to SpannableString before applying spans — a fragile step that
  could silently no-op. 1.19 keeps its own SpannableStringBuilder
  for the script (field scriptText, cleared with the other script
  refs), hands it to the view with BufferType.SPANNABLE, and applies
  the gold/bold spans to that builder directly, invalidating the
  view instead of reassigning its text. Timing, colors, and scroll
  behavior are unchanged from 1.18. APK 6,132,453 bytes, SHA-256
  a8c90d6f5cb7cd111cc053276221f9376c326cbf53691825f0ce10ab798f30a2,
  signed with the "approve" keystore; published to
  software/approve.apk with the version JSON at both R2 keys; live
  download verified byte-identical. Awaiting Luddy's on-device
  verification; the GitHub snapshot (1.18 + 1.19 source) follows it.

- **1.20 (versionCode 21)** — 2026-11-14. Second fix for the script
  highlight. Luddy's 1.19 report: "the script does now index, but no
  color or highlight" — the view scrolled (offsets) but spans never
  painted, because setText(..., BufferType.SPANNABLE) makes the
  TextView keep its OWN copy of the text; 1.19 painted spans on the
  app's builder, which the screen never displays. 1.20 fetches the
  view's live text each tick (sv.text as? Spannable) and paints the
  gold/bold spans on that object, then invalidates. APK 6,132,337
  bytes, SHA-256
  6d8e0c4face04eb8fa483af17f0d52a57ef9ff95d5c69bb5a30fd5d48ea2e712,
  signed with the "approve" keystore; published to
  software/approve.apk with the version JSON at both R2 keys; live
  download verified byte-identical. Awaiting Luddy's on-device
  verification; the GitHub snapshot (1.18 + 1.19 + 1.20) follows it.

- **1.21 (versionCode 22)** — 2026-11-14. Highlight timing +
  emphasis, from Luddy's 1.20 report (color painted, bold not
  reading, timing "well ahead of spoken word"). Timing: sentenceMap
  now takes the entry's duration and weights each sentence by words
  + measured narration pauses (0.30s per sentence boundary, 0.25s
  extra per line/turn break — measured with silencedetect on a real
  read-aloud, 2026-11-14); pure word share ignored the pauses and
  raced ahead cumulatively. Emphasis: gold + StyleSpan(BOLD) kept,
  plus a BackgroundColorSpan wash (argb 55,242,205,126) behind the
  live sentence. The Approve web page received the identical model
  and wash the same morning (build_approve.py weightSents +
  rgba(242,205,126,.22)) under Luddy's new standing rule: everything
  matches across surfaces, where sensible. APK 6,133,081 bytes,
  SHA-256 fbd10d4ec9ab70d8df5f38e220564545b19ad6fe1825c951a17682858b4a4e6b,
  signed with the "approve" keystore; published both doors, live
  download verified byte-identical. Awaiting Luddy's verification;
  the GitHub snapshot (1.18–1.21 source) follows it.

- **1.22 (versionCode 23)** — 2026-11-14. Windowed script +
  turn-level follow-along, from Luddy's 1.21 report: the sentence
  highlight "is rarely highlighting the correct sentence," and its
  auto-scroll dragged the whole screen so the top and bottom of the
  app left the screen. Layout: the player view is now fixed chrome
  — header block (back, kind, title, meta, status), player surface,
  control strip and download link never move; the position + Mark
  footer stays pinned at the bottom; only the middle sections
  scroll, in their own region. The script lives in a framed window
  (card background, border, 320dp viewport) inside that region, and
  ALL follow-along scrolling happens inside the window — the screen
  itself never scrolls or jumps; a touch listener keeps drags that
  start in the window inside the window. Tracking unit is now the
  speaker turn (each "Name: ..." block): turnMap replaces
  sentenceMap, aggregating the same pause-weighted model to whole
  turns (words + 0.30s per sentence boundary inside the turn +
  0.25s per turn break). The live turn wears the established
  styling — gold #f2cd7e, bold, wash
  BackgroundColorSpan(argb 55,242,205,126) — and advances only
  while playing. A two-option toggle labeled exactly "Full" and
  "Succinct" sits on the script window's header row and persists
  in SharedPreferences ("approve_ui" / "script_view_mode", default
  Full on first run): Full shows the entire script with the live
  turn highlighted and the window smooth-scrolling internally;
  Succinct shows only the current speaker section (name + turn
  text, same styling) and swaps when playback crosses into the
  next turn. Markers, Adjust / Edit / Approve flows, the position
  ticker wiring and the "Version: <versionName>" line are
  unchanged; script refs (now including the window scroller, the
  succinct view and the toggle buttons) still clear in
  showList/showSignIn via clearScriptRefs(). Source backup:
  MainActivity.kt.bak-2026-11-14-v122. APK 6,135,133 bytes,
  SHA-256 e3b6715e5c702d19b705bc7fc699f5db3c64e927cff0d375760f1828509b842e,
  signed with the "approve" keystore (cert SHA-256
  44d4b1d19e1fcb5d10199dc8e98e7bc6371d9d86d39f9e240ccfb8af36dc302e);
  published to software/approve.apk with the version JSON at both
  software/approve-version.json and approve/app-version.json;
  live download verified byte-identical. Awaiting Luddy's
  on-device verification.

- **1.23 (versionCode 24)** — 2026-11-14. Repair of 1.22, which
  Luddy reported the same day as "Broken display and no scroll."
  Root causes, all in the 1.22 detail-screen rebuild: (1) the
  script window was a ScrollView nested inside the middle
  ScrollView — two same-axis scrollers — and the 320dp window
  fills most of the short middle band, so nearly every drag
  started on it; its touch listener called
  requestDisallowInterceptTouchEvent(true) on EVERY MotionEvent
  and never released it, latching the middle scroller out of
  almost every gesture, so the screen effectively never
  scrolled and content below the window was unreachable.
  (2) The succinct-mode text was added to the window FrameLayout
  with NO layout params, taking FrameLayout's MATCH_PARENT ×
  MATCH_PARENT defaults inside a WRAP_CONTENT window — in
  Succinct mode the window lost its fixed 320dp shape entirely
  (uncapped, unscrollable text), wrecking the middle region's
  layout. (3) Contributing: the fixed head band (header + 200dp
  player + full control strip, ~545dp at wrap_content) leaves
  the weighted middle band only the residue of the screen, so
  the collapse was total rather than partial. The fix rebuilds
  the detail layout on the standard pattern: root vertical
  LinearLayout (explicit MATCH_PARENT × MATCH_PARENT); head band
  (MATCH_PARENT × WRAP_CONTENT, fixed); ONE middle ScrollView
  (MATCH_PARENT × 0dp, weight 1, fillViewport) holding markers,
  placeholder, description, script section, sources, artifacts,
  adjustment note and the action row; position + Mark footer
  (MATCH_PARENT × WRAP_CONTENT) pinned at the bottom. The script
  window is now a plain framed box (no nested scroller) whose
  two mode texts are fixed-height (MATCH_PARENT × 320dp)
  TextViews with native text scrolling
  (ScrollingMovementMethod + vertical scrollbar); both carry
  explicit params. The follow-along scrolls the Full text
  programmatically through its Layout (getLineForOffset on the
  live turn's start offset → scrollTo, clamped to the text's
  real scroll range), and a drag on the script text claims the
  gesture only for the duration of that drag (released on
  ACTION_UP / ACTION_CANCEL). Turn-level follow-along (turnMap
  pause-weighted timing, gold #f2cd7e + bold + wash
  BackgroundColorSpan(argb 55,242,205,126), advances only while
  playing), the Full / Succinct toggle and its
  SharedPreferences persistence ("approve_ui" /
  "script_view_mode", default Full), markers, Adjust / Edit /
  Approve flows are unchanged. The scriptScroll field and the
  window ScrollView are gone. Source backup:
  MainActivity.kt.bak-2026-11-14-v123 (the 1.22 source). APK
  6,135,193 bytes, SHA-256
  13fa3989c4f4244e5b84bccd20e3d4f964cac79cb51029b863b31998fbe16b79,
  signed with the "approve" keystore (cert SHA-256
  44d4b1d19e1fcb5d10199dc8e98e7bc6371d9d86d39f9e240ccfb8af36dc302e);
  published to software/approve.apk with the version JSON at
  both software/approve-version.json and
  approve/app-version.json; live download hashes identically to
  the local build and the live JSON returns 24 / 1.23.
  Awaiting Luddy's on-device verification.
- **1.24 (versionCode 25)** — 2026-11-14. Second repair: Luddy
  reported 1.23 as "Same problem" and sent a screenshot — the
  header and the cover art render, then ONE giant dark block
  fills the rest of the screen carrying only the strip's
  "0:00 / 20:50" time line: no SeekBar, no transport buttons, no
  markers, no script, no footer, nothing scrolls. Diagnosis:
  the 1.22 → 1.23 diff proves the repair never touched the
  broken construction — the entire head/player/strip region is
  byte-identical between 1.22 and 1.23 (only comments,
  equivalent explicit params, the window internals, and
  fillViewport changed), so the defect of the three-band
  rewrite (head band + windowed script + weighted middle
  scroller, new in 1.22) carried straight through. The
  PlayerView is NOT the giant element: its params are
  MATCH_PARENT × 200dp (audio) / 240dp (video) in 1.21
  (working), 1.22 and 1.23 alike, and the screenshot's black
  player region measures ≈200dp; the giant CARD-colored block
  starts exactly where the control strip starts and everything
  the restructured layout was supposed to show below the player
  renders nothing. Rather than patch the rewrite a third time,
  1.24 rebuilds the detail screen from the last known-good
  source (the 1.21 backup) and re-applies ONLY the four feature
  deltas: (1) pinned chrome — v1.21's header block, player and
  control strip move into a fixed head band; the position +
  Mark footer stays pinned at the bottom (v1.21 already pinned
  it); the middle content sits in ONE ScrollView (MATCH_PARENT
  × 0dp, weight 1) using v1.21's own scroller/footer assembly;
  (2) turn-level follow-along (turnMap: turns at "Name: " line
  starts, pause-weighted words + 0.30s per internal sentence
  boundary + 0.25s per turn break; live turn gold #f2cd7e +
  bold + wash BackgroundColorSpan(argb 55,242,205,126); tracks
  seeks while paused, scrolls only while playing — v1.21's
  gating); (3) the script window: framed box in the scrolling
  column holding fixed-height (MATCH_PARENT × 320dp) TextViews
  with native text scrolling (ScrollingMovementMethod +
  vertical scrollbar); the follow-along scrolls the text via
  its Layout (getLineForOffset → scrollTo, clamped); a drag on
  the script text claims the gesture only for that drag
  (released on ACTION_UP / ACTION_CANCEL) — no nested
  ScrollView, no latching; (4) the Full / Succinct toggle
  (pills labeled exactly "Full" / "Succinct" on the window's
  header row; SharedPreferences "approve_ui" /
  "script_view_mode", default Full; Succinct shows only the
  current speaker section, name + turn text, same styling, its
  own MATCH_PARENT × 320dp params). Everything else is v1.21
  verbatim: markers, Adjust / Edit / Approve, ticker wiring,
  "Version: <versionName>" line. Every view in the detail
  screen carries explicit LayoutParams; the only MATCH_PARENT
  heights are the root (MATCH_PARENT × MATCH_PARENT in its
  FrameLayout) and the script texts' fixed 320dp is a dp value,
  not a parent-relative one. Source backup:
  MainActivity.kt.bak-2026-11-14-v124 (the 1.23 source). APK
  6,135,145 bytes, SHA-256
  ce95d1be25cc5b1f97bb776826d9b8dea66d3487b317077a0817a40c70fd096e,
  signed with the "approve" keystore (cert SHA-256
  44d4b1d19e1fcb5d10199dc8e98e7bc6371d9d86d39f9e240ccfb8af36dc302e);
  published to software/approve.apk with the version JSON at
  both software/approve-version.json and
  approve/app-version.json; live download byte-identical to
  the local build and the live JSON returns 25 / 1.24.
  Awaiting Luddy's on-device verification.
- **1.25 (versionCode 26)** — 2026-11-14. Third repair, on a
  completed investigation: Luddy confirmed 1.24 still renders
  the same broken screen (his list screen reads Version: 1.24,
  and Banking E5 breaks identically to AI Law E6), which rules
  out a stuck install and entry-specific data. Data/parsing is
  refuted on the evidence: the Worker normalizes the entries,
  parseEntry uses only opt* accessors, and showDetail carries
  no try/catch in any version — a construction failure would
  blank the screen, yet the ticker demonstrably runs and keeps
  updating the "missing" views. The one structural delta
  shared by all three broken builds (1.22, 1.23, 1.24) and
  absent from working 1.21 is the PINNED HEAD BAND: 1.22
  introduced it (header, player, strip, and download link
  lifted out of the scrolling column into a fixed band above a
  weighted midScroll), 1.23 kept it, and 1.24 re-applied it
  onto the 1.21 file — so 1.24 was never a true return to the
  proven assembly. 1.25 removes the band in every form:
  showDetail is rebuilt on 1.21's assembly VERBATIM — header,
  player, control strip, download link, and ALL sections
  (markers, placeholder, description, script section, sources,
  artifacts, adjustment note, action row) back inside the
  SINGLE scrolling column (one ScrollView, 0dp + weight 1),
  with only the position readout + Mark footer pinned below
  the scroller, exactly as 1.21 had it. Built by scripted
  anchored substitutions on the 1.21 backup file (each
  occurrence-asserted); the showDetail diff against 1.21 is
  confined to the script section, plus removal of the
  now-obsolete scriptScroll assignment. Kept from 1.24, all
  living inside the column: (1) turn-level follow-along
  (turnMap: turns at "Name: " line starts, pause-weighted
  words + 0.30s per internal sentence + 0.25s per turn break;
  live turn gold #f2cd7e + bold + wash
  BackgroundColorSpan(argb 55,242,205,126) on the live
  Spannable; advances only while playing, seeks tracked while
  paused); (2) the script window — framed box (CARD fill, 1dp
  LINE stroke, 10dp radius) holding a TextView with explicit
  MATCH_PARENT × 320dp params, ScrollingMovementMethod +
  vertical scrollbar; the follow-along scrolls it via its
  Layout (getLineForOffset → scrollTo, clamped) and never
  scrolls the outer page (no scrollIntoView — 1.21's page-jump
  complaint is solved by the window, not by pinning); a drag
  on the script text claims the gesture only for that drag
  (released on ACTION_UP / ACTION_CANCEL); (3) the Full /
  Succinct toggle — pills labeled exactly "Full" / "Succinct"
  with explicit WRAP_CONTENT × WRAP_CONTENT params on the
  window's header row; SharedPreferences "approve_ui" /
  "script_view_mode", default Full; Succinct shows only the
  current speaker section, with its own MATCH_PARENT × 320dp
  params. Everything else is 1.21's own code. Source backup:
  MainActivity.kt.bak-2026-11-14-v125 (the 1.24 source). APK
  6,135,197 bytes, SHA-256
  4b2181ce14caabf71b700f0098ba5710917c1418d95c3dfeb24d6442f3c4bf5e,
  signed with the "approve" keystore (cert SHA-256
  44d4b1d19e1fcb5d10199dc8e98e7bc6371d9d86d39f9e240ccfb8af36dc302e);
  published to software/approve.apk with the version JSON at
  both software/approve-version.json and
  approve/app-version.json; live download byte-identical to
  the local build and the live JSON returns 26 / 1.25.
  Awaiting Luddy's on-device verification.
- **1.26 (versionCode 27)** — 2026-11-14. Per-section ROLL-UP
  on the detail screen (Luddy, 2026-11-14: "be able to roll up
  all sections individually" — roll up, as in collapse; his
  follow-up correction of his own first wording). One feature
  added to the 1.25 build; nothing else changed. Every content
  section — Markers, Description (or Text), Script, Sources,
  Artifacts, and the adjustment-note section when present — now
  has its header row as its own roll-up toggle: the gold label
  at the left in the same styling as before, a chevron glyph at
  the right end of the row (▾ while the section is open, ▸
  while it is rolled up), and the WHOLE row as the tap target.
  Tapping rolls the section's body up (GONE) or unrolls it
  (VISIBLE). Bodies for the multi-line sections (Markers,
  Sources, Artifacts) group into a plain vertical container;
  the single-view bodies (Description text, adjustment note)
  toggle directly. State persists per section in
  SharedPreferences "approve_ui" — one boolean key each
  (rollup_markers, rollup_description, rollup_script,
  rollup_sources, rollup_artifacts, rollup_adjustment),
  default open for every section, applied whenever a detail
  screen opens. The Script section's header row keeps the Full
  / Succinct pills working exactly as before — the pills
  consume their own taps, so they never trigger the roll-up —
  and gains the chevron at the row's right end; rolling Script
  up hides the entire script window (frame and all). If Script
  is rolled up during playback, the follow-along keeps
  tracking but has nothing on screen to draw — no crash, no
  forced unroll. The placeholder block and the Adjust / Edit /
  Approve action row are NOT sections and stay always visible.
  The screen assembly is 1.25's untouched: one scrolling
  column holding header, player, strip, download link, and all
  sections, with only the position + Mark footer pinned below;
  the follow-along, the script window mechanics, and the Full
  / Succinct toggle are unchanged. Source backup:
  MainActivity.kt.bak-2026-11-14-v126 (the 1.25 source). APK
  6,136,181 bytes, SHA-256
  8df5b0c0bb756a3b0a37d169b393e1edb31f1e31a0d96a2ab15c1fcc8c315431,
  signed with the "approve" keystore (cert SHA-256
  44d4b1d19e1fcb5d10199dc8e98e7bc6371d9d86d39f9e240ccfb8af36dc302e);
  published to software/approve.apk with the version JSON at
  both software/approve-version.json and
  approve/app-version.json; live download byte-identical to
  the local build and the live JSON returns 27 / 1.26.
  Awaiting Luddy's on-device verification.
- **1.27 (versionCode 28)** — 2026-11-14. The player-centered
  set, mirroring the six features shipped on the Approve page
  the same evening (Luddy, 2026-11-14: "build around the
  player" — all six approved; the sixth, keyboard controls, is
  a desktop-page feature and does not apply to the phone app).
  Every change is additive on the 1.26 detail assembly — the
  scrolling column, the weighted scroller arrangement, and the
  pinned position + Mark footer are untouched. (1) MARKER
  TICKS: one gold dot per marker rides on the seek bar in a
  transparent overlay (a new MarkerTickView) aligned to the
  bar's own track padding, so a dot sits where the thumb rests
  at the marker's position; tapping a dot seeks to ten seconds
  before the marker and plays (the established pre-roll, same
  as a marker row's time chip), and touches that miss every
  dot fall through to the bar, so seeking is unchanged. The
  bar keeps its exact place in the strip — it gains a frame so
  the overlay can sit on it. (2) SKIP ±30s: "−30s" and "+30s"
  control buttons flank the −15s / +15s pair in the transport
  row, same style and behavior. (3) PLAYBACK SPEED: a "Speed:
  N×" pill at the left of the strip's time row steps through
  0.75×, 1×, 1.25×, 1.5×, 2×; the choice persists
  (approve_ui / "playback_speed") and is applied through the
  media controller on every fresh media load and immediately
  on tap. (4) PER-ENTRY RESUME: the open entry's position is
  recorded (approve_ui / "resume_pos_<slug>", throttled to one
  save per five seconds off the position ticker, plus a save
  when leaving the entry and on destroy) and restored on the
  next load only when it is more than five seconds in and
  more than ten seconds from the end; reaching the end of an
  entry clears its spot, so a finished entry starts fresh.
  (5) LIVE MARKER TRACKING: the latest marker at or behind
  the playhead wears the script follow-along's gold wash
  (argb(55,242,205,126)) in the Markers section, updated off
  the same half-second ticker as the position readout.
  PlaybackService.kt is unchanged. Source backup:
  MainActivity.kt.bak-2026-11-14-v127 (the 1.26 source). APK
  6,140,681 bytes, SHA-256
  c3d2fbedffd88700529103087751cf1b9f7189eb95c7aea1c60141b1b8834a16,
  signed with the "approve" keystore (cert SHA-256
  44d4b1d19e1fcb5d10199dc8e98e7bc6371d9d86d39f9e240ccfb8af36dc302e);
  published to software/approve.apk with the version JSON at
  both software/approve-version.json and
  approve/app-version.json; live download byte-identical to
  the local build and the live JSON returns 28 / 1.27.
  Awaiting Luddy's on-device verification.

- **1.28 (versionCode 29)** — 2026-11-14. The actions move
  up under the player, mirroring the same evening's Approve
  page build (Luddy, 2026-11-14), plus the transport cleanup
  he directed with it. Every change is minimal and additive
  on the 1.27 detail assembly — the scrolling column, the
  weighted scroller, and showDetail's assembly are
  untouched, and there is still no pinned head band (the
  v1.22–v1.24 lesson): (1) SKIP ±15s REMOVED: the −15s /
  +15s transport buttons and their listeners are gone; the
  row is now previous, −30s, play/pause, +30s, next.
  (2) WRAP-AROUND SKIP ICONS: the ±30s buttons carry a new
  SkipIconView — a rounded circular arrow curving around a
  centered bold "30" (counter-clockwise, arrowhead at the
  top left, for back; clockwise, arrowhead at the top
  right, for forward) — drawn as a ~295° arc with round
  caps plus a filled tangent arrowhead, on the transport
  row's usual filled rounded ground; the tap behavior is
  unchanged (seek ∓30,000 ms). (3) ACTION ROW UNDER THE
  STRIP: Adjust / Edit / Approve (Pre- forms on content
  entries) sit in a row directly under the player strip,
  with a "⚑ Mark issue" button at the far right; the
  buttons invoke the same flows (showAdjustDialog /
  showEditor / showApproveConfirm / showMarkerDialog) and
  carry the same disabled state once an entry is decided.
  For media entries the in-flow action row further down is
  no longer added — the actions moved, they are not
  duplicated; text entries, which have no strip, keep the
  in-flow row. (4) FULL-WIDTH MARK BAR: the pinned bottom
  footer is now a single full-width button reading
  "⚑ Mark issue at <position> / <duration>"; the button
  doubles as the position readout (it is positionLabel, so
  the half-second ticker keeps its label current) and a
  tap anywhere on it opens the same marker dialog,
  capturing the live position, disabled under the same
  decided condition as the old Mark button.
  PlaybackService.kt is unchanged. Source backups:
  MainActivity.kt.bak-2026-11-14-v128 and
  app/build.gradle.kts.bak-2026-11-14-v128 (the 1.27
  sources). APK 6,141,625 bytes, SHA-256
  36d20d5c232a9118d5a0bd431e595ac1ffe75c60a84e0304de0e5cdaa2c8f8b7,
  signed with the "approve" keystore (cert SHA-256
  44d4b1d19e1fcb5d10199dc8e98e7bc6371d9d86d39f9e240ccfb8af36dc302e);
  published to software/approve.apk with the version JSON
  at both software/approve-version.json and
  approve/app-version.json; live download byte-identical
  to the local build and the live JSON returns 29 / 1.28.
  Awaiting Luddy's on-device verification.

- **1.29 (versionCode 30)** — 2026-11-14. One small
  removal on top of 1.28, at Luddy's direction: the
  previous / next track buttons (⏮ / ⏭, wired to
  seekToPreviousMediaItem / seekToNextMediaItem) at the
  ends of the detail transport row are gone — the app
  loads one entry at a time, so they had nothing to jump
  to. The buttons and their click listeners are deleted
  and the row's weighted layout loop now carries exactly
  three controls: the −30s wrap icon, play/pause, and
  the +30s wrap icon. Nothing else changed — no other
  feature, layout, or behavior edits; PlaybackService.kt
  is unchanged. Source backups:
  MainActivity.kt.bak-2026-11-14-v129 and
  app/build.gradle.kts.bak-2026-11-14-v129 (the 1.28
  sources). APK 6,141,705 bytes, SHA-256
  92bc6b1cd574a9afd271c5338b6865bf5bccdcfc9b9cfc568898269e5336f9d6,
  signed with the "approve" keystore (cert SHA-256
  44d4b1d19e1fcb5d10199dc8e98e7bc6371d9d86d39f9e240ccfb8af36dc302e);
  published to software/approve.apk with the version JSON
  at both software/approve-version.json and
  approve/app-version.json; live download byte-identical
  to the local build and the live JSON returns 30 / 1.29.
  Awaiting Luddy's on-device verification.

- **1.30 (versionCode 31)** — 2026-11-14. Playback speed
  moves into a three-dots menu, at Luddy's direction. The
  "Speed: N×" pill (v1.27) is removed from the left of the
  strip's time row — the button, its cycling handler
  (cycleSpeed), and the speedButton field are all gone;
  the strip's time text stays at the right of the time row
  as before. A "⋮" button built with the transport row's
  own controlButton() sits at the right end of that row,
  in the same weighted layout loop as the −30s wrap icon,
  play/pause, and the +30s wrap icon. Tapping it opens an
  anchored PopupMenu (framework android.widget.PopupMenu,
  matching the app's Material theme — no dialog needed)
  listing 0.75× / 1× / 1.25× / 1.5× / 2× as an exclusive
  checkable group with the active rate checked; selecting
  a rate runs setSpeed(), which persists it to the
  approve_ui store under playback_speed and applies it via
  MediaController.setPlaybackSpeed immediately, and
  loadMediaFor still re-applies the persisted rate on
  every fresh load — the v1.27 speed behavior is intact,
  only its control surface moved. Nothing else changed;
  PlaybackService.kt is unchanged. Source backups:
  MainActivity.kt.bak-2026-11-14-v130 and
  app/build.gradle.kts.bak-2026-11-14-v130 (the 1.29
  sources). APK 6,142,145 bytes, SHA-256
  b5f436d17d6f9ddbc53bec4ac0fa769d54f88af7b430be9a02cde63a702a3c7b,
  signed with the "approve" keystore (cert SHA-256
  44d4b1d19e1fcb5d10199dc8e98e7bc6371d9d86d39f9e240ccfb8af36dc302e);
  published to software/approve.apk with the version JSON
  at both software/approve-version.json and
  approve/app-version.json; live download byte-identical
  to the local build and the live JSON returns 31 / 1.30.
  Awaiting Luddy's on-device verification.

- **1.32 (versionCode 33)** — 2026-11-21. Scroll fix for
  the 1.31 artifacts window, from Luddy's live test of
  1.31 the same day ("Artifacts don't scroll" — and on
  clarification, manual scrolling was dead too, not just
  the follow-along). Root cause, found by reproducing the
  defect in a Robolectric harness driving the real view
  hierarchy: the window IS a genuine ScrollView, but in
  1.31 the gesture claim that stops an ancestor scroller
  from stealing a drag (requestDisallowInterceptTouchEvent,
  the same pattern the script window uses) sat on the
  ScrollView itself. A drag on the list starts on a ROW —
  the rows are tappable link TextViews and consume the
  touch DOWN themselves — so the window's listener never
  ran, no claim was ever made, and the outer page
  scroller intercepted every drag on the list. The claim
  now lives on each row, aimed at the window's parent
  chain: everything above the window is disallowed while
  the window keeps its own intercept right and takes the
  drag over from the row. One subtlety the harness
  caught: the claim must NOT be released on
  ACTION_CANCEL, because a CANCEL reaches the row exactly
  when the window intercepts (the takeover the claim
  exists to enable); releasing there handed the rest of
  the drag back to the page (page stole it on the second
  move). Release is on ACTION_UP only; the window's own
  listener still releases when a gesture it owns ends.
  Harness evidence (ArtifactsScrollTest, kept in
  app/src/test): with a page taller than the screen, a
  drag starting on a row moved the PAGE 40px and left
  the list at scrollY 0 before the fix; after, the list
  scrolls to its maximum (252 of 552px content in a
  300px window) with the page scroller unmoved, and the
  follow-along drives the window to the last artifact
  (liveIdx 11, scrollY at max). This build also carries
  the measured-timing support for the follow-along
  highlight (per-turn start times consumed from the
  entries data when present, pause-weighted model as
  fallback). The timing data went live the same day —
  Worker deploy plus whisper-measured turn_times on all
  nine current Approve entries — and 1.32 as shipped
  consumes it, so no separate 1.33 was needed. Source
  backups: MainActivity.kt.bak-2026-11-21-v132
  and app/build.gradle.kts.bak-2026-11-21-v132 (the 1.31
  sources). APK 6,146,553 bytes, SHA-256
  015e1eda121ff1f0cb434312fa9320bb0c30ce6932763b39db13a1733c35d155,
  signed with the "approve" keystore (cert SHA-256
  44d4b1d19e1fcb5d10199dc8e98e7bc6371d9d86d39f9e240ccfb8af36dc302e);
  published to software/approve.apk with the version JSON
  at both software/approve-version.json and
  approve/app-version.json; live download byte-identical
  to the local build and the live JSON returns 33 / 1.32.
  Awaiting Luddy's on-device verification.
- **1.31 (versionCode 32)** — 2026-11-21. Three changes at
  Luddy's direction, matched on the Approve page the same
  day. (1) Section order in the review screen: the script,
  then Artifacts, then Sources at the bottom of the list —
  episode and Content Pre-Approval items alike (Sources
  previously sat between the script and Artifacts).
  (2) Artifacts follow-along: during playback the artifact
  whose story segment is being spoken is lit with the
  script's own live style (gold rgb(242,205,126) + bold +
  the faint wash) and the Artifacts list — now a windowed
  scroll view (300dp once it holds more than four rows) —
  scrolls to keep it in view. Activation times ride the
  SAME pause-weighted turn map as the script highlight:
  each artifact's item summary is matched to the turn with
  the strongest word overlap, searching only forward from
  the previous artifact's turn (artifacts are recorded in
  story order); unmatched artifacts are interpolated in
  turn space between matched neighbours, and artifacts
  sharing a turn are staggered inside its span. The live
  row tracks seeks while paused and scrolls only while
  playing, exactly as the script window does. (3) The
  transport skip pair now jumps 15 seconds (was 30), and
  SkipIconView is redrawn in the Approve page's own
  rotate-cw / rotate-ccw glyph geometry — the v1.28
  freehand arc-and-triangle glyphs rendered both
  directions as near-identical up-arrows and appeared
  reversed to Luddy; back now sits at the top left curving
  counter-clockwise, forward at the top right curving
  clockwise, each around a centered "15". Source backups:
  MainActivity.kt.bak-2026-11-21-v131 and
  app/build.gradle.kts.bak-2026-11-21-v131 (the 1.30
  sources). APK 6,145,285 bytes, SHA-256
  4c1c335bcae7988774f6161de30c5b7e05ffa941642384ff0696558d01766e6f,
  signed with the "approve" keystore (cert SHA-256
  44d4b1d19e1fcb5d10199dc8e98e7bc6371d9d86d39f9e240ccfb8af36dc302e);
  published to software/approve.apk with the version JSON
  at both software/approve-version.json and
  approve/app-version.json; live download byte-identical
  to the local build and the live JSON returns 32 / 1.31.
  Awaiting Luddy's on-device verification.
- v1.34 (versionCode 35) — November 26, 2026: the entry list
  now runs in build order, at Luddy's direction ("run that
  approve app update now... Website, same treatment"). The
  refreshEntries sort changed from newest-first
  (sortByDescending addedAt) to: specials last (isSpecial —
  slug "-special-" or title "(Special)", the website
  builder's test), then added_at ascending, then slug.
  Entries keep their place regardless of state until
  published; publish_draft.py now preserves the original
  added_at across re-lists, so a correction pass never
  moves an entry. The Approve website received the identical
  treatment the same morning (build_approve.py
  _position_key). Source backups:
  MainActivity.kt.bak-2026-11-26-v134 and
  app/build.gradle.kts.bak-2026-11-26-v134. APK 6,146,841
  bytes, SHA-256
  7811e5f80443e79a99d741d79f8944c9ee4ed1ce1b3ad8e4abe3b79a1a7c74f8,
  MD5 de43df5a7bcc915a50b38a61d008ec6f, signed with the
  "approve" keystore (cert SHA-256
  44d4b1d19e1fcb5d10199dc8e98e7bc6371d9d86d39f9e240ccfb8af36dc302e);
  published to software/approve.apk (R2 etag = local MD5)
  with the version JSON at both
  software/approve-version.json and approve/app-version.json
  returning 35 / 1.34. Awaiting Luddy's on-device
  verification.
- v1.35 (versionCode 36) — November 26, 2026: show order
  leads the list sort, at Luddy's direction the same morning
  ("That should then be the order of the website and app
  pages, no?"). refreshEntries now sorts by showIndex
  (showOrder = the six PopTop categories in creation order,
  mirroring build_approve.py SHOW_ORDER; unknown categories
  fall after the six), then specials-last within the show,
  then added_at ascending, then slug. v1.34's flat
  build-order sort had AI Law Weekly sitting below Data
  Center Law and Treasury because the current entries'
  added_at stamps came from correction-delivery order, not
  show creation order. Source backups:
  MainActivity.kt.bak-2026-11-26-v135 and
  app/build.gradle.kts.bak-2026-11-26-v135. APK 6,146,997
  bytes, SHA-256
  874b63664819161a605f463dd92116640f66ac7a35fb0a7ee867aa72912c1039,
  MD5 4d42d078229584f15880127d11630fa5, signed with the
  "approve" keystore (cert SHA-256
  44d4b1d19e1fcb5d10199dc8e98e7bc6371d9d86d39f9e240ccfb8af36dc302e);
  published to software/approve.apk (R2 etag = local MD5)
  with the version JSON at both
  software/approve-version.json and approve/app-version.json
  returning 36 / 1.35. Awaiting Luddy's on-device
  verification.
- v1.36 (versionCode 37, 2026-11-26): entry cards now show
  the marker count (Luddy, 2026-11-26 — "allow both in all
  places"). A card whose entry has markers carries "⚑ N" at
  the right of its top row, next to the status label,
  mirroring the Approve website's list rows. Paired site
  change the same day: the website's list rows gained the
  runtime in their meta line, and the site list gained the
  "N items awaiting your review." count line the app already
  carried. APK 6,147,001 bytes, MD5
  cd634f21aa7465080e406250c17736ad, SHA-256
  794d69c4488674ce88842dfdf6ddd2e33d205aa9101126e691aa96d393326187;
  signer cert unchanged
  (44d4b1d19e1fcb5d10199dc8e98e7bc6371d9d86d39f9e240ccfb8af36dc302e);
  published to software/approve.apk (R2 etag = local MD5)
  with the version JSON at both
  software/approve-version.json and approve/app-version.json
  returning 37 / 1.36. Awaiting Luddy's on-device
  verification.
- v1.37 (versionCode 38, 2026-11-26): a play status bar is
  pinned in the detail footer directly above the Mark row
  (Luddy, 2026-11-26) — play/pause, the live position status,
  and the playback speed, nothing else; forward and back are
  not repeated (the +-15s pair already flanks the Mark button
  below). The play button runs the transport strip's toggle,
  the status text is refreshed by updatePositionLabel with the
  strip's own time text, and the speed button opens the same
  speed menu (its label follows setSpeed). Paired site change
  the same day: the Approve website's pinned bottom stack
  gained the same bar above its Mark bar. APK 6,147,465
  bytes, MD5 59488a104643b0875a830db68cce0783, SHA-256
  7aafb0f6ed8a0f1495cee033ce2d2f870b42816f2d77041c80122630f3d60cd8;
  signer cert unchanged
  (44d4b1d19e1fcb5d10199dc8e98e7bc6371d9d86d39f9e240ccfb8af36dc302e);
  published to software/approve.apk (R2 etag = local MD5)
  with the version JSON at both
  software/approve-version.json and approve/app-version.json
  returning 38 / 1.37. Awaiting Luddy's on-device
  verification.
- v1.38 (versionCode 39, 2026-11-26): the seek bar joins the
  pinned play status bar above the Mark row, INLINE in one
  row in the transport strip's own arrangement (Luddy,
  2026-11-26: "Bar should be inline with controls" / "Same
  format and color as top") — play/pause, seek bar with the
  gold marker ticks, position status, speed. Same 0-1000
  scale, same tick overlay with the 10-second pre-roll tap,
  driven by updatePositionLabel alongside the strip's bar.
  The Approve website's bottom bar carries the identical row;
  its seek bar also took the top bar's gold accent color.
  APK 6,147,965 bytes, MD5 7a0abaac1475b4b5524db547ea4b3ade,
  SHA-256
  c6017b19bd20561bbc56c7294e27cb33281e9095fe9efcc7ae80f2ef6ebdffcb;
  signer cert unchanged
  (44d4b1d19e1fcb5d10199dc8e98e7bc6371d9d86d39f9e240ccfb8af36dc302e);
  published to software/approve.apk (R2 etag = local MD5)
  with the version JSON at both
  software/approve-version.json and approve/app-version.json
  returning 39 / 1.38. Awaiting Luddy's on-device
  verification.
- **1.39 (versionCode 40)** — 2026-11-26. BISECT / repair
  build: Luddy's on-device check of 1.38 found every entry
  opening to a black screen with the player bar dead center
  and no content rendered; no crash was recorded (the app
  opens normally, no "app hit a problem" dialog), which puts
  the fault in the layout family of the 1.22–1.24 saga — views
  built but rendered as one dark block on his phone. 1.39 is
  the exact 1.37 source (source backup
  MainActivity.kt.bak-2026-11-26-v138) under a new version:
  the bottom stack keeps the play / status / speed row, and
  the 1.38 footer seek bar (weighted FrameLayout + MATCH_PARENT
  marker-tick overlay inside the pinned footer row) is backed
  out whole. If entries render on 1.39, the footer seek-bar
  construction is convicted and the bar returns built a safer
  way; if they still break, the 1.37 status row is next out.
  The 1.38 source is kept at
  MainActivity.kt.bak-2026-11-26-v139. APK 6,147,465 bytes,
  MD5 fc7f14be83f88d868148ba85d0dbe427, SHA-256
  7e78f5fc69a881b866db5aefb9f51b35a3bfd18fcfda8fe67f4ccec0e33ee0ce,
  signed with the "approve" keystore (cert SHA-256
  44d4b1d19e1fcb5d10199dc8e98e7bc6371d9d86d39f9e240ccfb8af36dc302e);
  published to software/approve.apk (R2 etag = local MD5) with
  the version JSON at both keys returning 40 / 1.39.
  Awaiting Luddy's on-device verdict.
- **1.40 (versionCode 41)** — 2026-11-26. The footer seek
  bar returns, built to the 1.25 lesson (explicit dp heights,
  nothing parent-relative in a weighted/pinned row): Luddy's
  1.39 check opened entries fine, convicting the 1.38 footer
  seek-bar construction — its marker-tick overlay carried a
  MATCH_PARENT height inside a weighted horizontal row, and
  on his phone the overlay seized the row's full height spec,
  ballooning the pinned footer to a full dark screen with the
  bar's contents gravity-centered ("black screen and player
  bar dead center"). 1.40 restores the 1.38 build (source
  backup MainActivity.kt.bak-2026-11-26-v139) with three
  bounds: the frame's slot in the status row is 0dp wide
  (weight 1) by an explicit 36dp high; the SeekBar fills that
  fixed frame; the tick overlay's height is an explicit 36dp,
  never MATCH_PARENT. Everything else is 1.38 verbatim (play,
  seek bar with gold ticks, status, speed inline above the
  Mark row). Source backup:
  MainActivity.kt.bak-2026-11-26-v140 (the 1.39 source). APK
  6,147,861 bytes, MD5 34e1f02b0692f03fbcd3d1daa381db54,
  SHA-256
  cfe90df3ade60866fd9de4c74d6f44542a3ba9deef3e41042c404eb95f016132,
  signed with the "approve" keystore (cert SHA-256
  44d4b1d19e1fcb5d10199dc8e98e7bc6371d9d86d39f9e240ccfb8af36dc302e);
  published to software/approve.apk (R2 etag = local MD5) with
  the version JSON at both keys returning 41 / 1.40.
  Awaiting Luddy's on-device verdict.
- **1.41 (versionCode 42)** — 2026-11-26. Defect-kind picker in
  the Mark flow (Luddy, same day): the Mark and Edit-marker
  dialogs gain a dropdown of the living defect-kind list —
  served with the entries payload from defect_kinds.json via
  the drafts manifest, with the nine current names bundled as
  fallback — plus a free-form "or type your own" field; a typed
  kind wins over the dropdown, and the picked/typed kind is
  stored on the marker (defect_kind) so it rides into the
  actions handoff and the Corrections log's classification.
  Marker rows show the kind as a gold "[Kind]" prefix on the
  note. Dialogs use explicit/wrap heights only (no
  parent-relative heights, per the 1.38/1.40 lesson). Source
  backup: MainActivity.kt.bak-2026-11-26-v141 (the 1.40
  source). APK 6,148,485 bytes, MD5
  a175beec6f553c35fe5ae6774b1aa032, signed with the "approve"
  keystore (cert SHA-256
  44d4b1d19e1fcb5d10199dc8e98e7bc6371d9d86d39f9e240ccfb8af36dc302e);
  published to software/approve.apk (R2 etag = local MD5) with
  the version JSON at both keys returning 42 / 1.41.
  Awaiting Luddy's on-device verdict.
- **1.42 (versionCode 43)** — 2026-11-27. Artifacts follow-along
  fix (Luddy, same day: "the artifacts were not at top of their
  own window when highlighted and some never even highlighted";
  section placement unchanged). Matching now takes the EARLIEST
  turn reaching 60% of the best forward overlap score instead
  of the single best turn — closing recap turns repeat every
  story's key terms and were vacuuming up late artifacts (on
  "Pay for the Wires First," artifacts 4–9 had landed at
  0.908–0.994). Artifacts sharing a turn spread across the
  turn's FULL span (was first half only). New end guard: starts
  clamped to 0.98, walked backward from the last artifact, then
  forward-checked, so every start is strictly increasing and
  reachable. The artifacts window now scrolls the live row to
  its TOP on every live change, playing or paused (was a
  minimal reveal-scroll, playing only). The Approve web page
  carries the identical algorithm (build_approve.py). Verified
  by a Python replica over every drafts-manifest entry plus
  the published "Eighty Escapes" package: all starts strictly
  increasing, all ≤ 0.98. The Robolectric artifacts harness
  exists but its Gradle test worker dies with a resultProcessor
  NPE in this sandbox on the UNMODIFIED 1.41 source too
  (control run) — pre-existing environment failure, no test
  results produced either way. Source backup:
  MainActivity.kt.bak-2026-11-27-v142 (the 1.41 source). APK
  6,148,757 bytes, MD5 4d0a7877cede7b16becae9fba1741145,
  signed with the "approve" keystore (cert SHA-256
  44d4b1d19e1fcb5d10199dc8e98e7bc6371d9d86d39f9e240ccfb8af36dc302e);
  published to software/approve.apk (R2 etag = local MD5) with
  the version JSON at both keys returning 43 / 1.42.
  Awaiting Luddy's on-device verdict.
- **1.43 (versionCode 44)** — 2026-11-27. Diagnostics module
  (Luddy, same day: "add a diagnostics module to the approve app,
  similar to what we have on the player app"). The Diag.kt
  backend (phase log, crash file, uncaught-exception handler) has
  been in this app since v1.2 and the startup crash dialog with
  it — the piece Approve never had was the VIEWER the Player has
  behind Settings → Diagnostics. Added: a "Diagnostics" item in
  the Options menu (second, right after User — the Player's
  placement; Check for Updates stays last) opening
  showDiagnostics(): the FULL diagnostics log
  (Diag.logTail 200,000) in a scrollable dialog with Copy
  (clipboard; "Diagnostics copied.") and Clear (wipes the log
  and the last-crash file; "Diagnostics cleared.") and Close —
  a line-for-line mirror of the Player's, in Approve's idioms
  (fully-qualified clipboard classes, SUB color). Plain
  scrolling dialog: no weighted/pinned rows, no parent-relative
  heights. Nothing else changed — playback, the v1.42 artifacts
  follow-along, markers, ordering, bottom stack untouched
  (source diff against the backup shows only the menu line, the
  new function, and its doc comment). The Player's Background
  Playback menu item was NOT mirrored (Player-specific battery
  exemption; see DIAGNOSTICS-MODULE-2026-11-27.md for the full
  side-by-side). Source backups:
  MainActivity.kt.bak-2026-11-27-v143 and
  build.gradle.kts.bak-2026-11-27-v143 (the 1.42 sources). APK
  6,148,957 bytes, MD5 944d48e9390802c73f4e86429d776909,
  signed with the "approve" keystore (cert SHA-256
  44d4b1d19e1fcb5d10199dc8e98e7bc6371d9d86d39f9e240ccfb8af36dc302e);
  published to software/approve.apk (R2 etag = local MD5) with
  the version JSON at both keys returning 44 / 1.43, and the
  public door (software.aniello.net/apps/approve-version.json)
  verified live at 44 / 1.43. Awaiting Luddy's on-device
  verdict.
- **1.44 (versionCode 45)** — 2026-12-06. Transport
  resilience in the HTTP layer — the one fix Luddy approved
  after the 2026-12-03 marker-delete failure
  (java.io.IOException "unexpected end of stream" at
  MainActivity.http: HttpURLConnection reused a pooled
  connection Cloudflare had already closed, so the POST's
  reply never arrived; the server side was verified fine).
  http() is now a wrapper over a single-attempt helper
  (httpAttempt): every connection carries "Connection:
  close", so no stale pooled socket is ever reused; and if
  an IOException (EOFException included) is thrown before
  any HTTP response code arrives, the wrapper retries
  exactly once on a fresh connection and flags the result
  with the new HttpResult.retried field. A received HTTP
  status — success or error — is never retried. One
  postAction special case, marker-delete only: a retried
  call answered 404 "unknown marker" is treated as success
  (the first attempt evidently deleted the marker before
  the connection died) and proceeds down the normal
  toast + refresh path. No other endpoint, no UI, no
  behavior, no layout changes (source diff against the
  backup is confined to HttpResult, httpAttempt/http, and
  that one postAction branch). Source backups:
  MainActivity.kt.bak-2026-12-06-v144 and
  app/build.gradle.kts.bak-2026-12-06-v144 (the 1.43
  sources). APK 6,149,245 bytes, MD5
  7f3f3eaddc296fe6dd3ff67900a07c56, SHA-256
  d8683807ce982f313b6e0d6e261d640bb37d4736df9717733574c31f459194ae,
  signed with the "approve" keystore (cert SHA-256
  44d4b1d19e1fcb5d10199dc8e98e7bc6371d9d86d39f9e240ccfb8af36dc302e);
  published to software/approve.apk (R2 etag = local MD5)
  with the version JSON at both software/approve-version.json
  and approve/app-version.json returning 45 / 1.44; live
  download verified byte-identical. Awaiting Luddy's
  on-device verification.

- **1.45 (versionCode 46)** — 2026-12-19. Stage filter on the
  list screen (Luddy, 2026-12-19), mirroring the Approve
  website's new filter: a "Stage:" label + spinner under the
  count line offers All stages (the default), Stage 1 —
  Preliminary Proposed Content, and Stage 3 — Production
  Content. Selecting a stage shows only that stage's entries
  across every show, rendered from the same ordered entry
  list, so filtered items keep their publish order; a
  "Showing N of M items." line and a "No items are in this
  stage right now." empty note cover the filtered states.
  View-only: no entry's stage, status, or order changes.
  Entry now parses the manifest's stage (the Worker's
  /approve/api/entries gained `stage: e.stage || null`,
  deployment fdc22f5363ca4ccebd85ad6c01a9d933); the effective
  stage matches build_approve.py — explicit stage wins,
  content without one is stage 1, episodes are stage 3. The
  filter row is a plain wrap-content row (no weighted/pinned
  row, no parent-relative heights). Source backups:
  MainActivity.kt.bak-2026-12-19-stagefilter and
  app/build.gradle.kts.bak-2026-12-19-v145. APK 6,150,333
  bytes, SHA-256
  a4dee966770535fcd653057c749b70cf75311dbade7f3b6a0a78ed6362498d33,
  signed with the "approve" keystore (cert SHA-256
  44d4b1d19e1fcb5d10199dc8e98e7bc6371d9d86d39f9e240ccfb8af36dc302e);
  published to software/approve.apk with the version JSON at
  both software/approve-version.json and
  approve/app-version.json returning 46 / 1.45; live
  download verified byte-identical. Awaiting Luddy's
  on-device verification.

- **1.46 (versionCode 47)** — 2026-12-20. Sort control on the
  list screen (Luddy, 2026-12-20), beside the stage filter and
  mirroring the Approve website's new Sort select: Date
  (publish order, the default — the load-time order is
  untouched), Show order (Luddy's production order: AI Weekly,
  Data Center Weekly, AI Law Weekly, Data Center Law Weekly,
  Treasury Weekly, Banking Weekly, Mergers and Acquisitions
  Newsletter, Muse News Weekly, Zero Day Concepts; entry date
  then manifest order within a show), and Stage, then
  substage (effective stage, then status in workflow order —
  pending, adjustment-requested, pre-approved, approved —
  then manifest order). The sort composes with the stage
  filter and persists in SharedPreferences across restarts.
  Entry now also parses series_id (already carried by
  /approve/api/entries — no Worker change) and records its
  API position as the manifest-order tiebreak. The sort row
  additions are plain wrap-content views (no weighted/pinned
  row, no parent-relative heights). Source backups:
  MainActivity.kt.bak-2026-12-20-v146 and
  app/build.gradle.kts.bak-2026-12-20-v146. APK 6,153,717
  bytes, SHA-256
  63d83647ca22850eca692de55bc8b367b45c097479d5158f0b6db29de8c105fe,
  signed with the "approve" keystore (cert SHA-256
  44d4b1d19e1fcb5d10199dc8e98e7bc6371d9d86d39f9e240ccfb8af36dc302e);
  published to software/approve.apk with the version JSON at
  both software/approve-version.json and
  approve/app-version.json returning 47 / 1.46; live
  download verified byte-identical. Awaiting Luddy's
  on-device verification.

- **1.47 (versionCode 48)** — 2026-12-20. Layout fix for the
  1.46 sort control, from Luddy's on-device report the same
  day ("not functional and positioned poorly"): in 1.46 the
  Stage and Sort spinners shared one horizontal row, and the
  Stage spinner's long labels ("Stage 1 — Preliminary
  Proposed Content") consumed most of the row, pushing the
  Sort label and spinner to the far right edge, partly
  off-screen and effectively untappable. The Sort control
  now sits on its OWN plain horizontal row directly under
  the Stage row, left-aligned the same way; every view in
  both rows is WRAP_CONTENT — no weighted or pinned row and
  no MATCH_PARENT heights anywhere (the v1.40 layout rule).
  The Stage filter's behavior, labels, and persistence are
  unchanged. Sort functionality audited, not just layout:
  the spinner listener, saveSortMode + showList re-render,
  apiIndex population in refreshEntries, and all three
  comparators were re-checked against the live 33-entry
  manifest in a simulation replicating the app's exact
  logic — Date, Show, and Stage orders are all distinct
  (Show differs from Date in 18 of 33 positions; Stage in
  30 of 33; Stage ends with the stage-3 adjustment-requested
  entry last, as designed). No functional bug found — the
  layout was the defect. Source backups:
  MainActivity.kt.bak-2026-12-20-v147 and
  app/build.gradle.kts.bak-2026-12-20-v147. APK 6,153,465
  bytes, SHA-256
  57e96603d97a9803ac0f10505a4e2c56d86fa65a6ae64321dcaf1fbc43a79d10,
  signed with the "approve" keystore (cert SHA-256
  44d4b1d19e1fcb5d10199dc8e98e7bc6371d9d86d39f9e240ccfb8af36dc302e);
  published to software/approve.apk with the version JSON at
  both software/approve-version.json and
  approve/app-version.json returning 48 / 1.47; live
  download verified byte-identical. Awaiting Luddy's
  on-device verification.
