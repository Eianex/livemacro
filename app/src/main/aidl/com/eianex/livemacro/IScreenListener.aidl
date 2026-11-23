package com.eianex.livemacro;

oneway interface IScreenListener {
    // The panel is lit again; reason is "volume" when Volume Up was pressed twice.
    void onScreenOn(String reason);
}
