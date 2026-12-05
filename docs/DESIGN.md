# Finboy — Design

## Navigation

The floating glass dock orders its five tabs as Home, Library, Requests, Downloads and Search.
Tap a tab or drag the jelly selection along the dock and release to switch. The old and new
tabs cross-fade as the incoming tab rises. At large text sizes, the dock uses icons with
accessible names. Lists scroll beneath the glass and leave space for the last item to clear it.
Settings opens from the toolbar. Video opens full screen. The audio mini-player sits above the
dock and expands into playback controls.

Jellyfin setup offers Quick Connect and username/password sign-in, with an optional direct
endpoint. Addresses use HTTPS, or plain HTTP on a home LAN, Tailscale or `.local` address. Settings switches between saved accounts and servers. Home shows Continue Watching,
Next Up, My Libraries and Recently Added. Library offers browsing, sorting and filters.
Search in the last tab looks through the Jellyfin library. Cached media stays browsable offline,
and the Jellyfin offline strip offers **Downloads** and **Retry**. Requests shows **Retry**
when the device is offline.

## Requests

Requests are optional. Until a Jellyseerr URL is saved, the tab shows a short setup card with a URL
field and **Connect**, which checks the server before saving it. Then sign in from the Requests tab with Jellyfin credentials or a local Jellyseerr account, as enabled
on the server. The form suggests the Finboy username for Jellyfin sign-in. The **Requests** section
in Settings shows the Jellyseerr URL and lets you test or change it and sign out.

Discover shows Trending, Popular movies, Popular shows, Upcoming movies and Upcoming shows. Open a shelf's
**See all**, switch to Movies or Shows, or search for a title within Requests. The title sheet
shows availability and the action the account can take. Request a movie or select eligible
seasons when the server supports partial requests. **Checking…** replaces the request action
while Finboy verifies an uncertain submission. When the linked Jellyfin item is available,
the sheet offers **Play in Finboy** or **Open series**. It shows the backdrop when one loads.

**My requests** shows the account's total and newest requests first. Cards give pending, declined
and failed requests a single status pill. Availability pills show Processing, Partially available
or Available as applicable. Cards mark 4K requests and identify requested seasons. Cancel a
pending request by confirming its quality and, for a series, its seasons. Saved shelves and
history stay visible offline. Jellyseerr browsing and requests can still work when Jellyfin is
unreachable.

## Downloads and playback

The quality sheet shows a size estimate and remaining space per profile. A long press opens
the picker even when a tap uses the saved default. Compatible copies can use the original
file when it is already small enough. Batch actions cover the next unwatched episodes or a
selected season. Downloads shows storage use, the transfer queue and completed copies, with
controls for pause, resume, retry, cancel and delete. **Cancel** is a secondary text action.
**Delete** uses the destructive color. Watched-copy cleanup can run automatically or on demand.

| Video profile | Max resolution | HEVC / H.264 target | Audio |
|---|---|---|---|
| Micro | 360p | 500 / 750 kbps | 64 kbps |
| Compact (default) | 480p | 850 / 1,200 kbps | 96 kbps |
| Balanced | 720p | 1,500 / 2,200 kbps | 128 kbps |
| High | 1080p | 3,000 / 4,500 kbps | 160 kbps |
| Original | Source | Direct copy | Source |

Audio offers Compact (96 kbps), Balanced (160 kbps) and Original. Encoded video downmixes
to stereo. Text subtitle sidecars stay selectable offline, and bitmap subtitle burn-in is
optional. Playback prefers a valid local copy. Video offers track selection, gesture controls,
picture-in-picture and skip prompts when Jellyfin supplies segments. Background audio keeps
system transport controls. Offline watch progress syncs when the server is reachable again.

Finboy remembers unfinished audio of five minutes or longer on the current device, including
downloaded sets. Audio Detail shows the resume time, remaining time and **Start over**. Tapping a
set again keeps the current session and resumes it when paused. Home shows recent positions in
**Continue listening**. Music tiles and audio Detail covers use landscape artwork. The Detail
cover sits below the top controls. Watched-copy cleanup skips sets with an unfinished local
position and protects audio during launch and playback.

## Updates

Routine update checks stay quiet. A compact strip offers **Download**, **Install** or
**Continue**. Available offers show the size when known. The signed-out strip sits at the bottom
below sign-in and stays actionable even after dismissal in the signed-in shell. Only the signed-in
strip offers dismissal.

Builds without an update feed (including public GitHub builds) skip all checks. **App updates**
then shows the installed version and **Open GitHub Releases**. Otherwise, **App updates** in Settings shows the installed version, last successful check and manual actions.
The **Automatic updates** switch reads “Downloads on Wi-Fi and installs when Finboy isn't in use”
when on. If a manual check fails with no offer or install action, the status reads **Check failed**.
The update strip is hidden during downloads. Settings shows byte-based progress when the total is
known or an indeterminate bar otherwise. Android may ask for permission to install from Finboy or
for confirmation of a specific update.

On first launch after replacement, **Updated to …** shows the release notes. The dialog returns
on later launches until dismissed.

## Settings

**Appearance & cache** includes the theme, **Motion** and **Tilt effects**. Lively adds drifting
light and slosh to the interaction springs. Calm keeps springs and tilt lighting. Still holds
the interface static. Android's animator duration scale of zero also forces Still. Turn off
Tilt effects to disable sensor-driven motion and lighting. **About & diagnostics** shows the
automatic effects tier in the app and in copied diagnostics.

## Visual language

[Finboy Jelly](JELLY.md) defines the Abyss and Milk palettes, Fredoka typography, glass and jelly
materials, motion, and accessibility. The **Hidden Bell** icon is a purple play triangle
with a breaking wave and a small jellyfish, with a cutout silhouette for Android's themed
launcher. The [design system](ARCHITECTURE.md#design-system) documents
the Compose API.

## Intentionally left out

- Google Play distribution.
- Creating 4K requests and managing or approving requests as an administrator.
- Live TV and DVR, SyncPlay, Chromecast/DLNA casting, Jellyfin server administration and photo galleries.
