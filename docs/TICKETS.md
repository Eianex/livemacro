# LiveMacro tickets

Status: **Done** = implemented in this repo, **Next** = proposed follow-up.

## Foundation

### LM-1 · Live touch recording through Shizuku: Done
Read the touchscreen's kernel events (`/dev/input/eventX`, multi-touch protocol B) from a Shizuku
user service without grabbing the device, so the game keeps receiving every touch.
Files: `server/EvdevReader.kt`, `server/TouchDevice.kt`, `server/InputService.kt`.

### LM-2 · Exact replay: Done
Inject real multi-finger MotionEvents (DOWN, MOVE, POINTER_DOWN/UP, UP) at system level with the
recorded timing. Files: `server/Player.kt`, `server/TouchSequencer.kt`, `server/Injector.kt`.

### LM-3 · Floating controls and Quick Settings tile: Done
Draggable bubble (record, play, menu), edge snapping, foreground service, tile to toggle it.
Touches on the bubble are never recorded. Files: `overlay/OverlayService.kt`, `MacroTileService.kt`.

### LM-4 · Self-test screen: Done
Compares where Android and the recorder see each finger, then replays a test drawing.
File: `TestActivity.kt`.

### LM-5 · Android 10 and newer: Done
Minimum Android 10 (Galaxy S9/S9+ and later), no upper limit. Calls that only exist on newer
versions are guarded: notification permission (13+), bubble placement next to a camera cutout
(11+), typed foreground service (14+). On Android 10, Shizuku itself has to be started from a
computer with ADB after each restart, because wireless debugging only exists from Android 11.

## Modular macro format

### LM-10 · Gesture-based model: Done
A macro is a list of separate **gestures** (tap, drag, multi-finger), each with its own start
time and samples, plus name, rotation, loop end and screenshot (`shared/Model.kt`: `Gesture`,
`Gestures`, `MacroDoc`). Gestures are only merged into one touch stream for playback, so a
gesture added on top of another stays a separate piece you can move or delete.

### LM-11 · One file format inside and outside the app: Done
Every macro is stored as its own `.livemacro` file (`macros/<id>.livemacro`), exactly what
export, share and import use. `index.json` is only a cache for the lists and is rebuilt from the
files. There is a single format version; earlier development formats are not supported (start
from a fresh install). Files: `shared/MacroArchive.kt`, `shared/MacroFormat.kt`, `MacroStore.kt`.

### LM-12 · Export, share, import, duplicate: Done
Per-macro Export… / Share…, Export all (backup), Import, open-with for `.livemacro` files,
Duplicate. File: `MainActivity.kt`.

### LM-13 · Text editor: Done
One line per gesture (`tap`, `swipe`, `path`), stopwatch times, positions in % as seen in the
recorded rotation. Edits keep gestures separate. Files: `shared/MacroText.kt`, `EditorActivity.kt`.

## Recording

### LM-20 · Pause and resume recording: Done
While recording, the bubble's middle button becomes ❚❚. Paused: nothing is recorded, the bubble
turns amber and blinks "paused", ▶ continues. The paused time is cut out using the kernel
timestamps of the pause and resume taps, so the macro continues seamlessly. A finger still held
when pausing is released at its last position. Stopping while paused works too.
Files: `server/Recorder.kt`, `overlay/OverlayService.kt`.

### LM-21 · Screenshot with every recording: Done
When recording starts, Shizuku takes a screenshot (`screencap`), shrunk to a small JPEG and stored
in the macro. The timeline editor shows it behind the touches. File: `Thumbnails.kt`.

### LM-22 · Undo while paused: Done
While recording is paused, ↶ removes the last gesture, repeatedly. Undone taps show a red ✕ and
are not repeated; undone drags are drawn in red and performed backwards (same timing) so the game
undoes them too. The timeline rewinds to the undone gesture's start. Files: `server/Recorder.kt`
(`undoLast`), `server/InputService.kt` (`undoLastGesture`), `overlay/UndoMarks.kt`.

### LM-23 · Gesture counter while recording: Done
The bubble shows `m:ss·N` (N gestures recorded so far).

## Combining macros

