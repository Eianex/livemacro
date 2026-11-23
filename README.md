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
4. Need a break? Tap **❚❚**. The bubble turns amber and blinks "paused"; nothing you do is
   recorded. Tap **▶** to continue. The paused time is cut out, so the macro continues as if
   you never stopped.
5. Tap **■**. The macro is saved and selected. Touches on the bubble itself (moving it, pause,
   stop) are left out automatically.
6. Tap **▶** to replay. Tap **■** to stop early.

The **⋯** button opens a small menu: pick which macro ▶ plays, switch between *Once* and *Loop*,
set the speed (½×, 1×, 2×), open the app, or hide the bubble. Drag the bubble anywhere; it snaps
to the nearest edge. Rename and delete macros in the app.

Timing is kept exactly, including pauses between gestures and the pause before you tapped ■,
so loops keep the rhythm you recorded.

## Screen-off mode

Let a macro run for hours with the screen completely dark, like a server:

- Bubble **⋯** → **Turn screen off**. After a moment the display panel switches off entirely:
  no backlight, no glow. The phone stays awake and unlocked, and Shizuku, LiveMacro, the game
  and the macro all keep running.
- **Press Volume Up twice quickly** to light it again. (The presses also change the volume, as
  usual.)
- **Screen while playing: Off** in the same menu turns the screen off automatically whenever a
  macro starts playing, and back on when it ends or you stop it.
- Safety net: if anything goes wrong, press the **power button** twice. The phone sleeps and
  wakes normally, which always brings the screen back.

While the screen is off LiveMacro keeps the phone from sleeping on its own (that would lock it
and pause the game). Lock the screen rotation: some phones light the panel again when they
rotate (LiveMacro switches it off again within a few seconds).

## Timeline editor

Tap a macro in the app to select it, then **Edit**. It works like a video editor:

- **Phone preview (top)**: a miniature of the screen, turned as when you recorded, with a
  screenshot of the game taken when recording started. It shows every finger touching at the
  playhead, with the trail it has drawn so far. The selected gesture's whole path is dashed.
- **Timeline (bottom)**: one block per gesture (taps blue, drags green, multi-finger purple).
  The white playhead stays in the middle: drag the timeline to move through time, fling it,
  pinch to zoom. The red dashed line is where a loop starts over; drag its handle on the ruler.
- **Transport**: go to start, previous/next gesture, and ▶ to play the preview in real time.

Editing:

- Tap a block or a touch to select it.
- **Move on screen**: drag a touch on the phone preview. The whole gesture moves with it.
- **Move in time**: drag the selected block along the timeline. It snaps to the playhead.
- **Add**: long-press an empty spot on the phone to add a tap there at the playhead, or use
  **+ Tap** / **+ Swipe** and then drag them into place.
- **Insert macro…** puts another macro's gestures at the playhead, so you can build macros from
  pieces you recorded separately.
- With a gesture selected: **−0.1 s / +0.1 s**, **Start at playhead**, **Copy at playhead**,
  **Delete**.
- **Loop end here** sets where a loop starts over.
- **Undo / Redo** in the toolbar; a whole drag counts as one step.
- **Save** overwrites the macro. ⋮ → **Save as new macro** keeps the original and continues
  editing the copy. Leaving with unsaved changes asks first.

## Editing a macro as text

In the app, a macro's ⋮ menu → **Edit as text** (or ⋮ → *Edit as text* in the timeline editor)
shows it as one line per gesture:

```
rotation 90          screen turned left while recording (0 upright, 270 turned right)
end 12.500           when a loop starts over

0.000 tap 45.20 80.10 0.08                tap at x 45.2 %, y 80.1 %, held 0.08 s
1.500 tap 60 30                           a tap you added by hand
2.000 swipe 10 50 90 50 0.4               straight swipe in 0.4 s
3.000 path +0 45.2,80.1 +0.016 45.5,80 … +0.85 up    a recorded drag
```

The first number is when the gesture starts, in seconds from the start of the macro (a
stopwatch, not a wait after the previous line). So moving or deleting one line never shifts the
others, and lines can be in any order. Positions are % of the screen, x from the left and y from
the top, as the screen was turned while recording.

- **Duplicate line** copies the line under the cursor; change its first number to repeat the
  gesture at another moment.
- **+ Tap** / **+ Swipe** add a template half a second after the current line.
- Gestures that overlap in time become multi-finger touches.
- **Save** checks everything first and points at the line if something is wrong.
  **Save as copy** keeps the original.
- The menu can show positions as seen in another rotation. That only changes how the numbers
  are written, not where the touches land.

## Export, share and import

- ⋮ → **Export…** saves one macro as `Name.livemacro` wherever you choose (Downloads, Drive…).
- ⋮ → **Share…** sends it through any app (Telegram, WhatsApp, email…).
- **Export all** (next to *Macros*) saves every macro into one backup file.
- **Import** picks a `.livemacro` file (one macro or a backup). Opening a `.livemacro` file from a
  file manager or a chat also offers LiveMacro to import it.

Positions are stored as fractions of the screen, so a macro also replays correctly on another
phone with a different resolution, as long as the game looks the same.

## Where macros are stored

Inside the app's private folder (`/data/data/com.eianex.livemacro/files/macros/`), each macro
is one self-contained `<id>.livemacro` file, the same format export and import use. It holds the
name, the screen rotation, the screenshot, the loop end and the gestures, each stored as a
separate piece with every touch sample and its timing. `index.json` only caches names and
durations for the lists, and is rebuilt from the files if it's missing.

Other apps can't see this folder, and uninstalling the app deletes it. Use **Export all** for
backups. Updating LiveMacro keeps your macros.

## Android versions

LiveMacro runs on Android 10 and newer (Galaxy S9/S9+ up to current phones like the S24 Ultra).

On **Android 10** one step is different: wireless debugging only exists from Android 11, so
Shizuku can't start itself from the phone. Start it from a computer with a USB cable instead
(Shizuku → *Start via connected computer* shows the command). This is needed once after every
restart of the phone; everything else works the same.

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
    Recorder.kt        builds gestures, drops touches on the bubble, pause/resume
    Player.kt          replays with original timing
    TouchSequencer.kt  turns finger states into DOWN/MOVE/POINTER_UP/... events
    Injector.kt        injects events into the system
  shared/      used by both sides
    Model.kt           Gesture, Gestures (split/merge), MacroDoc: the modular macro model
    MacroFormat.kt     binary bodies; MacroArchive.kt  the .livemacro file
    MacroText.kt       text editor format; Geometry.kt  rotation mapping
  timeline/    EditorModel (state, undo/redo), PhonePreviewView, TimelineView
  overlay/     floating bubble (foreground service)
  MainActivity.kt, TimelineActivity.kt, EditorActivity.kt (text), TestActivity.kt,
  MacroTileService.kt, Backend.kt (Shizuku connection), MacroStore.kt (saved macros),
  Thumbnails.kt (screenshots)
app/src/test/  unit tests: parsing, recording and pause, model, file formats, text editor,
               editor history, event sequencing
docs/TICKETS.md  what is built and what could come next
```

To build locally instead: JDK 17 and Gradle 8.11, then `gradle :app:assembleRelease`
(needs an Android SDK path in `local.properties`).
