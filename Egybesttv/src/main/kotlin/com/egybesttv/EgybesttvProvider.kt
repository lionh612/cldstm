package com.egybesttv

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.loadExtractor
import com.lagradost.cloudstream3.utils.newExtractorLink
import java.net.URLEncoder

// TODO: لم تُكتشف مضيفات embed في العينة؛ تتبّع سلسلة المشاهدة يدويًا.
// TODO: الفحص احتاج/استخدم تسجيل دخول؛ الإضافة مصممة تشتغل من غيره حيثما أمكن، وفي sessionCookie اختياري تحت لو المحتوى مقفول على الحساب. ده مش تجاوز محتوى مدفوع: الكوكي من حسابك إنت بس، وبينتهي حسب الموقع.

class EgybesttvProvider : MainAPI() {
    override var mainUrl = "https://egybesttv.net"
    override var name = "abdo_egybesttv"
    override val hasMainPage = true
    override var lang = "ar"
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries, TvType.Anime)

    override val mainPage = mainPageOf(
        mainUrl + "/movies" to "أحدث الأفلام",
        mainUrl + "/series" to "أحدث الحلقات",
        mainUrl + "/category/anime" to "أحدث الكرتون",
        mainUrl + "/trends" to "التريند",
        mainUrl + "/category/movies" to "افلام",
        mainUrl + "/category/movies/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d8%ac%d9%86%d8%a8%d9%8a%d8%a9" to "افلام اجنبية",
        mainUrl + "/category/movies/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d8%ac%d9%86%d8%a8%d9%8a%d8%a9-2025" to "افلام اجنبية 2025",
        mainUrl + "/category/movies/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d8%ac%d9%86%d8%a8%d9%8a%d8%a9-2026" to "افلام اجنبية 2026",
        mainUrl + "/category/movies/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d8%b3%d9%8a%d9%88%d9%8a" to "افلام اسيوي",
        mainUrl + "/category/movies/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%aa%d8%b1%d9%83%d9%8a%d8%a9" to "افلام تركية",
        mainUrl + "/category/movies/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%b9%d8%b1%d8%a8%d9%8a" to "افلام عربي",
        mainUrl + "/category/movies/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d9%87%d9%86%d8%af%d9%8a%d8%a9" to "افلام هندية"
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

    // TODO (اختياري): الفحص احتاج تسجيل دخول. الإضافة بتشتغل من غير كوكي
    // حيثما أمكن؛ لو المحتوى مقفول على حسابك، الصق كوكي جلستك إنت هنا
    // (من متصفحك بعد الدخول) — بينتهي حسب الموقع ولازم يتجدد، وما تشاركهوش.
    // مفيش تسجيل دخول تلقائي ومفيش تجاوز محتوى مدفوع.
    private val sessionCookie: String = ""

    private fun authHeaders(): Map<String, String> =
        if (sessionCookie.isBlank()) emptyMap() else mapOf("Cookie" to sessionCookie)


    // Site <title> from inspection: a card whose title IS the site title is
    // the homepage/logo card, never a real title (egybesttv repeated it first
    // in every section).
    private val siteTitle = "ايجي بست - EgyBest | مشاهدة افلام و مسلسلات و انمي مترجم"

    private fun normTitle(t: String): String =
        t.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").replace(Regex("\\s+"), " ").trim()

    private fun isSiteTitleCard(title: String): Boolean {
        val t = normTitle(title)
        if (t.isEmpty()) return true
        if (t == "home" || t == "homepage" || t == "الرئيسية" || t == "الصفحة الرئيسية") return true
        val s = normTitle(siteTitle)
        if (s.isEmpty()) return false
        if (t == s) return true
        // Site titles look like "Name | tagline...": card alt often carries the
        // whole thing or just the name part.
        val namePart = normTitle(siteTitle.substringBefore("|").substringBefore("-").substringBefore("–"))
        if (namePart.length >= 3 && (t == namePart || t.startsWith(s))) return true
        return false
    }

    private data class Card(val title: String, val url: String, val poster: String?)

    // Real poster attrs beat lazy placeholders (egybesttv: src=src-default
    // placeholder, data-img=<real poster>); logo/placeholder images skipped.
    private fun isPlaceholderPoster(url: String?): Boolean {
        if (url.isNullOrBlank()) return true
        val u = url.lowercase()
        if (u.startsWith("data:")) return true
        return listOf("logo", "favicon", "placeholder", "no-image", "noimage",
            "no_image", "default", "blank", "spacer", "transparent", "1x1",
            "loading", "lazy-load", "avatar", "film-strip", "filmstrip")
            .any { u.contains(it) }
    }

    private fun pickPoster(block: String): String? {
        val attrs = listOf("data-img", "data-src", "data-lazy-src", "data-echo",
            "data-original", "data-image", "data-lazy", "data-bg",
            "data-srcset", "srcset", "src")
        for (attr in attrs) {
            for (m in Regex(attr + "=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).findAll(block)) {
                var v = m.groupValues[1].trim().replace("&amp;", "&")
                if (attr.endsWith("srcset"))
                    v = v.split(",").lastOrNull()?.trim()?.substringBefore(" ") ?: continue
                if (!isPlaceholderPoster(v)) return abs(v)
            }
        }
        val bg = Regex("background-image\\s*:\\s*url\\([\"']?([^\"')]+)", RegexOption.IGNORE_CASE)
            .find(block)?.groupValues?.get(1)?.trim()?.replace("&amp;", "&")
        if (bg != null && !isPlaceholderPoster(bg)) return abs(bg)
        return null
    }

    private fun parseCards(html: String): List<Card> {
        val out = mutableListOf<Card>()
        val seen = mutableSetOf<String>()
        val re = Regex(
            "<a[^>]+href=[\"']([^\"']+)[\"'][^>]*>(.*?)</a>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        for (m in re.findAll(html)) {
            val block = m.value
            val rawHref = m.groupValues[1].trim()
            if (rawHref.startsWith("#") || rawHref.startsWith("javascript")) continue
            val href = abs(rawHref)
            // Exclude homepage/logo card and category/nav links.
            val path = href.removePrefix(mainUrl).substringBefore("?").substringBefore("#")
            if (path.length <= 1) continue
            if (Regex("(^|/)(category|categories|cat|channel|tag|genre|section|main|home|login|register|search|page)(/|$)",
                    RegexOption.IGNORE_CASE).containsMatchIn(path)) continue
            if (!block.contains("<img", true) && !block.contains("background-image", true)) continue
            val poster = pickPoster(block)
            // No real poster + logo/placeholder/default image = logo/home card.
            if (poster == null && Regex("logo|favicon|placeholder|no-image|default|avatar",
                    RegexOption.IGNORE_CASE).containsMatchIn(block)) continue
            if (!seen.add(href)) continue
            val title = Regex("alt=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
                .find(block)?.groupValues?.get(1)
                ?: Regex("<h[1-6][^>]*>(.*?)</h[1-6]>",
                    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                    .find(block)?.groupValues?.get(1)?.replace(Regex("<[^>]+>"), " ")
                ?: Regex("title=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
                    .find(block)?.groupValues?.get(1)
                ?: continue
            val cleanTitle = title.replace(Regex("\\s+"), " ").trim()
            if (cleanTitle.length < 2 || cleanTitle.contains("+18")) continue
            if (isSiteTitleCard(cleanTitle)) continue
            out.add(Card(cleanTitle, href, poster))
        }
        return out
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val url = if (page <= 1) request.data else request.data.trimEnd('/') + "/page/" + page + "/"
        val html = app.get(url, referer = enc(mainUrl), headers = authHeaders()).text
        val items = parseCards(html).map {
            newMovieSearchResponse(it.title, it.url, TvType.Movie) { posterUrl = it.poster }
        }
        return newHomePageResponse(request.name, items, hasNext = items.isNotEmpty())
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val q = URLEncoder.encode(query, "UTF-8")
        val url = mainUrl + "/search/%s/".replace("%s", q)
        val html = app.get(url, referer = enc(mainUrl), headers = authHeaders()).text
        return parseCards(html).map {
            newMovieSearchResponse(it.title, it.url, TvType.Movie) { posterUrl = it.poster }
        }
    }

    override suspend fun load(url: String): LoadResponse {
        val html = app.get(url, referer = enc(mainUrl), headers = authHeaders()).text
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
        val debug = StringBuilder("template=base64-watch")
        
        try {
            val page = app.get(data, referer = enc(mainUrl), headers = authHeaders()).text
            val embeds = mutableListOf<String>()
            Regex("<iframe[^>]+(?:src|data-src)=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
                .findAll(page).forEach { embeds.add(abs(it.groupValues[1])) }
            Regex("data-(?:src|embed|url)=[\"'](https?://[^\"']+)[\"']", RegexOption.IGNORE_CASE)
                .findAll(page).forEach { embeds.add(it.groupValues[1]) }

            // direct streams on page itself
            collectStreams(unpackPacked(page), data, "Direct", found)

            // سلسلة القالب المتعرف عليه (متدربة على 30 موقع معروف)

            // قالب base64: onclick loadIframe(.../watch/?url=<base64 embed>)
            Regex("watch/\\?url=([A-Za-z0-9+/=%_-]+)").findAll(page).forEach { m ->
                try {
                    val raw = java.net.URLDecoder.decode(m.groupValues[1], "UTF-8")
                    val decoded = String(android.util.Base64.decode(raw, android.util.Base64.DEFAULT))
                    if (decoded.startsWith("http")) embeds.add(decoded)
                } catch (e: Exception) { /* not base64 */ }
            }
            Regex("onclick=[\"'][^\"']*loadIframe[^\"']*[\"'](https?://[^\"']+)[\"']")
                .findAll(page).forEach { embeds.add(it.groupValues[1]) }
            debug.append(" base64Embeds=").append(embeds.size)

            debug.append(" embeds=").append(embeds.distinct().size)
            debug.append(" hosts=").append(embeds.distinct().map { hostOf(it) }.distinct().joinToString(","))

            // مكتبة مضيفات: اكشط الـembed بنفسك قبل loadExtractor.
            // قاعدة صارمة (درس 3003): صفحة embed/watch نفسها لا تُسلَّم أبدًا
            // كرابط VIDEO — بس روابط m3u8/mp4 حقيقية أو ناتج loadExtractor.
            val siteHost = try { java.net.URL(mainUrl).host } catch (e: Exception) { "" }
            for (embed in embeds.distinct().take(12)) {
                val embedHost = try { java.net.URL(embed).host } catch (e: Exception) { "" }
                if (embedHost.contains("youtube") || embedHost == "youtu.be") continue
                try {
                    val before = found.size
                    // vidara: POST /api/stream {filecode} -> m3u8 (من arabseed)
                    if (embedHost.contains("vidara")) {
                        val code = embed.trimEnd('/').substringAfterLast('/')
                        val resp = app.post("https://" + embedHost + "/api/stream",
                            data = mapOf("filecode" to code), referer = enc(embed)).text
                        collectStreams(resp.replace("\\/", "/"), embed, "vidara", found)
                    }
                    if (found.size == before) {
                        val eh = app.get(embed, referer = enc(data)).text
                        // ok.ru/doodstream/streamtape/vk: loadExtractor أضمن؛
                        // الباقي (uqload/mixdrop/voe/vidspeeds/earnvids...) packed JS
                        collectStreams(unpackPacked(eh), embed, hostOf(embed), found)
                        // streamtape: رابط get_video مركّب في JS
                        Regex("get_video\\?id=([A-Za-z0-9_-]+)&expires=([0-9]+)&ip=([A-Za-z0-9_.]+)&token=([A-Za-z0-9_-]+)")
                            .find(eh)?.let { m ->
                                val u = "https://" + embedHost + "/get_video?id=" + m.groupValues[1] +
                                    "&expires=" + m.groupValues[2] + "&ip=" + m.groupValues[3] +
                                    "&token=" + m.groupValues[4] + "&stream=1"
                                if (found.none { it.first == u }) found.add(Triple(u, 0, "streamtape"))
                            }
                    }
                    if (found.size == before && embedHost != siteHost) {
                        loadExtractor(embed, enc(data), subtitleCallback) { link ->
                            // تجاهل أي ناتج هو صفحة embed نفسها (3003)
                            if (link.url.contains(".m3u8") || link.url.contains(".mp4") ||
                                link.type == ExtractorLinkType.M3U8) {
                                found.add(Triple(link.url, link.quality, hostOf(embed)))
                            }
                        }
                    }
                    if (found.size == before) debug.append(" noStream:").append(hostOf(embed))
                } catch (e: Exception) { debug.append(" embedFail:").append(hostOf(embed)) }
            }
        } catch (e: Exception) { debug.append(" loadLinks=").append(e.javaClass.simpleName) }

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
            // DEBUG only when zero playable links: names template, servers
            // tried, hosts and failure step so the next fix is diagnosed.
            callback(newExtractorLink(name,
                "DEBUG no-links " + debug.toString() + " data=" + data,
                data, ExtractorLinkType.VIDEO) {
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
