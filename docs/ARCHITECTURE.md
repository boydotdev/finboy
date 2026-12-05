# Finboy — Architecture

## Stack & Pinned Versions

| Component | Pin |
|---|---|
| Gradle wrapper | `8.14.5` (`gradle-8.14.5-bin.zip`) |
| Android Gradle Plugin | `8.13.2` |
| Kotlin / Compose compiler / serialization plugin | `2.2.21` |
| JDK / JVM target | `17` |
| `minSdk` / `compileSdk` / `targetSdk` | `31` / `36` / `36` |
| Jetpack Compose BOM | `2025.10.01` |
| AndroidX Media3 (`exoplayer`, `exoplayer-hls`, `session`, `datasource-okhttp`, `ui`) | `1.9.4` |
| OkHttp (`okhttp`, `mockwebserver`) | `4.12.0` |
| Coil (`coil-compose`) | `2.7.0` |
| WorkManager (`work-runtime-ktx`) | `2.10.5` |
| kotlinx.serialization / kotlinx.coroutines | `1.8.x` / `1.10.x` (matching Kotlin 2.2.21) |
| Roborazzi + Robolectric | `1.50.0` + `4.16` (API 35 native graphics on JVM) |

- Single Gradle module (`app`), Gradle Kotlin DSL with `gradle/libs.versions.toml`.
- **No Hilt/Dagger, no Room/KSP, no Play Services, no Firebase.** One hand-written `AppContainer`
  and atomic JSON disk stores (`write temp -> fsync -> atomic rename`) so builds stay fast and
  deterministic.

---

## Package Ownership

| Package under `dev.boy.finboy` | Owns |
|---|---|
| `core.api` | `JellyfinApi`, Jellyfin DTOs, auth headers, endpoint resolution and playback profiles |
| `core.data` | `DiskStore`, auth and library repositories, playback outbox, settings and shared media types |
| `core.ui` | Theme, tokens, icons, BlurHash decoder and shared Compose primitives |
| `auth` | Server setup, Quick Connect and password sign-in |
| `browse` | Home, Library, Jellyfin Search and item detail |
| `requests` | Jellyseerr API, per-account sessions, catalog, request policy, detail sheet and history |
| `downloads.engine` | Planning, bundles, storage management and `DownloadWorker` |
| `downloads.ui` | Download queue, completed library and quality and batch sheets |
| `player` | Media3 video, audio service, mini-player and progress reporting |
| `app` | `MainActivity`, shell, deep links, `AppContainer` and process session sync |
| `settings` | Account and server editor, download and player preferences, update and Requests controls, diagnostics |
| `update` | Release feed, APK verification, install sessions, worker, result receiver and update UI |

## Jellyfin 12.4.0 Server Contract

### Authorization & Headers
Every authenticated request sends:
```
Authorization: MediaBrowser Client="Finboy", Device="<model>", DeviceId="<stable-uuid>", Version="<app-version>", Token="<access-token>"
```
`JellyfinApi` defaults the client version to `BuildConfig.VERSION_NAME`. Public-info and other pre-auth requests carry the MediaBrowser client-identification header and omit `Token`. Never log access tokens or passwords.

