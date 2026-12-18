package com.tuktukcinema

import com.lagradost.cloudstream3.plugins.CloudstreamPlugin
import com.lagradost.cloudstream3.plugins.Plugin
import android.content.Context

@CloudstreamPlugin
class TuktukcinemaPlugin : Plugin() {
    override fun load(context: Context) {
        registerMainAPI(TuktukcinemaProvider())
    }
}
