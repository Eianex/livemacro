package com.eianex.livemacro;

oneway interface ITouchListener {
    void onFrame(in int[] ids, in float[] xs, in float[] ys);
}
