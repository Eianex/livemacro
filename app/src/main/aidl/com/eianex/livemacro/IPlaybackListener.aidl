package com.eianex.livemacro;

oneway interface IPlaybackListener {
    void onStarted();
    void onLoop(int index);
    void onFinished(boolean completed, String error);
}