### Dual-Endpoint Resolution (`ServerEndpointResolver`)
Each `ServerProfile` stores:
- `primaryUrl`: HTTPS URL (e.g., `https://jellyfin.example.com`) or a private-network HTTP URL described under [Cleartext Scope](#cleartext-scope)
- `directUrl`: optional LAN or Tailscale URL (e.g., `http://192.168.1.20:8096`)
- `serverId`: verified Jellyfin `ServerId`

On app start and network-change callbacks:
1. If `directUrl` is set, issue `GET <directUrl>/System/Info/Public` with a **1,200 ms** timeout.
2. If it returns HTTP 200 and `Id == serverId`, set active route = `DIRECT` (`directUrl`).
3. Otherwise probe `primaryUrl` with a **5,000 ms** deadline and the same identity check. Emit `REMOTE` for a
   match or `OFFLINE` if neither endpoint matches.
4. HTTP URLs must pass both Android network security and the Jellyfin dispatch allowlist.
   See [Cleartext Scope](#cleartext-scope).

Initial discovery gives the primary public-info call **10,000 ms**. A supplied direct URL gets the
short direct probe. Settings uses `AuthRepository.probeDirectUrl(url, expectedServerId)` and
`AuthRepository.probePrimaryUrl(url, expectedServerId)` for the corresponding endpoints.

### Verified Endpoints Used by Finboy

| Area | Endpoint | Notes |
|---|---|---|
| Discovery | `GET /System/Info/Public` | Server name, version, `Id` |
| Quick Connect | `GET /QuickConnect/Enabled`, `POST /QuickConnect/Initiate`, `GET /QuickConnect/Connect?secret=`, `POST /Users/AuthenticateWithQuickConnect` | Primary sign-in (`Enabled == true` on Fin) |
| Password Auth | `POST /Users/AuthenticateByName` | `{Username, Pw}` |
| Libraries | `GET /UserViews` | Returns Movies, Shows, Sets, YT dynamically |
| Home | `GET /UserItems/Resume`, `GET /Shows/NextUp`, `GET /Items/Latest` | Request `Fields=PrimaryImageAspectRatio,BasicSyncInfo,Overview,MediaSources,MediaStreams,RunTimeTicks,Genres,UserData,People,Chapters,Trickplay,SortName,DateCreated` + `ImageTypeLimit=1` + `EnableImageTypes=Primary,Backdrop,Thumb` |
| Browse / Search | `GET /Items`, `GET /Items/{itemId}`, `GET /Shows/{seriesId}/Seasons`, `GET /Shows/{seriesId}/Episodes`, `GET /Items/{itemId}/Similar` | Cursor/offset paging (`StartIndex`, `Limit`), `SortBy`, `SortOrder`, `Filters`, `SearchTerm` |
| Images | `GET /Items/{itemId}/Images/{imageType}?tag=&fillWidth=&quality=85` | Use the image owner’s ID and tag for sized requests and immutable Coil cache keys. Audio album and parent image references are decoded from item metadata. |
| Playback | `POST /Items/{itemId}/PlaybackInfo` | Sends `DeviceProfile` → returns `MediaSources[]` with `SupportsDirectPlay`, `TranscodingUrl`, `PlaySessionId` |
| Media Segments | `GET /MediaSegments/{itemId}` | Intro / Outro / Recap skip timestamps |
| Trickplay | `GET /Videos/{itemId}/Trickplay/{width}/tiles.m3u8` & `/{index}.jpg` | Optional scrub thumbnails; degrade gracefully on 404 |
| Subtitles | `GET /Videos/{itemId}/{mediaSourceId}/Subtitles/{index}/Stream.vtt` | Text sidecar download (`subrip`/`ass`/`webvtt`) |
| Direct Download | `GET /Items/{itemId}/Download` | HTTP `Range` resumable original file |
| Audio Stream | `GET /Audio/{itemId}/universal` or `GET /Audio/{itemId}/stream.m4a` | Compact/Balanced audio transcode or direct |
| Transcode Stop | `DELETE /Videos/ActiveEncodings?deviceId=&playSessionId=` | Frees server FFmpeg / temp segments immediately on download complete or cancel |
| Watch State | `POST /Sessions/Playing`, `POST /Sessions/Playing/Progress`, `POST /Sessions/Playing/Stopped`, `POST /UserPlayedItems/{itemId}`, `DELETE /UserPlayedItems/{itemId}`, `POST /UserFavoriteItems/{itemId}` | Progress ticks = milliseconds × 10,000 |

---

## Offline Download Engine Contract (`downloads.engine`)

### Storage Layout (App-Private External Files Dir)
Root: `context.getExternalFilesDir("finboy-downloads")` (falls back to `filesDir/finboy-downloads`).
Never requires `WRITE_EXTERNAL_STORAGE`; deleted automatically if app is uninstalled.

```
finboy-downloads/
  index.json                   # Atomic JSON catalog of all queued/active/paused/completed/failed items
  <downloadId>/
    meta.json                  # Offline MediaItem snapshot (title, series, episode, overview, runtime, streams)
    poster.jpg                 # Compact cached artwork (<= 150 KB)
    backdrop.jpg               # Optional compact backdrop
    subs/
      sub_<index>_<lang>.vtt   # Sidecar WebVTT subtitle files
    # Mode A — Direct / Audio download:
    media.<ext>                # Single resumable file (Range requests via media.<ext>.part -> rename)
    # Mode B — Segmented fMP4 HLS download:
    hls/
      init.mp4                 # #EXT-X-MAP initialization segment
      seg_00000.m4s            # ~6s fMP4 media segments (.part -> atomic rename)
      ...
      index.m3u8               # Rewritten local HLS playlist referencing relative filenames
```

### How the local fMP4 HLS bundle works

1. The engine fetches short segments individually, which bounds the work lost to a tunnel timeout.
2. On resume it verifies the initialization segment and saved segment receipts before reusing a prefix.
3. The final playlist references the files in place. Finboy can play the bundle without a remux step or a second copy.
4. Media3 uses `HlsMediaSource` for the local playlist and `MergingMediaSource` to attach selected sidecar subtitles.
5. The engine attempts `DELETE /Videos/ActiveEncodings` for negotiated encodes. Cancel removes unfinished
   transfers and Delete removes completed bundles. On startup the store validates `index.json` before sweeping orphans.

### Download Planner (`DownloadPlanner`)

The engine uses the shared `QualityProfile` targets and the source selected by
`DownloadRequest.mediaSourceId`. The side-effect-free estimator is

```kotlin
DownloadPlanner.estimate(request: DownloadRequest, serverSupportsHevc: Boolean? = null): DownloadEstimate
```

For an unknown server codec, display both ends of the range and reserve the upper bound.
The direct-copy comparison uses the lower bound in that case. An explicit bitmap burn-in
requires an encode even when the source qualifies for direct copy.

- **Size estimation**:
  - Original profiles (`profile.isOriginal`) use `source.sizeBytes` or estimate from duration
    and bitrate when available.
  - Transcoded profile: `durationSec * (targetVideoBps + targetAudioBps) / 8 * 1.05` (5% container/overhead margin).
- **No-Bloat Direct Guard**:
  - If `!profile.isOriginal` AND `source.isDirectlyPlayableOnAndroid()` AND `source.sizeBytes > 0`
    AND `source.sizeBytes <= estimatedTranscodeBytes * 1.15`, the plan selects
    `TransferMode.DIRECT_NO_BLOAT` instead of transcoding!
- **Subtitle handling**:
  - Text streams (`srt`/`subrip`/`ass`/`ssa`/`vtt`/`webvtt`) are downloaded as sidecar `.vtt` files
    using `SubtitleProfile.method = "External"`.
  - Explicit bitmap burn-in (`pgssub`/`dvdsub`) uses `SubtitleProfile.method = "Encode"`,
    a selected source and track, and a "Burned-in subtitles" badge.

### Background Execution
- `WorkManager` unique work chain (`finboy-download-queue`) executing `DownloadWorker`
  (one active transfer at a time to protect server transcode slots and device I/O).
- Android 14–16 foreground service type: **`dataSync`** (`FOREGROUND_SERVICE`,
  `FOREGROUND_SERVICE_DATA_SYNC`) — explicitly designed by Android for user-initiated data transfer.
- Respects `NetworkType.UNMETERED` when Wi-Fi-only is enabled.
- Exposes reactive `DownloadManager.snapshot: StateFlow<DownloadSnapshot>` containing active transfer
  progress, queued/paused/failed items, completed items, total Finboy bytes, device free bytes,
  and storage cap status.

---

## Stable Cross-Package Interfaces

Feature screens use the following repository, player and shell contracts.

| Interface | Consumer(s) | Contract |
|---|---|---|
| `core.api.JellyfinApi` | repositories, player and engine | Default client version is `BuildConfig.VERSION_NAME`. Shared `ITEM_FIELDS` includes `SortName` and `DateCreated`. |
| `core.data.AuthRepository` | `auth`, `settings`, `app` | `session: StateFlow<AuthSession?>`, `routeState: StateFlow<RouteState>`, `servers: StateFlow<List<ServerProfile>>`, `accounts: StateFlow<List<SavedAccount>>`. Suspend operations include `discover(primaryUrl, directUrl)` (10 s primary discovery), `probeDirectUrl(url, expectedServerId)` (1.2 s), `probePrimaryUrl(url, expectedServerId)` (5 s), `quickConnectEnabled(server)`, `startQuickConnect(server)`, `pollQuickConnect(server, secret)`, `authenticateWithQuickConnect(server, secret)`, `authenticateWithPassword(server, username, password)`, `resolveEndpoint()`, `switchServer(serverId)`, `switchAccount(accountKey)`, `updateServer(server)`, and `signOut()`. |
| `core.data.LibraryRepository` | `browse`, `app` | `views: StateFlow<List<LibraryView>>` is the active account's library list. `home: StateFlow<HomeSnapshot>` carries an owner key. Suspend operations include `refreshHome()`, `browseLibrary(query): ItemPage`, `itemDetail(id): MediaItem`, `seriesSeasons(id)`, `seasonEpisodes(seriesId, seasonId)`, `similarItems(id)`, `search(query, offlineOnly)`, `togglePlayed(id, played)`, and `toggleFavorite(id, fav)`. |
| `core.data.DownloadManager` | `browse`, `downloads.ui`, `player`, `settings` | `snapshot: StateFlow<DownloadSnapshot>`. Suspend operations include `estimate(item: MediaItem, profile: QualityProfile): DownloadEstimate`, `enqueue(request: DownloadRequest): String`, `enqueueBatch(requests: List<DownloadRequest>): List<String>`, `pause(id: String)`, `resume(id: String)`, `cancel(id: String)`, `delete(id: String)`, and `deleteWatched()`. The player calls `localPlayableForPlayback(itemId)` to serialize lookup with catalog changes. `localPlayableFor(itemId)` and `localPlayableByDownloadId(downloadId)` return `LocalPlayableMedia?` synchronously. The engine sets `LocalPlayableMedia.downloadId` to the matching entry ID. |
| `core.data.PlaybackController` | `player`, `browse`, `downloads.ui`, `app` | `nowPlayingAudio: StateFlow<AudioNowPlaying?>`, `playbackErrors: Flow<String>`, and synchronous commands `openVideo(itemId: String, startPositionMs: Long? = null)`, `openVideo(itemId: String, startPositionMs: Long?, selection: VideoTrackSelection?)`, `playAudio(itemId: String)`, `playAudio(itemId: String, startPositionMs: Long?)`, `toggleAudioPlayPause()`, and `stopAudio()`. |
| `core.data.AudioPositionRepository` | `player`, `browse`, `downloads.engine` | Owner-gated `positions: StateFlow<Map<String, AudioPosition>>` exposes unfinished positions keyed by Jellyfin item ID. Home reads `entries` to see unfinished positions and reset markers together. `protectedItemIds` covers unfinished positions and playback leases for download cleanup. |
| `core.data.PlaybackSyncOutbox` | `player`, `app`, `downloads.engine` | `pending: StateFlow<List<PendingPlaybackEvent>>`, `bindToCurrentAccount(): PlaybackProgressRecorder`, and suspend operations `recordProgress(itemId, posTicks, isPaused)`, `recordStopped(itemId, posTicks, completed)`, `flushPending()`, and `retryFailed()`. The bound recorder also accepts `PlaybackReportContext` for durable progress/stop replay with a token and format check on `playSessionId`. |
| `core.data.SettingsRepository` | `settings`, `downloads.engine`, `player`, `app` | `settings: StateFlow<AppSettings>` and suspend operations `update(transform: (AppSettings) -> AppSettings)` and `set(settings: AppSettings)`. |
| `core.data.ArtworkRequests` | `browse`, `downloads.ui`, `player` | `request(accountKey, ref: ArtworkRef, widthPx): ImageRequest?` and the item ID, type and tag overload use route-independent keys. Requests without credentials use the cache only. Offline views can use bundle artwork. |
| `core.data.VideoTrackSelection` | `browse`, `downloads.ui`, `app`, `player` | Primary constructor fields are `audioStreamIndex: Int? = null`, `subtitleStreamIndex: Int? = null`, `downloadId: String? = null` and `localOnly: Boolean = false`. A secondary constructor carries `mediaSourceId` for Detail. |
| `StreamingQuality.toStreamQuality()` and `player.VideoRestoreState` | `settings`, `player` | New sessions map the saved default. Restored sessions use their effective `selection` and `streamQuality`. |
| `app.AppRouteActions` and `settings.SettingsActions` | `browse`, `downloads.ui`, `settings`, `app` | The default Settings screen forwards `onAddAccount` to the shell. `onPlayVideoWithTracks` carries the optional selection. `onPlayAudioFrom` carries an explicit audio start offset. |

The quality extension lives in `dev.boy.finboy.player`. Its receiver is `dev.boy.finboy.core.data.StreamingQuality`.

---

## N4 Player: Integration Contracts

The production application supplies this player factory to the existing app container.

```kotlin
playbackFactory = { c ->
    FinboyPlayback.create(c.appContext, c.api, c.auth, c.library, c.downloads, c.settings,
        c.playbackSyncOutbox, c.imageLoader, c.audioPositions)
}
```

- `FinboyApplication` implements `PlayerHost { val playbackController: PlaybackController }`.
  The Activity and service first look up `PlayerRuntime.current`, then use the application
  interface to resolve the same `FinboyPlaybackController`.
- `FinboyApp` places `MiniPlayerBar(playback: PlaybackController, modifier: Modifier = Modifier, imageLoader: ImageLoader? = null)`
  above `NavigationBar` in `Scaffold.bottomBar`. The bar owns the expanded audio sheet and takes
  zero height when no audio is active.
- `PlaybackController.openVideo(itemId: String, startPositionMs: Long? = null)` starts the
  dedicated Activity. `EXTRA_ITEM_ID = "dev.boy.finboy.player.ITEM_ID"` is a String.
  `EXTRA_START_MS = "dev.boy.finboy.player.START_MS"` is a Long in milliseconds. `-1`
  uses library resume, with progress below 5 seconds or beyond 95% starting at zero.
  `EXTRA_OWNER = "dev.boy.finboy.player.OWNER"` is the launching account key.
  `openVideoSession(itemId: String, startPositionMs: Long?, startPlaying: Boolean = true, expectedAccountKey: String? = null, selection: VideoTrackSelection? = null): VideoSessionHandle?`
  returns null for signed-out and mismatched owners. Activity state restores the current item,
  nullable playhead, user play intent, and owner from `restoreState(): VideoRestoreState`.
  The internal opener used by `VideoPlayerActivity` accepts restored `streamQuality: StreamQuality?`.
  `VideoPlayerSession.restoreState()` captures the effective audio/subtitle indices, media source,
  requested download ID, local-only flag and current stream quality. The Activity saves them in the
  instance-state bundle. Recreation uses that state even if the launch extras or Settings differ.
  The Activity finishes on the session's `closeRequests`.
- The selection-aware `PlaybackController.openVideo(itemId, startPositionMs, selection)` is additive.
  Its interface default calls the original two-argument method. The production controller passes
  the selection to the Activity. Null indices follow defaults and subtitle index `-1` disables subtitles.
  Local HLS offers the downloaded audio rendition. The resolver maps subtitle choices to available
  local tracks. A local-only launch fails if the requested copy is unavailable.
- A new video session reads `settings.settings.value.defaultStreamQuality.toStreamQuality()`.
  During a quality change the session reuses its reporter. A new play session ID from renegotiation
  does not get a fresh `/Sessions/Playing` start event.
- Video with a decoded aspect of at least 1.2 requests sensor landscape. Taller content follows
  user orientation. Rotate overrides that choice for the session, and PiP defers orientation changes.
- Audio launch protects the item during source resolution. `playAudio(itemId, null)` keeps the
  active audio session for the same item and owner and resumes it when paused. A new session uses
  the owner's saved position, clamped to duration, or cached and pending progress when no local
  entry exists. An explicit zero writes a reset marker and starts a new session at zero. Local
  copies use the Jellyfin item ID. The initial player state exposes the start offset.
  A process-owned FIFO binds captures to the owner, item and engine session. It orders the final
  capture before the next launch or reset. It checkpoints changed positions after ten seconds of
  active playback. A due checkpoint waits for an unknown duration to become eligible. Pause,
  committed seek, sleep expiry, stop, replacement, owner change, player error and audio service
  task removal or destruction also trigger capture. Errors use the last good playhead. Progressive
  audio enables constant-bitrate seeking. Captures require seekable media and a prepared playhead
  that reached the requested start. Playback end, positions below ten seconds, and positions in
  the final fifteen seconds commit reset markers. Failed writes remain eligible for retry, and a
  failed reset still takes effect in the current process.
- Audio's Coil requests and MediaSession artwork resolve item Primary, album Primary, then parent
  Primary. Notification metadata carries the resolved artwork URI, with remote reads through the
  owner-bound media call factory. The mini-player uses cached or local artwork while offline.
- The manifest adds the non-exported, single-task video Activity with PiP and handled
  configuration changes. The exported `AudioPlaybackService` declares type `mediaPlayback`
  and action `androidx.media3.session.MediaSessionService`. N4 adds
  `FOREGROUND_SERVICE_MEDIA_PLAYBACK` and shares N3's `FOREGROUND_SERVICE` and
  `POST_NOTIFICATIONS` declarations. The service accepts the app, notification controller,
  Auto and automotive controllers, and Android-trusted callers.

## Tests

JVM tests use scrubbed Jellyfin and Jellyseerr payloads and in-process MockWebServer. They cover
DTO decoding, route resolution, download planning and recovery, playback sync, Requests policy
and session isolation, and updater verification and recovery. Roborazzi renders state-based
Compose UI using Robolectric native graphics on API 35. Run `./gradlew testDebugUnitTest` for the
suite and `./gradlew recordRoborazziDebug` to write renders to `app/build/outputs/roborazzi`.

## N1 foundation contracts

The implementation is a single `app` Gradle module. Do not introduce duplicate types in downstream
packages. `core.api` contains the serialized Jellyfin DTOs, `ServerProfile`, `Route`, `RouteState`,
`ClientIdentity`, `JellyfinApi`, `ServerEndpointResolver`, and `PlaybackProfileBuilder`.
`core.data` owns `AuthSession`, `AuthRepository`, `LibraryRepository`, `BrowseQuery`, `HomeSnapshot`,
`PlaybackSyncOutbox`, `PendingPlaybackEvent`, `SettingsRepository` (alias `SettingsStore`),
`AppSettings`, `ThemeMode`, `AutoDeleteWatched`, and `StreamingQuality`.

The shared media types in `app/src/main/java/dev/boy/finboy/core/data/MediaContracts.kt` include `QualityProfile`,
`TransferMode`, `DownloadStatus`, `DownloadRequest`, `DownloadEstimate`, `DownloadEntry`,
`DownloadSnapshot`, `LocalSubtitle`, `LocalPlayableMedia`, `DownloadManager`, `VideoTrackSelection`, `AudioNowPlaying`,
and `PlaybackController`. N3 and N4 implement these interfaces; import or typealias the shared
values instead of redeclaring them. The stable observable is **`DownloadManager.snapshot`**, never
`state`. `NoOpDownloadManager` returns unavailable estimates/empty results and schedules nothing;
`NoOpPlaybackController` has no active audio and executes no playback.

`AppContainer` constructs the shared repositories before calling `downloadFactory` and then
`playbackFactory`. The latter can use `container.downloads`. The stable device UUID lives in
app-private preferences. Core atomic JSON stores under `filesDir` include `auth.json`,
`settings.json`, `library.json` and `playback-outbox.json`. Android backup is disabled.
Keep sessions, passwords, request authorization and Quick Connect secrets out of logs.
Jellyfin response decode errors omit the raw body and decoder cause.
The app calls `refreshSession()` after a session becomes active and on debounced default-network changes, resolving the endpoint before
flushing the account-scoped playback outbox and then refreshing home, so replayed progress appears in the fresh server snapshot. `MainActivity` constructs the container on `Dispatchers.IO` while a dark native loading surface draws; JSON parsing never blocks first composition. A failed store read draws a recoverable storage error with an explicit retry and preserves the durable files.

### UI and route contracts

- Browse and Downloads use `container.artwork.request(accountKey, itemId, imageType, tag, widthPx)`
  with `container.imageLoader`. Coil keys include those five values, so Direct and Remote share
  cached art within an account. With credentials the request adds Authorization. Without credentials
  it uses the saved primary URL for cache-only lookup, or returns null for an unknown account.
  Offline cards and heroes use a local bundle poster or backdrop when available.
- `auth.AuthUiState`, `AuthStep`, and `AuthActions` are pure render/input contracts.
  `AuthContent`, `ServerSetupContent`, `QuickConnectContent`, and `PasswordSignInContent` have no
  repository or network dependency. The signed-out adapter is `AuthScreen(repository, onAuthenticated)`.
  The additional `AuthScreen(repository: AuthRepository, onCancel: (() -> Unit)?, onAuthenticated: () -> Unit = {})`
  overload supports Settings' add-account dialog. Cancel or system Back cancels the operation and closes the dialog.
  Quick Connect checks availability, initiates, polls every two seconds for up to two minutes,
  authenticates only after approval, and offers retry/password fallback. The repository keeps one
  in-memory challenge and sends poll and exchange requests to the endpoint that issued its secret.
  Exchange clears the challenge, and the screen discards it when the flow ends or is abandoned.
  Passwords and Quick Connect secrets are memory-only.
- `app.FinboyApp(container, routeContent, itemContent)` accepts a composable `(AppRoute, AppRouteActions) -> Unit`
  to override feature routes. Saveable navigation state is keyed by `AuthSession.accountKey`.
  `AppRoute` exposes `HOME`, `LIBRARY`, `REQUESTS`, `DOWNLOADS` and `SEARCH` as tabs.
  `SETTINGS` opens from the shell toolbar.
  `AppRouteActions.onSelectRoute(AppRoute)` changes the shell route;
  `onOpenItem(String)` opens detail for the item ID;
  `onPlayVideo(String, Long?)` delegates to `PlaybackController.openVideo`;
  `onPlayVideoWithTracks(String, Long?, VideoTrackSelection?)` delegates to the new overload and
  defaults to the original video callback for other hosts. `onAddAccount()` opens Auth.
  `onPlayAudio(String)` delegates to `PlaybackController.playAudio`; `onRefresh()` resolves/replays/refreshes the active account.
  The `itemContent(String, AppRouteActions, onBack)` slot overrides browse detail.
  `AppShellContent` renders supplied content for offline and tab tests.

### Cleartext Scope

Self-hosted servers live on addresses that `network_security_config.xml` cannot express as
ranges, so the platform config permits cleartext and Kotlin enforces the policy before dispatch.
`EndpointSecurity.allowsCleartext(host)` accepts plain HTTP only for loopback (`localhost`,
`127.0.0.0/8`, `::1`, and the emulator's `10.0.2.2`), RFC 1918 LAN ranges (`10.0.0.0/8`,
`172.16.0.0/12`, `192.168.0.0/16`), the Tailscale CGNAT range `100.64.0.0/10`, IPv6 unique-local
addresses and `.local` mDNS names. Every other host requires HTTPS. The OkHttp
`EndpointSecurityInterceptor`, media helpers, and Jellyseerr URL normalization share this check.
Primary and direct URLs follow the same rule. The optional direct route must match the verified
server identity.

### Account Ownership and Observable Cache Updates

`AuthRepository.accounts: StateFlow<List<SavedAccount>>` exposes credential-free saved-account
rows (`accountKey`, `server`, `userId`, `userName`). Use `switchAccount(accountKey)` for an unambiguous selection when multiple users share a server. `switchServer(serverId)` also accepts an account key; Settings verifies edited endpoints before calling `updateServer(server)`, which resolves the route and persists the edits across saved accounts on that server. `credentialsFor(accountKey)` derives credentials
from one immutable session/route snapshot and refuses a different or offline owner.
`HomeSnapshot.accountKey` identifies the owner of its shelves. Browse consumers gate a snapshot by
`auth.session.value?.accountKey` before display; the app keys the signed-in composition and its
navigation state by the same value.

`LibraryRepository.observeItem(id): Flow<MediaItem?>` and
`observeBrowse(query): Flow<ItemPage?>` expose the refreshed result after a stale-while-revalidate
read. Browse collects these flows so a background refresh updates visible content. The repository
also exposes `similarItems(id)` and `updateLocalProgress(id, positionTicks, completed, ownerAccountKey)`.
The player captures the original owner at playback start. Delayed callbacks pass that owner.

Jellyfin 12.4.0 returns zero playback ticks for plain Audio and marks it played at start.
`AudioPositionRepository` uses one atomic `filesDir/audio-positions.json` with up to 100 entries per
account, including reset markers, and evicts the least recently updated. It applies to playable
audio at least five minutes long using metadata or measured duration. Snapshots keep identity,
runtime and the artwork fields used by the listening shelf. A reset marker overrides cached and
pending progress until a later checkpoint replaces it or eviction removes it. Confirmed sign-out
drops that owner's entries. Manual and automatic watched-copy cleanup skip audio with unfinished
positions and audio protected from launch until failure or session teardown. Local source lookup
waits for any concurrent cleanup decision to publish. Player reporting and Jellyfin's `Played` flag
retain their existing semantics.

Use `PlaybackSyncOutbox.bindToCurrentAccount(): PlaybackProgressRecorder` when playback begins.
Its `accountKey`, `recordProgress(itemId, posTicks, isPaused)`, and
`recordStopped(itemId, posTicks, completed)` remain bound to the original account after switching or
sign-out. The convenience methods directly on the outbox bind at invocation time and are intended
for immediate calls only. The bound recorder's progress and stop overloads accept
`context: PlaybackReportContext?`. The outbox persists `playSessionId`, `mediaSourceId`,
`playMethod`, `audioStreamIndex` and `subtitleStreamIndex` on each event. Older entries decode
with null fields and replay defaults the method to `DirectPlay`. `validatedPlaySessionId` accepts
1–128 visible ASCII characters from `!` through `~` and drops the ID if it equals the access token.
The outbox applies the guard when recording, loading, committing and replaying events.

`pending` includes terminal diagnostics; deleted items (404/410) retain
`terminalStatusCode` while allowing later items to sync. `retryFailed()` explicitly clears terminal
marks. Replay retains transient failures for a later flush. Coalescing consecutive progress for
the same owner and item preserves in-flight reports and terminal diagnostics. Completed stops
persist `stopReported` after Jellyfin accepts the stop, so replay after that checkpoint resumes
at marking the item played. Older records default to `stopReported = false`. The container
constructs the outbox before the library and passes `playbackSyncOutbox = playbackSyncOutbox` to
`LibraryRepository`. Pending nonterminal progress overlays refreshed Home, detail, and browse pages.

A concrete N3 engine must derive required server/user ownership from the active session when
accepting `DownloadRequest`, and scope `snapshot`, `localPlayableFor(itemId)` and `localPlayableByDownloadId(downloadId)` to that owner.
Nullable ownership defaults exist for construction convenience, not permission to mix accounts.
The N1 no-op never starts a transfer or claims local media exists.


`PlaybackProfileBuilder.downloadRequest(profile, mediaSourceId, audioStreamIndex,
subtitleStreamIndex, burnInBitmapSubtitles, serverSupportsHevc)` emits the selected source/track
indices alongside the device profile. Unknown HEVC capability requests `hevc,h264` at the H.264
upper bitrate bound; N3 inspects the returned codec and renegotiates with a known capability to
obtain the precise smaller HEVC target. Transcoded video uses six-second fMP4 HLS and stereo AAC.
Text subtitles remain external; download requests send `SubtitleStreamIndex = -1` unless bitmap
burn-in was explicitly selected with source and track indices. Forced compact audio uses
`audioStreamUrl(..., universal = false)` (`stream.m4a`, `Static=false`).

For downloader/player requests, resolve HLS children against their actual playlist URL, then use
`api.resolveMediaUrl(credentials, path)` and `api.mediaRequest(credentials, path, rangeStart)`
with `api.httpClient`. Remote Media3 requests use the account-bound `AuthorizedMediaCallFactory`,
which applies the policy to follow-up requests as well. The guard requires the verified origin
and Jellyfin mount, removes credential query parameters and alternate token headers, and sets
the Authorization header. Byte ranges are preserved and the shared client disables redirects.
`imageUrl` includes a sized width, quality, and immutable tag without access tokens. DTO decoding
runs on `Dispatchers.Default`. Library and download metadata keep item and track information while
excluding server file paths, delivery URLs, required HTTP headers, and open tokens.


The session-scoped app scheduler retries nonterminal pending playback at 1, 2, 4, 8, 16, then
30-second capped intervals while its account remains active. It re-probes while Offline, replays
when online, cancels on account change, and refreshes Home after the queue drains. Terminal
404/410 diagnostics are excluded. The connectivity path still replays immediately before refresh.
`PlaybackReplayTest` uses virtual time to check recovery on an unchanged network, the delay cap,
offline waiting, and owner cancellation. `AppRecoveryTest` restores A's saved bundle while the
persisted owner is B and verifies that A's item never opens; it also exercises container load retry.

The `views` flow remains available and checks the current account on reads, replay, and emission.
It yields an empty list while Home still belongs to the previous account. For a captured Home
snapshot, use `librariesFor(activeAccountKey)` and check its owner before rendering other shelves.
Item and page observers select by current account.

`LibraryRepository` now receives the complete `playbackSyncOutbox` (the optional `pendingPlayback`
flow remains for isolated pending-only consumers). It subscribes to both pending state and replay
acknowledgements, preserves acknowledged progress over older in-flight detail/page responses, and
returns the merged value on cold fetches. Pending first watches can insert cached metadata into
Continue Watching. Call `close()` to detach listeners and cancel the dedicated repository scope.
`cacheStorageError: StateFlow<String?>` preserves an in-memory library update if a derived-cache
write fails; the shell shows a nonblocking, retryable storage message while the outbox stays durable.

Non-Original video `PlaybackProfileBuilder.downloadRequest` calls require the selected source's
nonblank `MediaSourceInfo.id`, including when subtitles are disabled/sidecars. If metadata lacks
sources, make a discovery-only `PlaybackInfoRequest(isPlayback = false, autoOpenLiveStream = false)`
first, then include the selected source ID on the final request and HEVC/H.264 renegotiation.
The compatibility call `publicInfo(baseUrl, probe = true)` uses the 1.2 s direct deadline.
The resolver selects 1.2 s for direct and 5 s for primary. `AuthRepository.discover` gives the
initial primary probe 10 s. Each timed call includes dispatcher queue time and response decoding.

At 2× font size the bottom navigation uses icons for all five tabs with full accessible route
names, avoiding wrapped labels while preserving each native tab's touch target. Page headings
continue to name the active route. `AuthLargeFontTest` verifies 48dp minimum targets and scroll
reachability for both sign-in methods, password retry, Quick Connect fallback, and expired-code
retry in both themes.

### N3 runtime and offline consumers

The default download factory installs `EngineDownloadManager`. The activity,
`DownloadWorker`, and private `DownloadActionReceiver` use the same lazy
`FinboyApplication.container` through `ProcessAppContainer.get(context)` on IO.
The manifest merges `dataSync` into WorkManager's `SystemForegroundService` and
declares `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, and
`POST_NOTIFICATIONS`. The activity requests notification permission on Android 13+
when a transfer first needs it. WorkManager uses UNMETERED for Wi-Fi-only and
CONNECTED otherwise. The queue serializes transfers and persists paused and failed rows.

* Browse and Downloads collect `DownloadManager.snapshot`. Entries and local playback
  lookups follow the active server/user. Total bytes and free space cover the entire
  download volume and include other accounts' reservations for admission. In particular,
  `totalFinboyBytes` measures bundle files and the catalog, including partial data.
  A failed item keeps verified bytes for `resume(id)`. A storage-limit failure removes
  the partial bundle. `deleteWatched()` cleans watched completed downloads for this account.
* Settings reads `snapshot.lastServedVideoCodec` ("hevc", "h264", or null) from the latest
  completed HLS encode with a known codec in the visible catalog. Combine the H.264 result
  with `!settings.hevcTipDismissed` to show the tip. Use
  `DownloadEntry.hasBurnedInSubtitles` for the completed bundle's burn-in badge.
* The player takes `LocalPlayableMedia.uri`, `mimeType`, `mediaSourceId`, and `subtitles`
  from the newest valid completed copy via `localPlayableForPlayback(itemId)`, or a named copy via
  `localPlayableByDownloadId(downloadId)`. The engine checks ownership and the local file, then
  sets the nullable `LocalPlayableMedia.downloadId` to the entry ID. Subtitle paths are absolute files. The optional
  `posterUri` and `backdropUri` fields are local file URIs with null defaults for older
  records. Media paths and private bundle filenames belong to the engine.
* `app/proguard-rules.pro` keeps `dev.boy.finboy.downloads.engine.DownloadWorker` and
  `dev.boy.finboy.app.PlaybackSyncWorker` and their public `(Context, WorkerParameters)`
  constructors. WorkManager persists the worker class name for later runs.
* Resume journals verify file prefixes or segments before reuse. A changed initialization
  segment or playlist invalidates an incompatible HLS prefix. Test assets under
  `app/src/test/resources/fixtures/downloads/` include synthetic 854×480 HEVC/stereo AAC
  fragments, master/media playlists with relative references, and a WebVTT sidecar.

A transfer records each negotiated play-session ID in the owning bundle before fetching
the rendition. On retry or removal after process death, the engine attempts
`DELETE /Videos/ActiveEncodings` with that account's credentials and the installation
device ID. Recovery has a bounded deadline and local deletion also works offline.
A stale Cancel action preserves a completed copy. Use Delete to remove a completed copy.

## N5 downloads.ui consumer contract

All entry points below live in `dev.boy.finboy.downloads.ui`.

```kotlin
@Composable fun DownloadsScreen(container: AppContainer, actions: AppRouteActions, modifier: Modifier = Modifier)
@Composable fun DownloadQualitySheet(container: AppContainer, item: MediaItem, onDismiss: () -> Unit, onEnqueued: (String) -> Unit)
@Composable fun BatchDownloadSheet(container: AppContainer, title: String, episodes: List<MediaItem>, onDismiss: () -> Unit, onEnqueued: (List<String>) -> Unit)
@Composable fun rememberDownloadLauncher(container: AppContainer): DownloadLauncherHandle
@Composable fun DownloadSheetsHost(container: AppContainer, handle: DownloadLauncherHandle)
```

N2/N6 can remember a launcher in the account-scoped detail UI and render one
`DownloadSheetsHost(container, launcher)` alongside it. Wire the Download control to
`launcher.tap(item)` and `launcher.longPress(item)`. A tap uses the configured video or audio
default immediately when Always use default is enabled. A long press opens quality selection.
The host closes either sheet after enqueue succeeds. The direct sheet adapters hand the caller
the download ID for a single title or a list of download IDs for a batch.

Supply playable episode metadata from the library repository to
`launcher.batch(kind: BatchKind, episodes: List<MediaItem>, title: String? = null)`.
`BatchKind.NEXT_UNWATCHED` calls `nextUnwatched(episodes, count = 3, snapshot = …)` against
the current visible snapshot. It skips watched episodes and titles already in the queue or completed library.
`BatchKind.SEASON` accepts the supplied season's playable episodes in episode order. The batch
adapter accepts an already chosen list. Each request uses the first source ID when nonblank.
The engine binds server and user ownership. A completed video's Play action calls
`onPlayVideoWithTracks(entry.item.id, null, VideoTrackSelection(downloadId = entry.id, localOnly = true))`.
Audio uses `AppRouteActions.onPlayAudio(itemId)`. Each Play label identifies the title and profile. Pause, resume, cancel, and
delete target the download ID. Failed downloads retry via resume.

`DownloadsContent(DownloadsUiState, DownloadsActions)`,
`DownloadQualitySheetContent(QualitySheetState, QualitySheetActions)`, and
`BatchDownloadSheetContent(BatchSheetState, BatchSheetActions)` render supplied data.
`downloadsUiState(snapshot, settings, offline, error = null)` derives storage, queue, and
library rows. The default `FinboyApp` route renderer installs `DownloadsScreen` on
`AppRoute.DOWNLOADS`. N6 can also install it in a custom route renderer.

The quality adapter calls `DownloadManager.estimate(item, profile)` concurrently across
applicable profiles. Each row shows its per-item size estimate and free space after download.
For burn-in or explicit track/source selections, `DownloadPlanner.estimate`
supplies the mode and size. The upper-size difference adjusts the manager's remaining device
space. A larger plan also checks the cap after visible queued/downloading reservations.
The UI preserves a failing manager fit because remaining space clamps to zero and global
reservations can include other accounts. Batch previews sum known upper bounds and use the first
manager estimate to infer free space before the batch. The manager makes the authoritative
admission check on enqueue, including catalog writes and global reservations.

Byte labels use decimal units. The large-original advisory threshold is strictly greater
than 4 GiB (`4L shl 30`). Text tracks and one selected bitmap track can share a request.
Burn-in needs a nonblank media source ID and an encoded video profile. Always use default,
Wi-Fi only, and HEVC dismissal persist from their controls. Remember as default persists the
media-specific profile on submit before enqueue so a settings write failure can be retried.

## N2 browse consumer contract

`FinboyApp` hoists one `val browseSession = rememberBrowseSession(accountKey)` above the route branches.
The signed-in shell supplies the server name and route badge on Home. Pass
`showStatusHeader = false` to the Home adapter.

```kotlin
routeContent = { route, actions ->
    when (route) {
        AppRoute.HOME -> HomeScreen(container, actions, browseSession, showStatusHeader = false)
        AppRoute.LIBRARY -> LibraryScreen(container, actions, browseSession)
        AppRoute.REQUESTS -> RequestsScreen(container, accountKey, actions)
        AppRoute.DOWNLOADS -> DownloadsScreen(container, actions)
        AppRoute.SEARCH -> SearchScreen(container, actions)
        AppRoute.SETTINGS -> settingsContent(actions)
    }
},
itemContent = { id, a, back -> ItemDetailScreen(container, id, a, back) }
```

Browse mounts N5’s `rememberDownloadLauncher` and `DownloadSheetsHost` through
`BrowseDownloadHost`. Tap follows the saved quality preference, long-press opens the quality sheet,
and batch actions use `NEXT_UNWATCHED` or the selected `SEASON`. Audio Sets use
`AppRouteActions.onPlayAudio` → `PlaybackController.playAudio`. When the displayed video has an explicit audio or subtitle choice, Detail calls
`onPlayVideoWithTracks(targetId, startMs, VideoTrackSelection(sourceId, audioChoice, subtitleChoice))`.
Other video launches call `onPlayVideo(itemId, startMs)`. Both prefer a local copy by item ID.
Home inserts **Continue listening** after **Continue watching**. It shows the 20 most recently
updated unfinished positions from owner-gated snapshots, including offline. Legacy audio stays in
**Continue watching** until the store represents it with an unfinished position or a reset marker.
Detail offers timestamped **Resume** and **Start over** with time remaining. On audio cards and
Downloads rows, an unfinished position hides the watched badge. Music grid tiles and audio Detail
artwork use a 16:9 center crop. The audio Detail cover sits below the inset Back and More controls.

Offline browse uses local bundle artwork when available and cache-only artwork requests otherwise.
New audio downloads capture the same resolved Primary image as their poster.
Library sorting can use `SortName` and `DateCreated` from `JellyfinApi.ITEM_FIELDS`.

Public signatures in `dev.boy.finboy.browse`

```kotlin
@Composable fun HomeScreen(container: AppContainer, actions: AppRouteActions, browseSession: BrowseSession, modifier: Modifier = Modifier, showStatusHeader: Boolean = true)
@Composable fun LibraryScreen(container: AppContainer, actions: AppRouteActions, browseSession: BrowseSession, modifier: Modifier = Modifier)
@Composable fun ItemDetailScreen(container: AppContainer, itemId: String, actions: AppRouteActions, onBack: () -> Unit, modifier: Modifier = Modifier)
@Composable fun SearchScreen(container: AppContainer, actions: AppRouteActions, modifier: Modifier = Modifier)

@Composable fun HomeContent(state: HomeUiState, callbacks: HomeCallbacks, artwork: BrowseArtworkEnv = BrowseArtworkEnv(), modifier: Modifier = Modifier)
@Composable fun LibraryContent(state: LibraryUiState, callbacks: LibraryCallbacks, artwork: BrowseArtworkEnv = BrowseArtworkEnv(), modifier: Modifier = Modifier)
@Composable fun ItemDetailContent(state: ItemDetailUiState, callbacks: ItemDetailCallbacks, artwork: BrowseArtworkEnv = BrowseArtworkEnv(), modifier: Modifier = Modifier)
@Composable fun SearchContent(state: SearchUiState, callbacks: SearchCallbacks, artwork: BrowseArtworkEnv = BrowseArtworkEnv(), modifier: Modifier = Modifier)

class BrowseSession { var selectedLibraryId: String? }
@Composable fun rememberBrowseSession(accountKey: String?): BrowseSession
enum class BrowseBatchKind { NEXT_UNWATCHED, SEASON }
enum class DownloadAction { PAUSE, RESUME, CANCEL, DELETE, RETRY }
interface BrowseDownloadActions {
    fun onDownload(item: MediaItem)
    fun onDownloadOptions(item: MediaItem)
    fun onBatchDownload(kind: BrowseBatchKind, episodes: List<MediaItem>, title: String? = null)
    fun onTransferAction(downloadId: String, action: DownloadAction)
}
object NoOpBrowseDownloadActions : BrowseDownloadActions
@Composable fun BrowseDownloadHost(container: AppContainer, content: @Composable (BrowseDownloadActions) -> Unit)

data class ItemDownloadState(val activeTransfer: ActiveTransfer? = null, val completedCopy: CompletedCopy? = null) {
    data class ActiveTransfer(val downloadId: String, val status: DownloadStatus, val progress: Float, val bytesDownloaded: Long, val estimatedBytes: Long, val error: String?)
    data class CompletedCopy(val downloadId: String, val onDiskBytes: Long, val profileLabel: String)
}
fun DownloadSnapshot.stateFor(itemId: String): ItemDownloadState
fun DownloadSnapshot.hasLocalCopy(itemId: String): Boolean
```

## N6 app integration contract

- `FinboyApplication.container` is the synchronized lazy process graph. It installs the
  `FinboyPlayback.create(...)` factory shown in N4 and exposes `container.playback` through
  `PlayerHost.playbackController`. `AppContainer` retains injectable defaults. The engine
  download manager is created before playback. The video Activity owns PiP and the audio
  service keeps its launcher session activity.
- `FinboyApp` hosts browse, Requests, Downloads and Settings. Hosts may override `routeContent`,
  `itemContent`, `settingsContent` and `requestsContent`. `AppShellContent` accepts `content`,
  `miniPlayer` and `updateBanner` slots and a `snackbarHostState`. It shows a single strip
  outside item detail. Storage errors take first priority, then device offline on Requests
  or Jellyfin offline outside Requests and Downloads, then updates outside Settings. The shell
  collects `PlaybackController.playbackErrors` into short, dismissible snackbars.
- Account navigation saves the last 16 detail IDs. Back pops one detail at a time, reveals the
  selected route. Back from Settings returns to the previous tab, and Back from other non-Home
  tabs returns to Home. Selecting a route clears the stack.
  An item deep link replaces it with the single linked item.
- `ProcessAppContainer` starts `SessionSync` once when the application graph initializes.
  Signed-in account changes cancel the prior owner's jobs. Default-network events debounce for
  300 ms, then resolve the route, flush playback and refresh Home. The sibling retry loop uses
  capped backoff for that owner's non-terminal events. It re-probes the endpoint while Offline
  and flushes the outbox while online, refreshing Home when the queue drains. The connectivity
  flow is injectable. Manual refresh uses the same refresh path.
- The process graph also observes the active owner's playback outbox. Non-terminal events
  schedule `PlaybackSyncWorker` as unique `finboy-playback-sync` work with `KEEP`, a `CONNECTED`
  network constraint and exponential backoff starting at 30 seconds. WorkManager uses its
  default initializer and can wake playback sync when Android freezes the cached process.
  The worker uses the same process graph to resolve the endpoint, flush playback and refresh Home.
  It retries while that owner still has non-terminal events. Signing out cancels the work,
  and a worker that starts with a signed-out graph completes immediately.
- Home can render immediately from cache. For fresh, untouched navigation, the first completed
  endpoint refresh for the account in the process may select Downloads once if it resolves
  Offline, all the owner's Home shelves are empty and the visible snapshot has a completed
  download. Restored navigation, explicit navigation and deep links take precedence.
- `FinboyDeepLinks` accepts `finboy://home`, `finboy://library`, `finboy://requests`,
  `finboy://downloads`, `finboy://search` and `finboy://item/{itemId}`, with a raw item ID matching `[A-Za-z0-9-]{1,64}`.
  Tab URIs have no path. The exported MainActivity keeps the launcher filter and adds a
  `VIEW`/`DEFAULT`/`BROWSABLE` filter for `finboy` and `singleTop` delivery. The Activity handles
  creation and new intents and consumes each valid destination once for its bound signed-in owner.
  Links received while signed out are discarded when the graph is ready.
- Download notifications open Downloads through an immutable activity pending intent.
  Standalone Season detail uses its series ID or parent ID to load episodes, then opens the same
  batch sheet as the selected season on Series detail.

## N7 Settings consumer contract

Both entry points live in `dev.boy.finboy.settings`.

```kotlin
@Composable fun SettingsScreen(
    container: AppContainer,
    actions: AppRouteActions = AppRouteActions(),
    modifier: Modifier = Modifier,
    onInstallUpdate: (() -> Unit)? = null,
    showTitle: Boolean = true,
    jellyseerrReady: Boolean = true,
)
@Composable fun SettingsContent(state: SettingsUiState, actions: SettingsActions, modifier: Modifier = Modifier)
```

For `AppRoute.SETTINGS`, `FinboyApp` passes the shared update install action, hides the in-body
heading and supplies the active Requests owner's readiness. **Add account or server** calls `SettingsActions.onAddAccount()`, forwarded to
`AppRouteActions.onAddAccount`. The shell opens a cancellable Auth dialog for Quick Connect or
password sign-in. Cancel keeps the active account and successful authentication selects the new one.
`SettingsContent` consumes data and callbacks. `SettingsUiState` contains preferences,
`SettingsServerState`, `SettingsAccountOption` rows, `SettingsStorageState`, `SettingsDiagnostics`,
`UpdateUiState`, `JellyseerrSettingsState` and inline status. `ConnectionProbeState` is Idle, Testing, Success with route and latency in
milliseconds, or Error with display text.

Test connection probes the draft direct endpoint first, then the primary. The adapter calls
`AuthRepository.probeDirectUrl(url, expectedServerId)` for direct (1.2 s) and
`AuthRepository.probePrimaryUrl(url, expectedServerId)` for primary (5 s), then displays the verified
route and successful probe latency. The shared public-info request carries a client identity
header with no access token. Saving requires a verified primary and checks any responding direct
endpoint before `AuthRepository.updateServer`. A direct endpoint with a transport failure can be
saved. A wrong identity or an unverifiable response blocks the save. After persistence the adapter
calls `AppRouteActions.onRefresh()`. Saved-account rows select by account key. Confirmed sign-out
lets the shell transition to Auth.

Download preferences write through `SettingsRepository.update`. The storage numbers and latest
completed video codec come from `DownloadManager.snapshot`. The HEVC tip appears after an observed
H.264 transcode until dismissed. The 24-hour auto-delete policy runs while the process is alive
and catches up at startup. Downloads also offers manual watched-copy cleanup. Cache clearing uses Coil's memory and disk cache APIs, removes
remaining files beneath `cacheDir` without following symlinks, and reconciles updater cache state. The diagnostics state has no session
credentials or endpoint URLs.

`AppSettings.defaultStreamQuality: StreamingQuality = StreamingQuality.AUTO` is additive.
The serialized choices are `AUTO`, `FHD_1080`, `HD_720`, `SD_480`, and `LOW_360`.
The player extension `StreamingQuality.toStreamQuality()` maps those values at session start to `player.StreamQuality.AUTO`, `P1080`, `P720`, `P480`,
and `P360` respectively. The player also reads `skipSeconds`, `autoPlayNext`, and
`subtitleScale`.

## Automatic updates

### Process and scheduling

`FinboyApplication.updates` is the process-scoped `UpdateRuntime`. `onCreate` starts it
independently of the media graph. It owns `SettingsRepository` and `UpdateRepository`, which
`AppContainer` shares with the UI. `UpdateWorker` and `UpdateResultReceiver` use the same updater
even when media initialization fails. `ProcessAppContainer` attaches playback and downloads when ready.

`autoCheckUpdates` defaults to on. Process start, enabling the setting, foreground return and
periodic work run the automatic path. `UpdateWorker` runs as `finboy-app-updates` with `KEEP`,
a `CONNECTED` constraint and a 12-hour interval and initial delay. Successful checks throttle
automatic checks for six hours. Check and download I/O failures back off independently for
20 minutes. Automatic transport failures stay quiet. Turning the setting off cancels periodic
work and the active automatic operation. Manual checks bypass automatic throttling.

Auto-install waits for Android's source grant, hidden activities (PiP counts as visible),
audio that is neither playing nor buffering, and no active transfer in the download snapshot
or WorkManager. Unknown media or worker status defers installation. On becoming idle, the updater
retries a ready install without a feed check and checks idleness again on the main thread before commit.

### State and verification

`UpdateRepository` keeps offers, dismissals, APK metadata and install records in
`filesDir/updates.json`. `UpdateCache` uses `cacheDir/updates/download.part` for the transfer
and `cacheDir/updates/Finboy.apk` for the verified copy. `UpdateUiState` carries status and
an optional message.

| State | Transition |
|---|---|
| `Idle` | No successful check or retained update. A manual check enters `Checking`. |
| `Checking` | Manual check in flight. A valid feed yields `UpToDate` or an offer. On failure, restore the applicable state and show an error in Settings. Automatic feed checks skip this visible state. |
| `UpToDate` | Successful check with no newer offer or cached APK. |
| `Available` | A newer feed is available. An unmetered automatic run or a manual action can start the download. A best-effort HEAD supplies the size for deferred offers. |
| `Downloading` | Bytes stream to the partial file. Automatic transfer stops and discards it if the network becomes metered. |
| `ReadyToInstall` | Verified APK on disk. Settings offers manual download of a replacement alongside installation of the ready APK. The replacement takes over after verification. |
| `Installing` | Submitted installer session. A confirmation result can lead to `AwaitingConfirmation`. Recover the offer or ready state if installation fails. |
| `AwaitingConfirmation` | Android requests user confirmation. **Continue** launches the pending intent from a resumed Activity or restages the verified APK if the intent was lost with the process. |

`UpdateNetwork` resolves the feed and APK on the configured origin, with redirects disabled. It
limits the feed to 65,536 bytes and enforces a 64 MiB APK cap against both response length and
bytes read. `AndroidApkVerifier` checks SHA-256, package name, the advertised version code
(strictly newer than the running build), and exact equality of the current signer certificate
digest sets. It repeats verification before an install session opens. On checksum mismatch,
the repository refreshes the feed once. Only a changed identity can trigger a second transfer, and
the repository verifies the bytes it already has against the new feed first. A definitive
verification failure persists the rejected version code and SHA-256
across restarts, suppressing automatic downloads of that identity. A changed identity or manual
retry can proceed.

### Installation and recovery

`AndroidUpdateInstaller` checks the per-source grant with `canRequestPackageInstalls`. The manual
action can open Android's source permission settings and continue on return if granted. The
installer writes and syncs `base.apk` to a full-install `PackageInstaller` session with
`USER_ACTION_NOT_REQUIRED`. The repository persists the attempt before commit, which can still
return `STATUS_PENDING_USER_ACTION`. The explicit mutable broadcast pending intent targets
`UpdateResultReceiver` and carries the session ID. The receiver matches the durable attempt
and records the result without waiting for feed requests, APK verification or session staging.

Pending confirmation is launched only from a resumed Activity outside PiP. Success records the
result and waits for the matching version to run. A terminal failure stops automatic attempts for
that version. Invalid or incompatible results also discard the verified APK. Startup reconciles the
partial file and any interrupted publish against the saved verified and pending records before
contacting the feed. Cache eviction or Settings cache clearing restores the download action.
Recovery abandons orphaned or unsubmitted sessions. A missing result or a success whose version
has yet to appear has a five-minute grace period. A sealed or committed session can wait up
to 24 hours while Android retains it. When the running version matches the saved attempt,
`UpdateRepository` persists and publishes `whatsNew` during local load, even if the success
callback never arrived. `MainActivity` awaits `prepareForUi()` before rendering the app shell.

### Release feed and fixtures

The origin comes from the `updateOrigin` Gradle property (`-PupdateOrigin=https://updates.example.com`)
and the feed path from `UpdateNetwork.kt`. Public builds leave the origin empty. The updater is then
disabled: automatic runs and periodic work are no-ops, and Settings links to GitHub Releases.
`UpdateFeed` carries `versionCode` (positive integer), `versionName` (nonblank), `sha256`
(64 hexadecimal characters), `url` (root-relative `/downloads/Finboy.apk` or
`/downloads/Finboy-<numeric version>.apk`) and `notes` (optional for the reader).
`updateOrigin` accepts a pathless HTTP(S) origin. To test self-update end to end, build two debug
APKs with the same package and signing key, overriding `-PdebugVersionCode` and
`-PdebugVersionName`, and serve the newer APK and its feed from `/downloads/`. A self-hosted feed
must publish the APK before `finboy.json` so clients never see a feed for missing bytes.

## Requests (Jellyseerr)

### Client and session

`JellyseerrApi` uses a separate OkHttp client with redirects and its cookie jar disabled.
It appends `/api/v1` to the configured base, including any mount path. Its endpoints cover server
status and public settings, Jellyfin and local login, `/auth/me`, quota, discovery, search, title
details, and request reads, creation and deletion. Login captures `connect.sid` and later calls
send it explicitly to the validated Jellyseerr URL. URL credentials, queries and fragments are
rejected. Plain HTTP is accepted only for private-network hosts described in
[Cleartext Scope](#cleartext-scope). There is no default server: until the user saves a URL, the
Requests tab shows a setup state with a URL field.

`JellyseerrRepository.state` publishes `RequestsUiState` with the active Finboy account key.
`filesDir/jellyseerr.json` holds the URL, identity, cookie, login hint, cached shelves and history,
and mutation records per owner. Passwords stay in composition memory. Every activation gets a
new session identity, including a return to the same account after a switch. Stale reads cannot
publish to a replacement session. Saving a different URL or changing user clears the previous
cache. A recognized Jellyseerr JSON 401 expires the matching session. Other 401 responses, 403
responses, HTML challenges and outages preserve the cookie and cache. Jellyseerr sign-out clears
the session and keeps its URL. Finboy sign-out removes the owner's record. Both purge recovery
copies and attempt remote logout.

### Catalog, history and mutations

Discover loads five shelves independently. Shelf grids and Search page by number, deduplicate
by media type and TMDB ID, and stop on a mismatched page, a page with no new titles, or the end
reported by the server. Search debounces for 250 ms. Refresh targets the visible mode and search
takes precedence. Requests uses device connectivity independently of the Jellyfin route.

My requests uses `/request` filtered by `requestedBy` and sorted newest first. The count uses
`pageInfo.results` from that filtered response when present. Cached rows render immediately.
Paging starts with 25 rows and advances by the raw row count. Refresh, including on resume,
can reread the loaded window and hydrates up to 25 rows starting at the first visible request.
Title metadata is cached in memory by media type and TMDB ID. Changes in season availability
can trigger new detail reads.

`RequestsScreen` polls every 45 seconds while signed in, resumed, online and showing My requests
with a request awaiting fulfillment, a blank search and a closed detail sheet. Each poll fetches
only the first 25 rows, skips unchanged rows for hydration and preserves confirmed older rows
outside a partial response's covered window.

Use `requestAction` for display and submission. It combines title and per-season availability,
existing requests, server partial-request settings, quota and the user's `ADMIN`, `REQUEST`,
`REQUEST_MOVIE` or `REQUEST_TV` grants. A zero quota limit means unlimited. With partial requests
enabled, regular seasons are preselected subject to quota and Specials requires an explicit
choice. Without partial requests, the policy can allow a whole-series request. Creation uses
standard quality. Approval and availability are separate, including for existing 4K history.
Media status 6 blocks requests and status 7 marks deleted media. Request status 4 is Failed
and 5 is Completed.

The POST body is one-shot and submission is serialized. A successful response immediately
updates the sheet, history and visible catalog state and records a durable acknowledgement.
Reads reconcile acknowledgements by ID. A missing acknowledgement survives a 30-second
grace period and retires only when a title or history read covers it. A partial history read
preserves acknowledgements outside its covered window.

An uncertain POST persists the title ID, media type and submitted seasons across restart and
blocks resubmission. The check reads title details and walks user-filtered history until it
accounts for the submitted seasons or exhausts authoritative history. Malformed or incomplete
evidence keeps the block in place. Retrying the sheet rereads evidence.

Catalog cancellation requires one unambiguous, owned pending standard request. The history sheet
binds cancellation to the selected request ID. DELETE accepts 204 or a byte-empty 2xx. A failure
restores the optimistically removed row. Success clears the acknowledgement and invalidates
stale history reads, including after a switch back to the same account.

### Linking to Jellyfin

`RequestLibraryLink.kt` offers **Play in Finboy** for a movie and **Open series** for a show after verifying
the available Jellyfin item for the active owner. A movie can resolve through a valid completed local
copy or a library API read. A series can also resolve through cached series metadata. The match
checks item type, accepts equivalent dashed and compact GUIDs, and checks the TMDB provider ID
when present. It passes the resolved Jellyfin ID to `AppRouteActions`. Existing 4K history uses
its quality-specific availability and item ID.

## Design system

[Finboy Jelly](JELLY.md) defines the visual language. `Theme.Finboy` sets the system window and
splash to Abyss (`#0A0612`) in both system modes. `FinboyTheme` sets the Abyss or Milk Material 3
roles explicitly, uses Fredoka for display, headlines, titles and labels, and uses system sans for
body. `TextStyle.tabular()` switches Fredoka to system sans for changing figures.

Use `FinboySpacing`, `FinboyElevation` and `FinboyShapes`. The feature shapes are
`posterSmall` (14 dp, tiles under 96 dp wide), `poster` (20 dp), `card` (26 dp), `hero` (30 dp),
`dialog` (34 dp), `sheetTop` (34 dp top corners), and `pill` (full rounding).

| `FinboyTheme.colors` | Tokens |
|---|---|
| Transfer | `accentTransfer`, `onAccentTransfer`, `accentTransferFill`, `onAccentTransferFill`, `accentTransferContainer`, `onAccentTransferContainer` |
| Success and info | `accentSuccess`, `onAccentSuccess`, `accentSuccessContainer`, `onAccentSuccessContainer`, `accentInfo`, `onAccentInfo`, `accentInfoContainer`, `onAccentInfoContainer` |
| Routes | `routeDirect` (mint), `routeRemote` (aqua), `routeOffline` (amber), `routeOfflineContainer`, `onRouteOfflineContainer` |
| Media | `scrimDark`, `onScrim`, `onScrimMuted`, `hudPanel`, `hudDark`, `progressTrackOnMedia` |
| Jelly | `jellyTop`, `jellyMid`, `jellyBottom`, `onJelly`, `jellyGlow` |
| Liquid | `liquidStart`, `liquidMid`, `liquidEnd`, `liquidTube` |
| Glass | `glassFill`, `glassBorderTop`, `glassBorderBottom`, `sheen`, legacy `glassSurface` and `glassBorder` |
| Tank | `tankTop`, `tankMid`, `tankBottom`, `blobViolet`, `blobOrchid`, `blobIndigo`, `blobAqua`, `glowAqua` |

Milk uses `#8A4B00` for transfer text and `#AA6414` with `#030100` ink for compact fills over
existing tracks. Use `LiquidProgress(tone = LiquidTone.Transfer)` for a new progress indicator.

Shared composables live in `Components.kt`, `FinboyControls.kt` and `FinboyIcon.kt` under `core.ui`.

| Surface or interaction | Shared primitive |
|---|---|
| Cards and metadata | `FinboySurfaceCard`, `FinboyStatusPill`, `FinboyMetaPill`, `FinboyCardBadge` |
| Banners and state | `FinboyStripBanner`, `FinboyBanner`, `FinboyEmptyState`, `LoadingState`, `ErrorState`, `RouteBadge`, `StorageBar` |
| Rows and headings | `FinboyPreferenceRow`, `FinboyOptionRow`, `FinboySectionLabel` |
| Search, refresh and sheets | `FinboySearchBar`, `FinboyRefreshBox`, `FinboyModalSheet` |
| Skeletons and press feedback | `FinboyShimmerScope(loading: Boolean = true, content: @Composable () -> Unit)`, `FinboyShimmerBox`, `Modifier.pressScale` |
| Icons and identity | `FinboyIcon` with `FinboyIconKind`, `FinboyBrandMark` |

Update, offline and storage-error strips share `FinboyStripBanner`. It uses a neutral
`surfaceContainer`, an `outlineVariant` hairline, a semantic leading icon and trailing text
actions that move below the copy at 1.5× font scale. Storage errors use a polite live region.
`FinboyBanner` serves in-content callouts.

`FinboyMotion` retains the shared durations, easing and springs. Existing `Modifier.pressScale`
calls now use the soft jelly press. `rememberSystemReduceMotion()` rereads Android's animator
duration scale on resume. Still also sets `LocalReduceMotion` for legacy animations.

`FinboyIcon` draws cached 24-unit glyphs on a Compose Canvas. Use the filled variant for selected
navigation items and give icon-only actions accessible names. `FinboyBrandMark` and the adaptive
launcher icon share the Hidden Bell play triangle, wave and jellyfish.

### Jelly engine API

Import the following from `dev.boy.finboy.core.ui.jelly`. `FinboyTheme` remains in `core.ui`.

```kotlin
@Composable fun FinboyTheme(
    darkTheme: Boolean = true, reduceMotion: Boolean = rememberSystemReduceMotion(),
    motionLevel: JellyMotionLevel = LocalJellyMotionLevel.current,
    tiltEnabled: Boolean = LocalJellyTiltEnabled.current,
    content: @Composable () -> Unit,
)

enum class JellyMotionLevel { Lively, Calm, Still }
val LocalJellyMotionLevel: ProvidableCompositionLocal<JellyMotionLevel> // Lively
val LocalJellyTiltEnabled: ProvidableCompositionLocal<Boolean> // true
fun resolveJellyMotionLevel(level: JellyMotionLevel, reduceMotion: Boolean): JellyMotionLevel

object JellyMotion {
    val Wobble: SpringSpec<Float>
    val Bounce: SpringSpec<Float>
    val Snap: SpringSpec<Float>
    val Goo: SpringSpec<Float>
    val Float: SpringSpec<Float>
    fun <T> wobble(): SpringSpec<T>
    fun <T> bounce(): SpringSpec<T>
    fun <T> snap(): SpringSpec<T>
    fun <T> goo(): SpringSpec<T>
    fun <T> floating(): SpringSpec<T>
}

enum class JellyDepth { Soft, Medium, Deep }
fun Modifier.jelly(
    interactionSource: InteractionSource, enabled: Boolean = true,
    depth: JellyDepth = JellyDepth.Medium, round: Boolean = false,
): Modifier
fun Modifier.jelly(
    enabled: Boolean = true, depth: JellyDepth = JellyDepth.Medium, round: Boolean = false,
): Modifier

class JellyField {
    var tilt: Offset
        private set
    var slosh: Offset
        private set
    fun kick(impulse: Offset)
    companion object {
        fun fixed(tilt: Offset = Offset.Zero, slosh: Offset = Offset.Zero): JellyField
    }
}
val LocalJellyField: ProvidableCompositionLocal<JellyField>
@Composable fun rememberJellyField(tiltEnabled: Boolean = LocalJellyTiltEnabled.current): JellyField
fun Modifier.jellySlosh(amplitude: Dp, rotationDegrees: Float = 0f): Modifier
fun Modifier.tiltParallax(amplitude: Dp): Modifier
fun Modifier.tiltSheen(shape: Shape, strength: Float = 1f): Modifier

enum class JellyGlassTone { Floating, Dense }
val LocalJellyHaze: ProvidableCompositionLocal<HazeState?>
fun Modifier.jellyHazeSource(zIndex: Float = 0f): Modifier
fun Modifier.jellyGlass(shape: Shape = FinboyShapes.pill, tone: JellyGlassTone = JellyGlassTone.Floating): Modifier

enum class JellyBodyStyle { Primary, Tonal, Transfer, Danger, Success }
fun Modifier.jellyBody(
    shape: Shape = FinboyShapes.pill, style: JellyBodyStyle = JellyBodyStyle.Primary,
    glow: Boolean = true,
): Modifier
@Composable fun jellyBodyContentColor(style: JellyBodyStyle): Color
fun Modifier.jellySurfaceCard(shape: Shape = FinboyShapes.card): Modifier
@Composable fun JellyBackdrop(modifier: Modifier = Modifier, ambient: Boolean = true)

enum class JellyButtonStyle { Primary, Tonal, Outline, Ghost, Danger }
@Composable fun JellyButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: JellyButtonStyle = JellyButtonStyle.Primary,
    enabled: Boolean = true,
    loading: Boolean = false,
    leadingIcon: FinboyIconKind? = null,
    interactionSource: MutableInteractionSource? = null,
    trailingIcon: FinboyIconKind? = null,
    contentColor: Color = Color.Unspecified,
    compact: Boolean = false,
    singleLine: Boolean = false,
    contentDescription: String? = null,
    disabledContentColor: Color = Color.Unspecified,
)

enum class JellyIconButtonStyle { Primary, Tonal, Glass, Ghost }
@Composable fun JellyIconButton(
    icon: FinboyIconKind,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: JellyIconButtonStyle = JellyIconButtonStyle.Tonal,
    enabled: Boolean = true,
    visualSize: Dp = 44.dp,
    interactionSource: MutableInteractionSource? = null,
    contentColor: Color = Color.Unspecified,
    iconSize: Dp = 22.dp,
)

@Composable fun JellyChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    role: Role = Role.RadioButton,
    leadingDot: Color? = null,
    leadingIcon: FinboyIconKind? = null,
    trailingIcon: FinboyIconKind? = null,
    badge: String? = null,
    interactionSource: MutableInteractionSource? = null,
    leadingContent: (@Composable (Color) -> Unit)? = null,
)
@Composable fun JellySwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
)

enum class LiquidTone { Jelly, Transfer, Success, OnMedia }
@Composable fun LiquidProgress(
    progress: () -> Float, modifier: Modifier = Modifier,
    height: Dp = 8.dp, tone: LiquidTone = LiquidTone.Jelly,
)
@Composable fun LiquidProgressIndeterminate(
    modifier: Modifier = Modifier, height: Dp = 8.dp, tone: LiquidTone = LiquidTone.Jelly,
)
@Composable fun LiquidStorageBar(
    finboyBytes: Long, otherBytes: Long, totalBytes: Long,
    modifier: Modifier = Modifier, height: Dp = 10.dp,
)

@Composable fun JellyTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = LocalTextStyle.current,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    prefix: (@Composable () -> Unit)? = null,
    suffix: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    interactionSource: MutableInteractionSource? = null,
    shape: Shape = FinboyShapes.poster,
)

@Composable fun JellyDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    properties: DialogProperties = DialogProperties(),
    maxContentHeight: Dp = 420.dp,
    scrollContent: Boolean = true,
)
@Composable fun JellyDialog(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    properties: DialogProperties = DialogProperties(),
    maxContentHeight: Dp = 560.dp,
    scrollContent: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(FinboySpacing.large),
    content: @Composable ColumnScope.() -> Unit,
)

@Composable fun JellyDivider(
    modifier: Modifier = Modifier,
    thickness: Dp = 1.dp,
    color: Color = MaterialTheme.colorScheme.outlineVariant,
)

@Composable fun JellyMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset.Zero,
    scrollState: ScrollState = rememberScrollState(),
    properties: PopupProperties = PopupProperties(focusable = true),
    content: @Composable ColumnScope.() -> Unit,
)

@Composable fun JellyMenuItem(
    text: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    selected: Boolean? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = FinboySpacing.medium),
    interactionSource: MutableInteractionSource? = null,
)

@Composable fun JellyCheckbox(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource? = null,
)

@Composable fun JellyProgressRing(
    progress: () -> Float?,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    strokeWidth: Dp = 3.dp,
    tone: LiquidTone = LiquidTone.Jelly,
)

@Composable fun LiquidJar(usage: Double, modifier: Modifier = Modifier, overCap: Boolean = false)

@Composable fun JellySnackbar(
    data: SnackbarData,
    modifier: Modifier = Modifier,
    dismissContentDescription: String = "Dismiss",
)
@Composable internal fun JellySnackbar(
    message: String, actionLabel: String, onAction: () -> Unit, modifier: Modifier = Modifier,
)

object JellyMenuDefaults {
    val shape: RoundedCornerShape
    val tonalElevation: Dp
    val shadowElevation: Dp
    @Composable fun containerColor(): Color
    @Composable fun border(): BorderStroke
}

@Composable fun JellyLoader(modifier: Modifier = Modifier, color: Color = FinboyTheme.colors.jellyMid)
enum class FinMood { Float, Swim, Droop, Happy }
@Composable fun Fin(
    mood: FinMood = FinMood.Float, modifier: Modifier = Modifier,
    size: Dp = 96.dp, interactive: Boolean = false, ambient: Boolean = true,
)
class BubblePopState { fun fire() }
@Composable fun rememberBubblePop(): BubblePopState
@Composable fun JellyBubbles(pop: BubblePopState, modifier: Modifier = Modifier)
fun Modifier.bubblePop(pop: BubblePopState, scaleContent: Boolean = true): Modifier

class JellyScrollState {
    val velocity: Offset
    val connection: NestedScrollConnection
}
@Composable fun rememberJellyScrollState(): JellyScrollState
fun Modifier.jellyScroll(state: JellyScrollState, orientation: Orientation, strength: Float = 1f): Modifier
@Composable fun JellyPullIndicator(
    state: PullToRefreshState, refreshing: Boolean, modifier: Modifier = Modifier,
)

class JellyHaptics {
    fun tick()
    fun toggle(on: Boolean)
    fun confirm()
    fun threshold()
    fun reject()
}
@Composable fun rememberJellyHaptics(): JellyHaptics

enum class JellyPerformanceTier { Full, Reduced, Minimal }
class JellyPerformanceGovernor {
    var tier: JellyPerformanceTier
        private set
    fun resume()
    fun recordFrame(frameNanos: Long, renderNanos: Long, deadlineNanos: Long, refreshRateHz: Float): Boolean
}
val LocalJellyPerformanceTier: ProvidableCompositionLocal<JellyPerformanceTier> // Full
@Composable internal fun ProvideJellyPerformance(monitor: Boolean, content: @Composable () -> Unit)

val LocalJellyShellBottomInset: ProvidableCompositionLocal<Dp> // 0.dp
internal val LocalJellyShellMiniPlayerInset: ProvidableCompositionLocal<Dp> // 0.dp
internal val LocalJellyShellBackdrop: ProvidableCompositionLocal<Boolean> // false
internal val LocalJellyShellStrip: ProvidableCompositionLocal<Boolean> // false
```

#### Shared rendering helpers

```kotlin
// core.ui
@Composable internal fun JellySignalDot(color: Color, modifier: Modifier = Modifier)

// core.ui.jelly
@Composable internal fun JellySelectionBead(
    selected: Boolean, enabled: Boolean, shape: Shape, showUnselectedRing: Boolean = true,
)
internal fun Modifier.jellyGlass(
    shape: Shape, tone: JellyGlassTone = JellyGlassTone.Floating,
    tint: Color, shadow: Boolean = true, blurBehind: Boolean = true, nativeBackdrop: Boolean = false,
): Modifier
internal fun Modifier.jellyShadow(color: Color, spread: Dp, drop: Dp, opacity: Float): Modifier
@Composable internal fun JellyWindowBackdrop(onBlurAvailable: (Boolean) -> Unit)
internal fun Modifier.jellySurfaceCard(shape: Shape, fill: Color, border: Color): Modifier
internal fun Modifier.jellySheetRim(shape: Shape): Modifier
internal fun Modifier.jellyGlowRing(
    shape: Shape, color: Color, fraction: () -> Float, drawRim: Boolean = true,
    topInset: Dp = 0.dp, bottomInset: Density.() -> Float = { 0f },
): Modifier
@Composable internal fun jellyShellPageBackground(): Color
@Composable internal fun rememberJellyClock(
    active: Boolean, resetWhenInactive: Boolean = true, updatesPerSecond: Int? = null,
): FloatState
```

The shell hosts these APIs in `dev.boy.finboy.app`.

```kotlin
@Composable internal fun JellyDock(
    selected: AppRoute,
    downloadCount: Int,
    onSelect: (AppRoute) -> Unit,
    modifier: Modifier = Modifier,
)
@Composable internal fun ShellTank(
    field: JellyField? = null,
    monitorPerformance: Boolean = false,
    content: @Composable () -> Unit,
)
@Composable internal fun ShellTopBar(
    selected: AppRoute, serverName: String, routeLabel: String, offline: Boolean,
    updateAvailable: Boolean, onBack: () -> Unit, onSettings: () -> Unit,
)
@Composable internal fun ShellBottomDock(miniPlayer: @Composable () -> Unit, dock: @Composable () -> Unit)
@Composable fun AppLoadingContent(failed: Boolean = false, onRetry: () -> Unit = {})
internal val ShellGutter: Dp
internal val LocalShellClock: ProvidableCompositionLocal<() -> LocalTime>
internal data class DockPose(val start: Float, val end: Float, val towardEnd: Boolean = true) {
    val center: Float
    val stretch: Float
}
internal val LocalDockPose: ProvidableCompositionLocal<DockPose?>
internal fun JellyMotionLevel.stripEnter(): EnterTransition
internal fun JellyMotionLevel.stripExit(): ExitTransition
```

| API | Where to use it |
|---|---|
| `JellyMotionLevel`, `resolveJellyMotionLevel` | Lively adds drift and slosh, Calm keeps direct feedback and tilt lighting, and accessibility reduction forces Still. |
| `JellyMotion` | Snap on press, Wobble on release, Bounce on state changes, Goo for trailing motion, and Float for soft movement. |
| `Modifier.jelly` | Share the clickable's interaction source for the touch origin and Deep press haptic. The pointer overload observes an existing gesture. |
| `rememberJellyField`, `LocalJellyField`, `JellyField` | Create one field below `FinboyTheme` and provide it above the shell. Read `tilt` and `slosh` in drawing or layer placement. Use `fixed` for deterministic previews and `kick` for deliberate shared motion. |
| `jellySlosh`, `tiltParallax`, `tiltSheen` | Move a whole gel with inertia, offset decorative layers with tilt, or light a shape diagonally. Apply sheen between the background and content. |
| `LocalJellyHaze`, `jellyHazeSource`, `jellyGlass` | Capture the tank and route on independent layers in one Haze state. Clear the local inside the captured route so in-content controls get their tinted fallback and rim. Sibling chrome keeps access to both sources. |
| `JellyWindowBackdrop` | Native sheets and dialogs use Android cross-window blur at Full and Reduced where the compositor supports it. At Minimal or when the system disables blur, use the dense glass fill. |
| `jellyBody`, `jellyBodyContentColor` | Use on filled actions, selected pills and thumbs. Use the corresponding ink, and leave room for the underglow. |
| `jellySurfaceCard` | Use on quiet content surfaces with a 26 dp radius. |
| `JellyBackdrop` | Fill the area behind the route. It updates drift at about 30 fps on its own capture layer, with AGSL on supported hardware and radial fields elsewhere. Pass the viewport visibility to `ambient` for an embedded preview. |
| `JellyButton`, `JellyIconButton` | Use for text and icon actions with 48 dp minimum targets and built-in press feedback. |
| `JellyChip` | Use for filter or single-choice pills. Set the role to match the group. |
| `JellySwitch` | Use for boolean settings with tap, drag and Switch semantics. Release commits and cancellation restores the current value. |
| `LiquidProgress`, `LiquidProgressIndeterminate` | Use for known fractions or ongoing work. Use 3 dp for media posters and up to 12 dp for full tubes. |
| `LiquidStorageBar`, `LiquidJar` | Draw the storage breakdown and the decorative cap meter. Pair the jar with formatted usage and cap labels. |
| `JellyTextField`, `JellyCheckbox` | Use for form input and multi-selection. A containing row can own the checkbox's semantics and action. |
| `JellyDialog`, `JellyDivider` | Use glass for dialogs and the tapered hairline for section boundaries. Use Jelly buttons for dialog actions. |
| `JellyMenu`, `JellyMenuItem`, `JellyMenuDefaults` | Use for anchored choices and actions. A selected choice receives a violet tint and selection semantics. |
| `JellyProgressRing` | Use for circular progress that needs to fit inside compact controls. A null fraction gives indeterminate feedback. |
| `JellySnackbar` | Use with the shell's snackbar host for transient feedback, or with an explicit action for a caller-owned notice. |
| `JellyDock`, `LocalJellyShellBottomInset` | The shell owns the dock, keyboard focus outline, animated tab selection and scrubbing. Add the local to list content padding so the end of the list clears the dock and mini-player. |
| `JellyPerformanceGovernor`, `LocalJellyPerformanceTier` | The resumed shell listens to Android frame metrics for actual draws, including late draws after a quiet period. Pause, refresh-mode changes, dropped reports and idle gaps over 100 ms clear partial groups. Active samples use render cost and the Android deadline. The process tier gates ambient effects, AGSL and blur. |
| `JellyLoader`, `Fin` | Use beads for inline loading and Fin for empty, loading, error or success states. |
| `rememberBubblePop`, `BubblePopState.fire`, `JellyBubbles`, `bubblePop` | Emit a brief burst after a confirmed action. Allow room above the origin. |
| `rememberJellyScrollState`, `jellyScroll` | Attach `Modifier.nestedScroll(state.connection)` to the scrolling parent and `jellyScroll` to each item. |
| `JellyPullIndicator` | Put at the top center of Material's `PullToRefreshBox` indicator slot. Pass the same state and refresh flag. |
| `rememberJellyHaptics`, `JellyHaptics` | Use `tick` for detents, `toggle` for switches, `confirm` for success, `threshold` for a crossed gesture threshold, and `reject` for rejected actions. |

The main shell shares its process tier with the video activity. The frame observer has no frame
clock of its own and keeps observing through Reduced. The field and ambient clocks pause when the
host stops being resumed. The video host also disposes its field as soon as playback chrome is
hidden, including in picture-in-picture. Settings preserves its scrollable preference tree and
gates the embedded backdrop and mascot clocks on viewport intersection.

The field sleeps at equilibrium and filters small pose changes while at rest. Tilt and slosh
publish structurally equal values without invalidating subscribers. Read them in draw or layer
lambdas. Scrolling the poster grid changes placement and scroll-velocity transforms, while a
poster rerecords its field-driven sheen only when tilt changes. Loaded request artwork removes
the underlying gel placeholders after the image transition.

Gel glows, glass and audio-cover shadows, and liquid halos use cached gradient shaders. Focused
text fields use translucent strokes. The audio hero washes a small, upscaled artwork decode
into the background so the cover stays crisp over a soft backdrop.
