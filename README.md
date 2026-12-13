<div align="center">

# LiveMacro

**Record your touches while the game still responds to them, then replay them exactly.**

No root · No PC after setup · Multi-touch · Exact timing · Undo while recording · Chain, merge and split macros · Timeline editor · Screen-off playback

![Android 10+](https://img.shields.io/badge/Android-10%2B-3DDC84?logo=android&logoColor=white)
![Root not required](https://img.shields.io/badge/root-not%20required-blue)
![Powered by Shizuku](https://img.shields.io/badge/powered%20by-Shizuku-7E57C2)
[![Latest release](https://img.shields.io/github/v/release/Eianex/livemacro)](https://github.com/Eianex/livemacro/releases/latest)
![Kotlin](https://img.shields.io/badge/Kotlin-100%25-7F52FF?logo=kotlin&logoColor=white)

</div>

---

LiveMacro is an Android macro recorder. Put your finger on a piece and drag it: the piece moves
under your finger as usual, and LiveMacro captures the whole path with its exact timing. Replay
it once, in a loop, faster or slower, or with the screen switched off for hours.

It gets the rights it needs from [Shizuku](https://shizuku.rikka.app/), a free app that lends
apps the same permissions as `adb shell`. **You don't need root**, and after a one-time setup you
don't need a computer either.

## Contents

- [Why it works where overlay recorders don't](#why-it-works-where-overlay-recorders-dont)
- [Do I need root?](#do-i-need-root)
- [Setup, step by step](#setup-step-by-step)
- [If your phone is rooted](#if-your-phone-is-rooted)
- [Getting the APK](#getting-the-apk)
- [Recommendations](#recommendations)
- [Everyday use](#everyday-use)
- [Undo while recording](#undo-while-recording) · [Combine, merge and split](#combine-merge-and-split-macros)
- [Screen-off mode](#screen-off-mode) · [Timeline editor](#timeline-editor) ·
  [Text editor](#editing-a-macro-as-text) · [Export and import](#export-share-and-import)
- [Troubleshooting](#troubleshooting)
- [Building from source](#building-from-source)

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

## Do I need root?

**No.** LiveMacro needs two things an ordinary app can't do: read the touchscreen's raw events and
inject touches. Android allows both for the `shell` user (what `adb shell` runs as). Shizuku
starts a small service with those shell rights, from the phone itself over *Wireless
debugging*, and LiveMacro asks Shizuku for them.

| | Without root (most people) | With root |
|---|---|---|
| Developer options + Wireless debugging | needed | not needed |
| One-time pairing code | needed | not needed |
| Wi-Fi when starting Shizuku | needed (any network or hotspot) | not needed |
| After every reboot | open Shizuku → **Start** | starts by itself on boot |
| Android 10 | needs a computer after every reboot | works from the phone |

## Setup, step by step

You do this once. It takes about five minutes.

### 1. Install Shizuku

Get it from [Google Play](https://play.google.com/store/apps/details?id=moe.shizuku.privileged.api)
or [GitHub](https://github.com/RikkaApps/Shizuku/releases). It is free and open source.

### 2. Turn on Developer options

Settings → **About phone** → (on Samsung: **Software information**) → tap **Build number** seven
times. Enter your PIN if asked. A message says *"You are now a developer"*.

### 3. Pair Shizuku with Wireless debugging (first time only)

1. Connect to any Wi-Fi network (a hotspot from another phone works too).
2. Open **Shizuku** → *Start via Wireless debugging* → **Pairing**. Shizuku shows a notification
   that waits for a code.
3. Go to Settings → **Developer options** → **Wireless debugging**, switch it on, then tap
   **Pair device with pairing code**. A six-digit code appears.
4. Type that code into **Shizuku's notification** (pull the notification shade down; it has a
   reply field). Split-screen helps here, but the notification is enough.
5. Shizuku says *pairing successful*. You never do this again on this phone.

### 4. Start Shizuku

Back in Shizuku, tap **Start** under *Start via Wireless debugging*. After a few seconds the top
of Shizuku says **Shizuku is running**.

### 5. Install LiveMacro

Download the APK (see [Getting the APK](#getting-the-apk)), open it and allow installing from
your browser or file manager when Android asks.

### 6. Allow LiveMacro in Shizuku

Open LiveMacro and tap **Allow** when Shizuku asks. LiveMacro then grants itself *display over
other apps* and the notification permission through Shizuku, so you don't have to dig through
settings.

### 7. Run the self-test

Tap **Test** next to *Touchscreen*. Touch the screen: the **red dot** (what LiveMacro records)
should sit inside the **blue ring** (what Android sees). Then tap **Record test**, draw a few
strokes and tap **Stop**. The drawing is replayed in **green** on top of the blue. If green
covers blue, everything works on your phone.

### 8. Optional: add the Quick Settings tile

Pull down Quick Settings, tap the pencil and drag the **LiveMacro** tile in. It toggles the
floating controls from anywhere.

### After a reboot

Shizuku stops when the phone restarts. Open Shizuku and tap **Start** (step 4). No pairing, no
computer. You need Wi-Fi only for that moment; once Shizuku runs, it keeps working offline until
the next restart. If you forget, LiveMacro's bubble buttons look dimmed, and tapping ● or ▶
takes you straight to Shizuku.

### Android 10

Wireless debugging only exists from Android 11. On Android 10, start Shizuku from a computer with
a USB cable instead: Shizuku → *Start via connected computer* shows the single `adb` command to
run. This is needed after every restart; everything else works the same.

## If your phone is rooted

Root is never required, but it makes setup shorter. In Shizuku, use **Start (for rooted
devices)** and grant Shizuku root when your root manager (Magisk, KernelSU, APatch…) asks. Then:

- **Skip steps 2, 3 and 4** (Developer options, pairing and Wireless debugging). Do steps 1, 5, 6
  and 7 as above.
- **Skip the reboot routine**: with root, Shizuku starts by itself when the phone boots, so
  LiveMacro is ready without opening Shizuku.
- **No Wi-Fi needed**, and **Android 10 needs no computer**.

LiveMacro itself works the same either way; it only talks to Shizuku. Use the Shizuku app (not
another Shizuku-compatible module) so that LiveMacro can find it.

## Recommendations

- **Run the self-test after installing** and after any big system update. It tells you in ten
  seconds whether recording and replay line up on your phone.
- **Lock the screen rotation** before recording and keep the game in the same orientation when
  replaying. Positions are stored as fractions of the screen, so resolution changes don't matter,
  but the orientation does.
- **Record short, clean pieces** and join them with **Insert macro…** in the timeline editor.
  Fixing a 20-second piece is easier than re-recording a 5-minute run.
- **Use pause (❚❚) instead of stopping** when you need to set something up mid-recording; the
  paused time is cut out.
- **Keep your hands off the screen during replay.** Your touches still reach the game and mix
  with the replayed ones; stop with ■ first.
- **Turn off battery optimisation** for Shizuku and LiveMacro (Settings → Apps → *Battery* →
  *Unrestricted*) for long loops, so the system doesn't stop them.
- **Long sessions**: use [screen-off mode](#screen-off-mode) and keep the phone on a charger.
- **Back up with Export all** now and then. Uninstalling the app deletes its macros.
- **Use it fairly.** Some online games forbid automation in their terms of service. You are
  responsible for where you use macros.

## Getting the APK

**[Download the latest APK from Releases](https://github.com/Eianex/livemacro/releases/latest)**,
open it on the phone and allow installing from your browser or file manager when Android asks.

Development builds: every push to `main` also builds the APK with GitHub Actions (**Actions** tab →
latest green **Build APK** run → **LiveMacro-N** artifact; you need to be signed in to GitHub).

Every build is signed with the same key (`app/livemacro.keystore`), so new versions install as
updates and your saved macros are kept.

## Everyday use

1. Turn on the floating controls with the tile or the app's big button.
2. In the game, tap **●**. The bubble gets a red outline and a timer.
3. Play normally. Drag, hold, use two fingers, whatever you need.
4. Need a break? Tap **❚❚**. The bubble turns amber and blinks "paused"; nothing you do is
   recorded. Tap **▶** to continue. The paused time is cut out, so the macro continues as if
   you never stopped. While paused, **↶** undoes the last gestures (see below).
5. Tap **■**. The macro is saved and selected. Touches on the bubble itself (moving it, pause,
   stop) are left out automatically.
6. Tap **▶** to replay. Tap **■** to stop early, or **❚❚** (right under ■) to pause: fingers
   being held lift, the bubble turns amber, and the phone is yours. Tap **▶** there to carry on
   exactly where it stopped (a held drag is pressed down again first). Pause as often as you like.

While recording, the bubble shows the time and how many gestures you have recorded (`0:12·5`).

The **⋯** button opens a small menu: pick which macro ▶ plays, choose **Repeat** (*Once*, *N×*
with − / + to set N, or *Loop* until stopped), set the speed (½×, 1×, 2×), **Combine macros…**,
**Split selected macro…**, turn the screen off, open the app, or hide the bubble. While playing
N times the bubble counts `2/5`; looping it shows `↻3`. Drag the bubble anywhere; it snaps
to the nearest edge. Rename and delete macros in the app.

Timing is kept exactly, including pauses between gestures and the pause before you tapped ■,
so loops keep the rhythm you recorded.

## Undo while recording

Made a mistake? Tap **❚❚**, then **↶** (it appears in red under the pause button while paused).

- An undone **tap** shows a red ✕ where it was. It is **not** tapped again.
- An undone **drag** (or multi-finger gesture) is drawn in red and **performed backwards** —
  end to start, with the same timing and holding — so the piece you moved goes back where it
  was in the game too.
- Tap ↶ again to go further back, as many times as you like. The bubble shows how many
  gestures are left.
- Tap **▶** to continue recording. Time goes back to where the undone gesture started, so the
  next gesture follows the previous one as if the mistake never happened.

## Combine, merge and split macros

The results are new macros; the originals are kept. Every gesture stays a separate piece, so
you can still edit the result in the timeline editor.

**Chain (one after another).** Bubble ⋯ → *Combine macros…* (or **Combine** next to *Macros*
in the app) → *One after another*. Add macros step by step; for each one choose **Once**,
**Several times…** (any number) or **Loop forever**. A loop-forever step ends the chain: the
macro plays everything before it once, then repeats that step until you stop it. *↶ Remove
last step* fixes a wrong pick; *✔ Save* creates the chain and selects it.

**Merge (at the same time).** *Combine macros…* → *At the same time*: tick two or more macros
and they become one macro whose gestures all play together (overlapping touches become
multi-finger touches, up to 16 fingers).

**Split.** A macro's ⋮ → *Split in two…* (or bubble ⋯ → *Split selected macro…*) lists every gap
between gestures; pick one and you get *Name (part 1)* and *Name (part 2)*. In the timeline
editor, ⋮ → *Split here into two macros* splits at the playhead. Chaining part 1 and part 2
gives back the original exactly.

**Loop forever from a point.** In the timeline editor, ⋮ → *Loop forever from here*: the macro
plays once from the start, then repeats from the playhead to the end until stopped (*Remove
loop-forever point* undoes it). In the text editor this is the `loopfrom 8.0` line.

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

## Troubleshooting

- **"Shizuku isn't running"**: open Shizuku and tap Start ([after a reboot](#after-a-reboot)).
- **Shizuku's Start fails or pairing never finishes**: make sure you are on Wi-Fi, switch
  Wireless debugging off and on, and pair again. Some phones turn Wireless debugging off when
  the Wi-Fi network changes.
- **The Shizuku permission dialog never appears**: in Shizuku → *Authorized applications*, switch
  LiveMacro on.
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

## Building from source

No Android Studio needed: fork the repo and every push to `main` builds the APK in GitHub Actions
(Actions → Build APK → **Run workflow** to start one by hand). To build locally: JDK 17 and
Gradle 8.11, then `gradle :app:assembleRelease` (needs an Android SDK path in
`local.properties`).
