package com.tuktukcinema

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.loadExtractor
import com.lagradost.cloudstream3.utils.newExtractorLink
import java.net.URLEncoder

// TODO: لم تُكتشف مضيفات embed في العينة؛ تتبّع سلسلة المشاهدة يدويًا.

class TuktukcinemaProvider : MainAPI() {
    override var mainUrl = "https://tuktukcinema.top"
    override var name = "abdo_tuktukcinema"
    override val hasMainPage = true
    override var lang = "ar"
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries, TvType.Anime)

    override val mainPage = mainPageOf(
        mainUrl + "/recent" to "المضاف حديثًا",
        mainUrl + "/category/movies-2" to "أفلام",
        mainUrl + "/sercat/مسلسلات-اجنبي" to "مسلسلات أجنبي",
        mainUrl + "/sercat/مسلسلات-تركي" to "مسلسلات تركية",
        mainUrl + "/sercat/مسلسلات-أسيوي" to "مسلسلات أسيوي",
        mainUrl + "/sercat/قائمة-الانمي" to "أنميات",
        mainUrl + "/category/series-1" to "أخر الحلقات المضافة",
        mainUrl + "/channel/full-series-1" to "مسلسلات كاملة",
        mainUrl + "/channel/series-netflix-2" to "مسلسلات نتفلكس",
        mainUrl + "/most-viewed" to "الأكثر مشاهدة",
        mainUrl + "/channel/film-netflix-1" to "أفلام نتفلكس",
        mainUrl + "/popular-movies" to "يعرض في السينما"
    )

    private fun enc(url: String): String =
        url.replace(" ", "%20").map { c ->
            if (c.code > 127) URLEncoder.encode(c.toString(), "UTF-8") else c.toString()
        }.joinToString("")

    private fun abs(href: String): String = when {
        href.startsWith("http") -> href
        href.startsWith("//") -> "https:" + href
        href.startsWith("/") -> mainUrl + href
        else -> mainUrl + "/" + href
    }


    private data class Card(val title: String, val url: String, val poster: String?)

    private fun parseCards(html: String): List<Card> {
        val out = mutableListOf<Card>()
        val seen = mutableSetOf<String>()
        val re = Regex(
            "<a[^>]+href=[\"']([^\"']+)[\"'][^>]*>(?:(?!</a>).)*?<img[^>]+>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        for (m in re.findAll(html)) {
            val block = m.value
            val href = abs(m.groupValues[1])
            if (!seen.add(href)) continue
            val poster = Regex("data-src=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
                .find(block)?.groupValues?.get(1)
                ?: Regex("src=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(block)?.groupValues?.get(1)
            val title = Regex("alt=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
                .find(block)?.groupValues?.get(1)
                ?: Regex("title=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(block)?.groupValues?.get(1)
                ?: continue
            if (title.contains("+18")) continue
            out.add(Card(title.trim(), href, poster?.let { abs(it) }))
        }
        return out
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val url = if (page <= 1) request.data else request.data.trimEnd('/') + "/page/" + page + "/"
        val html = app.get(url, referer = enc(mainUrl)).text
        val items = parseCards(html).map {
            newMovieSearchResponse(it.title, it.url, TvType.Movie) { posterUrl = it.poster }
        }
        return newHomePageResponse(request.name, items, hasNext = items.isNotEmpty())
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val q = URLEncoder.encode(query, "UTF-8")
        val url = mainUrl + "/?s=%s".replace("%s", q)
        val html = app.get(url, referer = enc(mainUrl)).text
        return parseCards(html).map {
            newMovieSearchResponse(it.title, it.url, TvType.Movie) { posterUrl = it.poster }
        }
    }

    override suspend fun load(url: String): LoadResponse {
        val html = app.get(url, referer = enc(mainUrl)).text
        val title = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.get(1)?.replace(Regex("<[^>]+>"), "")?.trim() ?: name
        val poster = Regex("property=[\"']og:image[\"'][^>]+content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)?.let { abs(it) }
        val episodes = Regex("href=[\"']([^\"']*(?:episode|حلقة)[^\"']*)[\"']", RegexOption.IGNORE_CASE)
            .findAll(html).map { abs(it.groupValues[1]) }.distinct().toList()
        return if (episodes.size >= 2) {
            newTvSeriesLoadResponse(title, url, TvType.TvSeries,
                episodes.mapIndexed { i, ep -> newEpisode(ep) { this.episode = i + 1 } }) {
                posterUrl = poster
            }
        } else {
            newMovieLoadResponse(title, url, TvType.Movie, url) { posterUrl = poster }
        }
    }

    private fun unpackPacked(html: String): String {
        // Dean Edwards packer unpack by index parsing
        val marker = html.indexOf(".split('|')")
        if (marker < 0) return html
        val head = html.substring(0, marker)
        val argsRe = Regex("',([0-9]+),([0-9]+),'$")
        val m = argsRe.find(head) ?: return html
        val radix = m.groupValues[1].toIntOrNull() ?: return html
        val count = m.groupValues[2].toIntOrNull() ?: return html
        val start = head.lastIndexOf("}('")
        if (start < 0) return html
        var payload = head.substring(start + 3, m.range.first)
        val dictStart = html.indexOf("'", marker)
        val dictEnd = html.indexOf("'", dictStart + 1)
        if (dictStart < 0 || dictEnd < 0) return html
        val dict = html.substring(dictStart + 1, dictEnd).split("|")
        fun decode(word: String): String {
            val idx = try { word.toInt(radix) } catch (e: Exception) { return word }
            return if (idx in dict.indices && dict[idx].isNotEmpty()) dict[idx] else word
        }
        payload = Regex("\\b[0-9a-zA-Z]+\\b").replace(payload) { decode(it.value) }
        return html + "\n" + payload
    }

    private fun qualityOf(url: String, text: String): Int {
        val m = Regex("(360|480|720|1080|2160)p?").find(url + " " + text)
        return m?.groupValues?.get(1)?.toIntOrNull() ?: 0
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val found = mutableListOf<Triple<String, Int, String>>() // url, quality, server
        try {
            val page = app.get(data, referer = enc(mainUrl)).text
            val embeds = mutableListOf<String>()
            Regex("<iframe[^>]+(?:src|data-src)=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
                .findAll(page).forEach { embeds.add(abs(it.groupValues[1])) }
            Regex("data-(?:src|embed|url)=[\"'](https?://[^\"']+)[\"']", RegexOption.IGNORE_CASE)
                .findAll(page).forEach { embeds.add(it.groupValues[1]) }

            // direct streams on page itself
            collectStreams(unpackPacked(page), data, "Direct", found)

            // scrape embeds ourselves before loadExtractor
            for (embed in embeds.distinct().take(10)) {
                try {
                    val eh = app.get(embed, referer = enc(data)).text
                    val before = found.size
                    collectStreams(unpackPacked(eh), embed, hostOf(embed), found)
                    if (found.size == before) {
                        loadExtractor(embed, enc(data), subtitleCallback) { link ->
                            val q = link.quality
                            found.add(Triple(link.url, q, hostOf(embed)))
                        }
                    }
                } catch (e: Exception) { /* next server */ }
            }
        } catch (e: Exception) { /* fall through to DEBUG */ }

        // Global quality filter: 360, 480, 720 only + one labeled fallback
        val bucket = { q: Int -> when {
            q in 1..420 -> 360; q in 421..600 -> 480; q in 601..760 -> 720; else -> 0
        } }
        val chosen = mutableListOf<Triple<String, Int, String>>()
        for (target in listOf(360, 480, 720)) {
            found.filter { bucket(it.second) == target }
                .distinctBy { it.third }.forEach { chosen.add(it) }
        }
        if (chosen.isEmpty() && found.isNotEmpty()) {
            val lowest = found.filter { it.second > 0 }.minByOrNull { it.second } ?: found.first()
            emit(callback, lowest, " (fallback)")
            return true
        }
        chosen.sortedBy { bucket(it.second) }.forEach { emit(callback, it, "") }
        if (chosen.isEmpty()) {
            // DEBUG only when zero playable links
            callback(newExtractorLink(name, "DEBUG no-links data=" + data, data, ExtractorLinkType.VIDEO) {
                this.quality = Qualities.Unknown.value
            })
        }
        return true
    }

    private fun collectStreams(html: String, referer: String, server: String,
                               found: MutableList<Triple<String, Int, String>>) {
        Regex("https?://[^\"'\\s<>]+\\.(?:m3u8|mp4)(?:\\?[^\"'\\s<>]*)?")
            .findAll(html).forEach { m ->
                val u = m.value.replace("\\/", "/")
                if (found.none { it.first == u }) found.add(Triple(u, qualityOf(u, html), server))
            }
    }

    private fun hostOf(url: String): String =
        try { java.net.URL(url).host.substringBefore(".") } catch (e: Exception) { "Server" }

    private suspend fun emit(callback: (ExtractorLink) -> Unit,
                             item: Triple<String, Int, String>, suffix: String) {
        val q = if (item.second > 0) item.second else Qualities.Unknown.value
        callback(newExtractorLink(
            name, name + " - " + item.third + " (" + q + "p)" + suffix, item.first,
            if (item.first.contains(".m3u8")) ExtractorLinkType.M3U8 else ExtractorLinkType.VIDEO
        ) {
            this.referer = enc(mainUrl)
            this.quality = q
        })
    }
}
