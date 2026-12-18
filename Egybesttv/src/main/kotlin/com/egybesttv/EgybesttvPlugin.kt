package com.egybesttv

import com.lagradost.cloudstream3.plugins.CloudstreamPlugin
import com.lagradost.cloudstream3.plugins.Plugin
import android.content.Context

@CloudstreamPlugin
class EgybesttvPlugin : Plugin() {
    override fun load(context: Context) {
        registerMainAPI(EgybesttvProvider())
    }
}
