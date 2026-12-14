# iOS Volume HUD — for Android

![Preview](preview.png)

A recreation of the iOS volume indicator: a vertical capsule pinned to the left edge, the
fill rising from the bottom, the icon inverting exactly where the fill passes under it, and
the spring animations. It opens out of a line and closes back into one. Two builds are
included.

**Live demo:** https://dabidjstsimple.github.io/ios-volume-hud/ · **APK:** [Releases](../../releases/latest)

| Build | File | Runs on |
|---|---|---|
| **Native Android app** | `iOS-Volume-HUD.apk` | Any Android 6.0+ device (minSdk 23). System-wide overlay. |
| **Web version** | `index.html` | Any browser, including Android Chrome. Installable as a PWA. |

---

## 1. The Android app

### Install

**[Download the APK →](../../releases/latest)**

```
adb install -r iOS-Volume-HUD.apk
```

Or copy the APK to the phone and tap it (allow "install unknown apps" for your file manager).

The APK is signed with a debug key, which is all you need for sideloading.

### Use

1. Open **iOS Volume HUD**.
2. Tap **Grant overlay permission** → allow "Display over other apps".
3. Tap **Start the HUD**.
4. Press a volume key anywhere on the phone.

If nothing appears, tap **Show the HUD once**. That draws the overlay directly, so it tells
you whether the problem is the window or the volume detection. The line under the buttons
also reports how long ago a volume change was last detected.

### How it works

| Piece | File | Job |
|---|---|---|
| Volume watcher | `VolumeWatcher.java` | Three channels: a `ContentObserver` on `Settings.System`, the `VOLUME_CHANGED_ACTION` broadcast, and a 150 ms poll of `AudioManager` as the guarantee. De-duplicated by step, so one press produces one update. |
| Service | `VolumeHudService.java` | Foreground service that owns the watcher and the window. |
| Window | `HudOverlay.java` | One `TYPE_APPLICATION_OVERLAY` window, created once and reused, positioned below the status bar / display cutout. Non-focusable and non-touchable, so it never steals input. |
| Drawing | `VolumeHudView.java` | Everything is drawn on a `Canvas` — no XML shapes, no OEM widget styling — so it looks identical on every device. |
| App screen | `MainActivity.java` | Permission flow, start/stop, live preview. |

The glyph is drawn twice, in white and in near-black, and each copy is clipped at the fill
edge. That is how the icon flips colour exactly where the fill passes under it, like iOS.

### Build from source

```
cd android
echo "sdk.dir=/path/to/Android/sdk" > local.properties
./gradlew assembleDebug
```

Requires JDK 17+ and Android SDK 34. Output lands in `app/build/outputs/apk/debug/`.

Run the tests:

```
./gradlew test
```

Six tests, all on the JVM via Robolectric:

| Test | What it pins down |
|---|---|
| `activityInflatesWithoutCrashing` | the layout inflates (this is the v1.0.0 crash) |
| `hudDrawsAtEveryVolumeStep` | drawing survives all 17 steps |
| `timelineHoldsThenCollapsesThenSlidesOut` | the dismiss sequence is monotonic and *ends* |
| `drawsAtEveryPointOfTheAnimation` | drawing survives every phase |
| `volumeWatcherDetectsChangesWithoutBroadcasts` | a volume change reaches the HUD (this is the v1.0.1 bug) |
| `repeatedReadsOfTheSameVolumeDoNotRefire` | polling doesn't spam the HUD |

The two regression tests were checked against the old code: with the observer-only watcher,
`volumeWatcherDetectsChangesWithoutBroadcasts` fails with *"a volume change must reach the HUD"*.

### Limitations

- **Landscape and rotation.** The window uses `Gravity.START | CENTER_VERTICAL`, so it stays on
  the left edge and vertically centred without any manual maths; the left inset is re-read on
  every configuration change because a cutout or the nav bar can end up on that side. The
  capsule is also capped at 40 % of the screen height so it never overflows a short window.
- The HUD shows the **media** stream (`volume_music`). Ring/notification volume changes
  don't trigger it — that's deliberate, iOS behaves the same way.
- Some OEM skins (MIUI, ColorOS, EMUI) kill background services aggressively. If the HUD
  stops appearing, disable battery optimisation for the app.
