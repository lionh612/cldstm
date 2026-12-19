package com.ayjydyd

import com.lagradost.cloudstream3.plugins.CloudstreamPlugin
import com.lagradost.cloudstream3.plugins.Plugin
import android.content.Context

@CloudstreamPlugin
class AyjydydPlugin : Plugin() {
    override fun load(context: Context) {
        registerMainAPI(AyjydydProvider())
    }
}
