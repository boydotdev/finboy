# Violet After Dark

Finboy 0.5.0 puts saturated artwork against near-black violet water. Abyss is the default.
Milk uses porcelain surfaces and amethyst ink. The System appearance follows Android.

## Colour

| Role | Abyss | Milk |
|---|---|---|
| Background | `#080511` | `#F8F5FC` |
| Tank, top to bottom | `#0C0818` → `#080511` → `#040309` | `#FCF9FF` → `#F8F5FC` → `#F2ECFA` |
| Surface | `#0E0A18` | `#FFFCFF` |
| Containers, lowest to highest | `#0A0713` / `#0E0A18` / `#151121` / `#1B1727` / `#282236` | `#FFFFFF` / `#FAF7FD` / `#F3EEF9` / `#ECE5F6` / `#E4DAF2` |
| Text and secondary text | `#F5F2FA` / `#C0BACE` | `#21172C` / `#5D506D` |
| Metadata and muted metadata | `#9B93AD` / `#9089A0` | `#625473` / `#655876` |
| Outline and hairline | `#83789C` / `#2B2540` | `#8372A5` / `#DCD1E9` |
| Primary and on-primary | `#C9A2FD` / `#190A33` | `#6636C5` / `#FFFFFF` |
| Primary container and ink | `#2F1854` / `#EEE1FF` | `#E9DDFF` / `#23104F` |

Aqua `#7DE9EA` lights Fin's eyes and the connection dot. Amber `#F9BF60`, mint `#6EEDB5`
and coral `#FE7B90` signal transfer, success and error in Abyss. Orchid `#F482D6` and pink
`#FF93E1` are optical accents. Text, including muted metadata, meets 4.5:1 on the tested
surfaces. The deepest metadata tone was raised from `#8D869D` to pass on the highest container.

`JellyBackdrop` draws a single upper-right `#381A5D` pool that fades over roughly 320 dp.
The composited Abyss peak stays at or below 0.22 OKLCH lightness. Detail and Now Playing can pass
`accentTint` to borrow a little artwork hue. Full uses AGSL on supported hardware. Minimal,
Android 12 and tests use the radial-gradient renderer.

## Type and shape

Google Sans Flex is bundled under the [SIL Open Font License](licenses/GoogleSansFlex-OFL.txt).
Display uses roundness 60, headlines 52, titles 25, and body and labels 0. The Home wordmark uses
`FinboyWordmarkFamily` (Fredoka). `TextStyle.tabular()` enables the font's native `tnum` figures.
Route titles use 25 sp at weight 680.

| Role | Radius |
|---|---:|
| Small poster | 10 dp |
| Poster | 12 dp |
| Landscape card | 16 dp |
| Card | 18 dp |
| Hero | 26 dp |
| Sheet and dialog | 28 dp |
| Button, dock and switch | Capsule |

## Materials

- **Luminous gel** is reserved for primary actions. Abyss uses `#7C3CE0`, `#8231E8`, and
  `#570CB3`. Milk uses `#7545D6`, `#6636C5`, and `#5127A6`. Each stop supports white text
  at 4.5:1 or higher. A short upper-left glint and an orchid exit at the lower-right edge sit
  outside the text band. A tight contact shadow and 10 dp violet spill ground the control.
- **Clear gel** is for controls over art or video. It has a dark translucent floor, a 1 dp lilac
  upper rim, and a faint orchid lower lip.
- **Matte** is for tonal actions, chips and content cards. Use solid tonal fills and a hairline.
  Apply `posterEdgeHairline(shape)` for a 1 dp lavender edge and a short shadow over untinted art.

Chrome uses Haze capture. Dense surfaces use Haze Blur. Full-tier floating chrome refracts a
5 dp strip of captured background at its rounded edge. The fallback is a crisp tinted fill
at 92% opacity with the same 1 dp upper rim. Abyss uses `#1B1727` with `#EEE1FF` at 34%
along the upper edge. Native modal windows can use Android cross-window blur.

Haze resolves to **2.0.0-alpha03** with Compose BOM **2026.06.01** and Kotlin **2.3.21**.
Haze 2.2.0 resolved in Gradle but failed Android metadata validation because its dependencies
require AGP 9.1 and compile SDK 37. The first published `haze-glass` build, 2.0.0-alpha04,
also requires SDK 37. This build uses a small AGSL lens on Haze's blur layer for floating chrome.

Liquid progresses from `#964EF9` through `#B25DFB`, `#CC72F7` and `#E882EB` to
`#FF93E1`. Passive media progress defaults to 2.5 dp. `LiquidProgress(showBead = true)`
defaults to a 4 dp tube with a lit meniscus. Transfer and success retain their semantic colors.

## Motion and navigation

| Spring | Damping / stiffness | Role |
|---|---|---|
| Snap | 0.88 / 950 | Ordinary controls and precise feedback |
| Bounce | 0.65 / 500 | Primary gel and dock droplet |
| Goo | 0.85 / 280 | Sheet and trailing motion |
| Wobble | 0.50 / 260 | Fin and special celebrations |
| Float | 1.0 / 40 | Ambient motion |

Press depth is 1.5% for Soft, 2.5% for Medium, and 4% vertical with 2.5% lateral spread for
Deep. Tilt shifts gel glints and glass rims by at most a few dp. Lively enables drift and slosh.
Calm keeps direct feedback and tilt. Still and system Reduce Motion settle to static poses.

The 62 dp dock floats over a bottom fade. Its selected icon sits in a quiet 50 × 28 dp lens with
a 600-weight label below. Stretch is capped at 1.35×, and the lens fades during longer jumps.
Drag to scrub and release to select. A separate ring indicates keyboard focus. The mini-player
shares the dock's gutter and glass and remains mounted above it. Pushed Detail hides the dock
while keeping the mini-player. Scrolling layouts reserve `LocalJellyShellBottomInset`.

Pull-to-refresh forms a meniscus at the top edge. It narrows, pinches off at the threshold and
waits as a drop with aqua eyes. Haptic cues cover ticks, chapter detents, thresholds and confirms.
When vibration compositions are available, Finboy checks each primitive before using it and
falls back to platform feedback. The build declares the normal vibration permission in the
merged app manifest.

## Fin

At 36 dp and above, Fin has an edge-lit smoke-violet bell, a scalloped lip, four orchid horseshoe
organs, fine fringe, oral arms and tapered tentacles. Float smiles, Swim pulses upward, Happy
squints and bubbles, and Droop contracts with dim eyes and weighted tendrils. The compact mark
uses a clean dome, two aqua eyes and three trails. Interactive Fin has a 48 dp target announced
as “Play with Fin.”

Use the foundation, gallery and narrow-shell Roborazzi scenes to review both appearances,
large text, and 360 dp layouts. The contrast and shader tests cover the material floors,
backdrop peak, and AGSL contracts.

## Adaptive effects

The shell starts at Full and measures frame times after warmup. Two consecutive slow groups
of 90 frames lower the tier. Reduced freezes ambient drift and samples blur at lower resolution.
Minimal uses the radial-gradient tank and dense fill for chrome. Springs and direct feedback
follow the motion setting at every tier. Settings shows the current tier under About & diagnostics.
