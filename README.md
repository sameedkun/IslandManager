# Island Manager

Puts notifications from the apps you choose into the **HyperOS Super Island** (Xiaomi's "dynamic island"), plus timers, battery and network islands. No root, no internet access, no accounts.

Built for and tested on a Redmi Note 14 Pro (HyperOS 3, Android 16, global ROM).

## What it does

- **Mirror any app into the island**: messages (photo, name and text), calls with a live timer and Answer / Decline / Hang up buttons, and ongoing activity such as downloads, deliveries and rides with a progress ring.
- **Per-app settings**: on/off, messages / ongoing / both, priority, accent colour, pop-open behaviour, and blocking specific notification types (channels).
- **Filters**: silent notifications, promotional notifications, keyword blocking and duplicate suppression.
- **Profiles**: Normal, Work, Gaming and Quiet, switched manually or automatically (Do Not Disturb, game on screen, work hours).
- **Timers**: countdowns and stopwatches that run in the island, several at once.
- **Battery**: low battery warning, fully charged, charging speed in watts.
- **Network**: VPN connected (with duration) and Wi-Fi / mobile data changes.
- **History**: what was shown, filtered (and why) or failed.

## How it works

HyperOS SystemUI renders a notification in the island when it carries Xiaomi's focus-notification extras: `miui.focus.param` (JSON), `miui.focus.pics` (icons) and `miui.focus.actions` (buttons). On global builds SystemUI accepts these from any app. The JSON field names were taken from SystemUI's own models (`Template`, `IslandTemplate`, `BigIslandArea`, `ChatInfo`, `TimerInfo`, ...). See `IslandPoster.kt`.

A `NotificationListenerService` reads notifications from the enabled apps and re-posts them in that format. Originals are never changed.

Limits: only Xiaomi's island layouts can be used, HyperOS hides an app's own island while that app is on screen, and music is left to Xiaomi's built-in media island.

## Install

Download the APK from the [Actions artifacts](../../actions) or [Releases](../../releases), install it, then open the **Setup** tab and fix everything marked ✗.

If Android says a permission is a "restricted setting": *App info → ⋮ → Allow restricted settings*, then try again.

## Build

```
./gradlew assembleRelease
```

Signing reads `keystore.properties` (not committed) or the `SIGNING_*` environment variables. CI builds every push with `.github/workflows/build.yml`; tags starting with `v` also publish a release.
