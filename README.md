# iOS Volume HUD — for Android

![Preview](preview.png)

A recreation of the iPhone volume indicator: the pill, the material, the icon that inverts
where the white fill passes under it, and the spring animations. Two builds are included.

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
4. Press a volume key anywhere on the phone. The pill appears in the top-left, holds for
   1.6 s, then springs away.

The slider inside the app changes the real media volume, so you can test the whole path
without touching the keys.

### How it works

| Piece | File | Job |
|---|---|---|
| Volume watcher | `VolumeHudService.java` | Foreground service with a `ContentObserver` on `volume_music`. Catches every source of change — hardware keys, apps, Assistant, Bluetooth remotes — without needing an AccessibilityService. |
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

Run the tests (they inflate the real layout and draw the HUD at all 17 volume steps):

```
./gradlew test
```

### Limitations

- The HUD shows the **media** stream (`volume_music`). Ring/notification volume changes
  don't trigger it — that's deliberate, iOS behaves the same way.
- Some OEM skins (MIUI, ColorOS, EMUI) kill background services aggressively. If the HUD
  stops appearing, disable battery optimisation for the app.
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
driven by touch and the slider. It plays a soft synth pad whose gain follows the volume,
so the changes are actually audible.

### The animation spec

Both builds use the same numbers, integrated as a damped spring rather than a CSS easing
curve, which is what gives it the iOS feel.

| Element | Stiffness / damping | Notes |
|---|---|---|
| Entry | 430 / 27 | scale 0.88 → 1, translateY −14 → 0, opacity 0 → 1 with a slight overshoot |
| Fill | 330 / 27 | 250 / 23 when you jump more than two steps — big jumps spring harder |
| Exit | 300 / 34 | after 1.6 s idle, fades and shrinks away |
| Endpoint | 520 / 22 | a 3.5 % squash when you hit 0 % or 100 % |

Volume is quantised to **16 steps**, like iOS. At 0 % the glyph becomes a slashed speaker;
one wave up to ~55 %, two waves above.

---

## Colours and metrics

| Token | Value |
|---|---|
| Pill | 180 × 50 dp, radius 25 dp (fully round) |
| Material | `#2B2B2F` at 70 % opacity |
| Fill | `#FFFFFF` |
| Glyph over fill | `#111114` |
| Glyph over material | `#FFFFFF` |
| Glyph box | 26 dp, 14 dp from the left edge |
| Position | 16 dp from the left, 6–8 dp below the status bar |