- **The system volume panel cannot be replaced from adb on a stock, unrooted phone.** See below.

### Can adb replace the system volume panel?

No. Android's volume dialog is drawn by `SystemUI`, and there is no `settings` key, `cmd` or
`am` command that hides or restyles it on an unrooted device:

| Command | What it actually does |
|---|---|
| `adb shell settings put system volume_*` | Changes a volume value. No effect on the panel's appearance. |
| `adb shell cmd overlay enable` | Enables a Runtime Resource Overlay. SystemUI's volume dialog is not an overridable target, so this cannot restyle it. |
| `adb shell pm disable com.android.systemui` | Removes the panel — and the status bar, quick settings and navigation with it. |
| Root + patched `SystemUI.apk` | The only real way, and it breaks on every OTA. |

So an overlay window is the supported approach, which is what this app does. The HUD draws on
top of the system panel rather than replacing it.

What adb *can* do is skip the permission taps and keep the service alive:

```
# grant "display over other apps" without touching the phone
adb shell appops set com.ioshud.volume SYSTEM_ALERT_WINDOW allow

# start the HUD
adb shell am start-foreground-service -n com.ioshud.volume/.VolumeHudService \
  -a com.ioshud.volume.START

# draw it once, to test the window without pressing a key
adb shell am start-foreground-service -n com.ioshud.volume/.VolumeHudService \
  -a com.ioshud.volume.PREVIEW

# stop the system from freezing it in the background
adb shell cmd deviceidle whitelist +com.ioshud.volume

# is the service actually alive?
adb shell dumpsys activity services com.ioshud.volume | grep -i "ServiceRecord\|isRunning"
```

If the service is alive but no pill appears, `adb logcat -s AndroidRuntime` will name the
window error, and the app screen shows the same message under the buttons.

- The pill does not use real backdrop blur. Overlay windows can't blur what's behind them
  on stock Android, so the material is a translucent dark fill instead. It reads the same
  over light and dark content.

---

## 2. The web version

Open `index.html`. On a phone, "Add to Home screen" installs it full-screen with an icon
(`manifest.json` + `sw.js` make it work offline).

**Controls:** side buttons or arrow keys (desktop) · swipe up/down on the screen · the
bottom dock · the slider.

Browsers can't read hardware volume keys — no web API exposes them — so the web build is
driven by touch, the dock and the slider. It is silent: no audio is played or generated.

### The animation spec

Both builds use the same numbers, integrated as a damped spring rather than a CSS easing
curve, which is what gives it the iOS feel.

| Element | Stiffness / damping | Notes |
|---|---|---|
| Entry | 430 / 27 | width 0.10 → 1 (opens out of a line at the left edge), opacity 0 → 1 with a slight overshoot |
| Fill | 330 / 27 | 250 / 23 when you jump more than two steps — big jumps spring harder |
| Endpoint | 520 / 22 | a 3.5 % squash when you hit 0 % or 100 % |

The dismiss sequence is time-based, not spring-based, because it needs exact beats:

| Window | What happens |
|---|---|
| 0 → 1000 ms | full pill, holds |
| 1000 → 1300 ms | collapses to a line (width → 12 %, eased out; the glyph fades, the fill stays white) |
| 1300 → 2200 ms | sits as a line |
| 2200 → 2560 ms | slides off the left edge, eased in, fading as it goes |
| 2560 ms | window removed |

Any volume change inside that window restarts the clock and re-expands the pill, so hammering
the volume key never leaves it stuck as a line.

Volume is quantised to **16 steps**, like iOS. At 0 % the glyph becomes a slashed speaker;
one wave up to ~55 %, two waves above.

---

## Colours and metrics

| Token | Value |
|---|---|
| Capsule | 60 × 153 dp in portrait (width ≈ 15.5 % of the screen, height capped at 40 %), radius = half the width |
| Position | left edge, 14 dp inset plus any cutout / nav-bar inset, vertically centred |
| Material | `#2B2B2F` at 70 % opacity |
| Fill | `#FFFFFF` |
| Glyph over fill | `#111114` |
| Glyph over material | `#FFFFFF` |
| Glyph box | 44 % of the capsule width, centred horizontally, 24 % of the width above the bottom |