### LM-50 · Chain with per-step repeats: Done
Macros one after another, each once, N times or looping forever (ends the chain). Stored as an
ordinary macro plus an optional loop-forever point (`loopFromUs`, a backward-compatible trailer
in the LMC2 body; `loopfrom` line in the text editor). Files: `shared/Combine.kt`, `MacroTools.kt`.

### LM-51 · Merge (layer): Done
Several macros playing at the same time, merged into one.

### LM-52 · Split: Done
At a gap between gestures (from the list or the bubble) or at the editor's playhead.

### LM-53 · Repeat N times: Done
Repeat is Once / N× / Loop in the app and the bubble (− / + for N); the bubble counts `k/N`.

## Timeline editor

### LM-30 · Edit button on the selected macro: Done
The selected macro's card shows **Edit**, which opens the timeline editor. The ⋮ menu has
*Edit timeline* and *Edit as text*.

### LM-31 · Timeline: Done
Video-editor style: the playhead stays in the middle and gestures scroll under it. Drag to scrub,
fling, pinch to zoom. One block per gesture, colored by kind (tap blue, drag green, multi
purple), stacked in lanes when they overlap. Red marker = loop end, with a draggable handle on
the ruler. File: `timeline/TimelineView.kt`.

### LM-32 · Phone preview: Done
A miniature of the phone, turned as during recording, with the screenshot behind. At the playhead
it shows every finger touching (dot plus the trail drawn so far) and the whole dashed path of
the selected gesture. File: `timeline/PhonePreviewView.kt`.

### LM-33 · Direct manipulation: Done
- Drag a touch on the phone to move that gesture on screen (it stays inside the screen).
- Select a block, then drag it to move it in time; it snaps to the playhead.
- Long-press an empty spot on the phone to add a tap there at the playhead.
- Tap a touch or a block to select it; selecting jumps the playhead to it.

### LM-34 · Editing actions: Done
Nothing selected: + Tap, + Swipe, Insert macro… (another macro's gestures at the playhead),
Loop end here. Selected: −0.1 s, +0.1 s, Start at playhead, Copy at playhead, Delete.
Transport: go to start, previous/next gesture, play/pause preview.

### LM-35 · Undo, redo, save: Done
Undo/redo for every change (a drag counts as one step). Save overwrites; *Save as new macro* asks
for a name and keeps editing the copy. Leaving with unsaved changes asks first. Saving refuses
combinations with more than 16 fingers at once and selects the gesture at fault.
Files: `timeline/EditorModel.kt`, `TimelineActivity.kt`.

## Screen-off mode

### LM-46 · Screen-off mode: Done
Switch the display panel off while the phone stays awake and unlocked, so macros run with zero
light ("server mode"). Same technique as scrcpy's "turn screen off" (`SurfaceControl
.setDisplayPowerMode`, `DisplayControl` on Android 14+, `requestDisplayPower` as a fallback),
from the Shizuku service.
- Bubble menu: **Turn screen off**, and **Screen while playing: On/Off** (automatic while a
  macro plays).
- **Volume Up twice** lights the panel again: the volume-key devices are read directly from the
  kernel, which works with the panel off.
- The bubble window keeps the phone awake meanwhile; a watchdog switches the panel off again
  if the phone turns it back on (rotation).
- Power button: the phone sleeps normally and screen-off mode ends quietly; Android brings the
  panel back on wake. Hiding the controls or the service stopping also restores the panel.
Files: `server/DisplayPower.kt`, `server/ScreenOff.kt`, `overlay/OverlayService.kt`.

## Next

### LM-40 · Record into the timeline: Next
"Record here" in the editor: go to the game, record a take, and have it inserted at the playhead
of the macro being edited, instead of recording a separate macro and inserting it.

### LM-41 · Trim and split: Next
Cut a long drag in two at the playhead; delete everything before/after the playhead; select
several gestures and move them together.

### LM-42 · Edit a drag's path: Next
Move single points of a recorded path, or its start and end, instead of moving the whole gesture.

### LM-43 · Pause playback: Next
❚❚ on the bubble during playback, holding fingers in place until resumed.

### LM-44 · Thumbnails in the lists: Next
Show each macro's screenshot in the main list and in the bubble's menu.

### LM-45 · Replace the screenshot: Next
Take a fresh screenshot of the game for an existing macro (for example from the bubble's menu).
