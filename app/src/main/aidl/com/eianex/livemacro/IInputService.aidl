package com.eianex.livemacro;

import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import com.eianex.livemacro.IPlaybackListener;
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
}
