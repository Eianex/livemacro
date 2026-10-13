# LiveMacro

An Android macro recorder that records your touches **while the game still responds to them**.
Put your finger on a piece and drag it, and the piece moves under your finger as usual. LiveMacro
captures the whole path with its exact timing, then replays it whenever you want.

No root, no computer after setup. It runs through [Shizuku](https://shizuku.rikka.app/).

## Why it works where overlay recorders don't

Ordinary recorders (Macrorify, Clickmate, Routines+…) put an invisible layer over the screen. That
layer either swallows your touch, which freezes the game while recording, or lets it through and
sees nothing. LiveMacro reads the touchscreen's own kernel event stream (`/dev/input/eventX`)
with shell rights from Shizuku. Reading that stream doesn't take anything away from Android, so
the game gets your finger normally while every position and timestamp is captured.

Replay injects real multi-touch events (down, move, second finger, lift…) at system level, the
same way `adb shell input` does, with the original timing.

Positions are stored as fractions of the touch panel, not pixels. Changing the screen resolution
(FHD+/QHD+) or rotating the phone doesn't shift them.

## Building (no Android Studio)

Every push to `main` builds the APK with GitHub Actions:

1. Push this repo to GitHub.
2. Open the repo's **Actions** tab, then the latest **Build APK** run.
3. Download the **LiveMacro-N** artifact (a zip), unzip it and install the `.apk` on the phone.

You can also start a build by hand: Actions → Build APK → **Run workflow**.

Every build is signed with the same key (`app/livemacro.keystore`), so new versions install as
updates and your saved macros are kept.

## One-time setup on the phone

1. **Install Shizuku** from the Play Store or [shizuku.rikka.app](https://shizuku.rikka.app/download/).
2. **Turn on Developer options**: Settings → About phone → Software information → tap
   *Build number* 7 times.
3. **Start Shizuku**: open Shizuku and follow *Start via Wireless debugging*. The first time,
   it asks you to pair using the code shown under Settings → Developer options →
   Wireless debugging → *Pair device with pairing code*. Pairing happens once.
4. **Install LiveMacro**, open it, and tap **Allow** when it asks for Shizuku. LiveMacro then
   grants its own "display over other apps" and notification permissions through Shizuku.
5. Tap **Test** next to *Touchscreen*. Touch the screen: the red dot (what LiveMacro records)
   should sit inside the blue ring (what Android sees). Then tap **Record test**, draw a few
   strokes and tap **Stop**. The drawing is replayed in green on top of the blue. If green covers
   blue, everything works on your phone.
6. Optional: pull down Quick Settings, tap the pencil and add the **LiveMacro** tile.

## Everyday use

1. Turn on the floating controls with the tile or the app's big button.
2. In the game, tap **●**. The bubble gets a red outline and a timer.
3. Play normally. Drag, hold, use two fingers, whatever you need.
4. Tap **■**. The macro is saved and selected. Touches on the bubble itself (moving it, the stop
   tap) are left out automatically.
5. Tap **▶** to replay. Tap **■** to stop early.

The **⋯** button opens a small menu: pick which macro ▶ plays, switch between *Once* and *Loop*,
set the speed (½×, 1×, 2×), open the app, or hide the bubble. Drag the bubble anywhere; it snaps
to the nearest edge. Rename and delete macros in the app.

Timing is kept exactly, including pauses between gestures and the pause before you tapped ■,
so loops keep the rhythm you recorded.

## After restarting the phone

Shizuku stops when the phone restarts. Open Shizuku and tap **Start**. That's all; no computer
is involved. Wireless debugging needs a Wi-Fi connection at that moment (any network, including
another phone's hotspot). Once Shizuku is running it keeps working without Wi-Fi until the next
restart.

If you forget, the bubble's buttons look dimmed, and tapping ● or ▶ takes you to Shizuku.

## Troubleshooting

- **"Shizuku isn't running"**: open Shizuku and tap Start (see above).
- **Touchscreen shows a problem**: the message under *Touchscreen* says what failed. Stop and
  start Shizuku, then reopen LiveMacro.
- **Replay lands in the wrong place**: make sure the screen is rotated the same way as when you
  recorded. The Test screen shows the recorder's offset in pixels.
- **Touches during replay**: your own touches still reach the game during replay and mix with
  the replayed ones. Stop with ■ first.

## Project layout

```
app/src/main/aidl/…/IInputService.aidl   interface to the privileged service
app/src/main/java/com/eianex/livemacro/
  server/      runs inside Shizuku (shell rights)
    InputService.kt    service entry point
    TouchDevice.kt     finds the touchscreen via `getevent -pl`
    EvdevReader.kt     reads kernel touch events (multi-touch protocol B)
    Recorder.kt        builds gestures, drops touches on the bubble
    Player.kt          replays with original timing
    TouchSequencer.kt  turns finger states into DOWN/MOVE/POINTER_UP/... events
    Injector.kt        injects events into the system
  shared/      geometry and macro file format, used by both sides
  overlay/     floating bubble (foreground service)
  MainActivity.kt, TestActivity.kt, MacroTileService.kt, Backend.kt (Shizuku connection)
app/src/test/  unit tests for parsing, recording, geometry, file format, event sequencing
```

To build locally instead: JDK 17 and Gradle 8.11, then `gradle :app:assembleRelease`
(needs an Android SDK path in `local.properties`).
