package com.vid

import com.lagradost.cloudstream3.plugins.CloudstreamPlugin
import com.lagradost.cloudstream3.plugins.Plugin
import android.content.Context

@CloudstreamPlugin
class VidPlugin : Plugin() {
    override fun load(context: Context) {
        registerMainAPI(VidProvider())
    }
}
