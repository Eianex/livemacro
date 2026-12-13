package com.eianex.livemacro;

import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import com.eianex.livemacro.IPlaybackListener;
import com.eianex.livemacro.IScreenListener;
import com.eianex.livemacro.ITouchListener;

// Runs inside the Shizuku user service process (shell privileges).
interface IInputService {
    // Reserved by Shizuku: called when the service is being unbound for good.
    void destroy() = 16777114;

    // Finds the touchscreen and checks it can be read. Keys: ok, name, path, rangeX, rangeY, error.
    Bundle probe() = 1;

    // Grants "display over other apps" and notifications to our own package.
    void grantPermissions(String packageName) = 2;

    // Touches that start inside this rectangle (natural-orientation fractions 0..1)
    // belong to the floating controls and are not recorded.
    void setExcludeRect(float left, float top, float right, float bottom) = 3;

    void startRecording() = 4;

    // Writes the macro to `output`. Keys: gestures, frames, durationUs.
    Bundle stopRecording(in ParcelFileDescriptor output) = 5;

    void cancelRecording() = 6;

    // width/height/rotation describe the display right now, so the macro can be
    // mapped onto the current orientation. loops <= 0 means repeat until stopped.
    void startPlayback(in ParcelFileDescriptor input, int width, int height, int rotation,
            float speed, int loops, IPlaybackListener listener) = 7;

    void stopPlayback() = 8;

    // Streams live touch positions (natural-orientation fractions) for the test screen.
    void startMonitor(ITouchListener listener) = 9;

    void stopMonitor() = 10;

    // Pause cuts the time until resume out of the recording.
    void pauseRecording() = 11;

    void resumeRecording() = 12;

    // Writes a PNG screenshot of the current screen to `output`.
    void captureScreen(in ParcelFileDescriptor output) = 13;

    // Screen-off mode: the display panel goes dark while the phone stays awake and apps keep
    // running. Volume Up twice lights it again and calls the listener. Returns whether the
    // volume keys can be watched on this phone. Turning off throws if the phone can't do it.
    boolean setScreenOff(boolean off, IScreenListener listener) = 14;

    // Leaves screen-off mode without touching the panel: the phone went to sleep normally
    // (power button) and Android itself turns the panel on again when it wakes.
    void forgetScreenOff() = 15;

    // While recording is paused: removes the last recorded gesture. A drag or multi-finger
    // gesture is also performed backwards (end to start, same timing) so its effect on screen is
    // undone; a tap is not repeated. width/height/rotation describe the display right now.
    // Keys: kind ("none", "tap", "drag", "multi"), remaining (gestures left), durationMs, and the
    // reversed gesture's samples as parallel arrays: t (ms), id, x, y (natural fractions).
    Bundle undoLastGesture(int width, int height, int rotation) = 16;

    // Gestures recorded so far in the current recording.
    int recordedGestures() = 17;

    // Freezes playback where it is (fingers being held lift) until resumePlayback, which
    // presses them down again and carries on with the rest of the macro.
    void pausePlayback() = 18;

    void resumePlayback() = 19;
}
