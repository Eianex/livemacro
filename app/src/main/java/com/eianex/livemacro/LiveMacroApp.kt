package com.eianex.livemacro

import android.app.Application
import com.google.android.material.color.DynamicColors

class LiveMacroApp : Application() {
    override fun onCreate() {
        super.onCreate()
        DynamicColors.applyToActivitiesIfAvailable(this)
        Prefs.init(this)
        MacroStore.init(this)
        Backend.init(this)
    }
}
