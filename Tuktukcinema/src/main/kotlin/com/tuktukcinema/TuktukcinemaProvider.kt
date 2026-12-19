package com.tuktukcinema

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.USER_AGENT
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.mainPageOf
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import com.lagradost.cloudstream3.newTvSeriesSearchResponse
import com.lagradost.cloudstream3.network.CloudflareKiller
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.loadExtractor
import com.lagradost.cloudstream3.utils.newExtractorLink
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.select.Elements
import java.net.URL
import java.net.URLEncoder

// TODO: لم تُكتشف مضيفات embed في العينة؛ تتبّع سلسلة المشاهدة يدويًا.

// قالب WP REST + Cloudflare (منقول من tuktukcinemas_abdo اليدوية المجرّبة):
// التصفح/البحث/التفاصيل/تجميع الحلقات من WP REST API (مش محجوب)، وصفحة
// المشاهدة عبر CloudflareKiller، وفك تشفير server--item[data-link]، وكشط
// الـembed (packed JS) قبل loadExtractor، وفحص الروابط قبل التسليم،
// وجودات 360/480/720 بالترتيب. صفحة حلقة عمرها ما تبقى Movie.
class TuktukcinemaProvider : MainAPI() {
    override var mainUrl = "https://tuktukcinema.top"
    override var name = "abdo_tuktukcinema"
    override var lang = "ar"
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries, TvType.Anime)
    override val hasMainPage = true
    override val hasDownloadSupport = true

    private val interceptor = CloudflareKiller()
    private val mapper = ObjectMapper()
    private val sectionQueryCache = mutableMapOf<String, String?>()

    override val mainPage = mainPageOf(
        "3,5,6,7,8,1521566,221258,221316,225978,283152,221271,238759" to "المضاف حديثًا",
        "3" to "أفلام أجنبي",
        "5" to "أفلام هندي",
        "6" to "أفلام أسيوي",
        "7" to "أفلام تركي",
        "1521566" to "أفلام مدبلجة",
        "8" to "أفلام أنمي",
        "221258" to "حلقات أجنبي",
        "221316" to "حلقات تركي",
        "225978" to "حلقات أسيوي",
        "283152" to "حلقات هندي",
        "221271" to "أنمي مترجم",
        "238759" to "برامج تلفزيونية",
        "1558902" to "مسلسلات قصيرة"
    )

    // ---------------------------------------------------------------- REST

    private suspend fun restJson(path: String): JsonNode? {
        val response = runCatching {
            app.get(mainUrl + "/wp-json/wp/v2/" + path,
                headers = mapOf("User-Agent" to USER_AGENT, "Accept" to "application/json"),
                referer = enc(mainUrl + "/"))
        }.getOrNull() ?: return null
        if (response.code !in 200..299) return null
        return runCatching { mapper.readTree(response.text) }.getOrNull()
    }

    private suspend fun restPosts(query: String): List<JsonNode> {
        val root: JsonNode = restJson("posts?" + query + "&_fields=" + POST_FIELDS)
            ?: return emptyList()
        if (!root.isArray) return emptyList()
        val posts = mutableListOf<JsonNode>()
        for (node: JsonNode in root) posts.add(node)
        return posts
    }

    private suspend fun restPost(id: Int): JsonNode? {
        val node: JsonNode = restJson("posts/" + id + "?_fields=" + POST_FIELDS) ?: return null
        return node.takeIf { it.has("id") }
    }

    /** Section data is either category ids ("3,5") or an HTML section path
     *  ("/category/movies-2", "/sercat/<slug>"): resolve the slug to a
     *  taxonomy term id over REST, cached; null = latest posts. */
    private suspend fun sectionQuery(data: String): String? {
        if (Regex("^[0-9,]+$").matches(data)) return "categories=" + data
        if (sectionQueryCache.containsKey(data)) return sectionQueryCache[data]
        var resolved: String? = null
        val parts = data.trim('/').split("/").filter { it.isNotEmpty() }
        val slug = parts.lastOrNull() ?: ""
        val tax = parts.firstOrNull() ?: ""
        if (slug.isNotEmpty()) {
            val encSlug = URLEncoder.encode(slug, "UTF-8")
            val tries = mutableListOf<Pair<String, String>>()
            if (tax.isNotEmpty() && tax != "category" && tax != "categories")
                tries.add(tax to tax)
            tries.add("categories" to "categories")
            for ((endpoint, param) in tries) {
                val terms = restJson(endpoint + "?slug=" + encSlug + "&_fields=id")
                val id = if (terms != null && terms.isArray && terms.size() > 0)
                    terms.get(0).path("id").asInt(0) else 0
                if (id > 0) { resolved = param + "=" + id; break }
            }
        }
        sectionQueryCache[data] = resolved
        return resolved
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val filter = sectionQuery(request.data)
        val posts = restPosts("per_page=30&page=" + page.coerceAtLeast(1) +
            (if (filter != null) "&" + filter else "") + "&orderby=date&order=desc")
        val home = posts.mapNotNull { it.toSearchResponse() }.distinctBy { it.url }
        return newHomePageResponse(request.name, home, hasNext = posts.size >= 30)
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        return restPosts("per_page=30&search=" + encoded)
            .mapNotNull { it.toSearchResponse() }
            .distinctBy { it.url }
    }

    // -------------------------------------------------------------- detail

    override suspend fun load(url: String): LoadResponse? {
        val post: JsonNode = resolvePost(url) ?: return null
        val id: Int = post.path("id").asInt(0)
        val rawTitle: String = htmlText(post.path("title").path("rendered").asText(""))
        if (id <= 0 || rawTitle.isBlank()) return null
        val link: String = post.path("link").asText(mainUrl + "/?p=" + id)
        val poster: String? = posterOf(post)
        val plot: String? = htmlText(post.path("content").path("rendered").asText(""))
            .takeIf { it.isNotBlank() }
        val year: Int? = YEAR_REGEX.find(rawTitle)?.value?.toIntOrNull()
        val type: TvType = typeOf(post.intList("categories"), rawTitle, link)
        val loadUrl = link + "#tt-" + id

        if (type == TvType.Movie) {
            return newMovieLoadResponse(cleanTitle(rawTitle), loadUrl, TvType.Movie, id.toString()) {
                this.posterUrl = poster
                this.year = year
                this.plot = plot
            }
        }

        // Episodes of one series share the first tag (verified live on
        // tuktukcinema). Some seasons have no tags: then search the series
        // title and keep only exact series-title matches (no foreign eps).
        val episodes = mutableListOf<Episode>()
        val seenIds = mutableSetOf<Int>()
        val tagId: Int = post.intList("tags").firstOrNull() ?: 0
        if (tagId > 0) {
            var page = 1
            while (page <= 10) {
                val batch = restPosts("per_page=100&page=" + page + "&tags=" + tagId +
                    "&orderby=date&order=asc")
                if (batch.isEmpty()) break
                for (ep: JsonNode in batch) {
                    if (!isEpisode(ep)) continue
                    if (seenIds.add(ep.path("id").asInt(0)))
                        episodes += ep.toEpisode() ?: continue
                }
                if (batch.size < 100) break
                page++
            }
        }
        if (episodes.size < 2) {
            val series = seriesTitle(rawTitle)
            val found = restPosts("per_page=100&search=" +
                URLEncoder.encode(series, "UTF-8") + "&orderby=date&order=asc")
            for (ep: JsonNode in found) {
                if (!isEpisode(ep)) continue
                val epTitle = htmlText(ep.path("title").path("rendered").asText(""))
                if (norm(seriesTitle(epTitle)) != norm(series)) continue
                if (seenIds.add(ep.path("id").asInt(0)))
                    episodes += ep.toEpisode() ?: continue
            }
        }
        val episodeList: List<Episode> = episodes
            .distinctBy { it.season to it.episode }
            .sortedWith(compareBy({ it.season ?: 1 }, { it.episode ?: 0 }))
            .ifEmpty {
                listOf(newEpisode(id.toString()) {
                    this.name = "الحلقة " + (episodeOf(rawTitle, link) ?: 1)
                    this.season = seasonOf(rawTitle, link)
                    this.episode = episodeOf(rawTitle, link) ?: 1
                    this.posterUrl = poster
                })
            }

        return newTvSeriesLoadResponse(seriesTitle(rawTitle), loadUrl, type, episodeList) {
            this.posterUrl = poster
            this.year = year
            this.plot = plot
        }
    }

    /** Accept our "#tt-<id>" urls, plain ?p=<id>, numeric ids, or slug urls. */
    private suspend fun resolvePost(url: String): JsonNode? {
        val id: Int? = Regex("#tt-([0-9]+)").find(url)?.groupValues?.get(1)?.toIntOrNull()
            ?: Regex("[?&]p=([0-9]+)").find(url)?.groupValues?.get(1)?.toIntOrNull()
            ?: url.trim().toIntOrNull()
        if (id != null) return restPost(id)
        val slug: String = url.substringBefore('#').trimEnd('/')
            .substringAfterLast('/').substringBefore('?')
        if (slug.isBlank()) return null
        val bySlug = restPosts("per_page=1&slug=" + URLEncoder.encode(slug, "UTF-8"))
        if (bySlug.isNotEmpty()) return bySlug.first()
        val words = slug.replace('-', ' ')
        val found = restPosts("per_page=20&search=" + URLEncoder.encode(words, "UTF-8"))
        return found.firstOrNull {
            it.path("link").asText("").trimEnd('/').endsWith("/" + slug)
        } ?: found.firstOrNull()
    }

    // ------------------------------------------------------------ playback

    private data class Found(
        val url: String, val quality: Int, val server: String,
        val referer: String, val headers: Map<String, String> = emptyMap()
    )

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val debug = mutableListOf<String>()
        debug += "template=wp-rest-cloudflare"
        
        val found = mutableListOf<Found>()
        var watchUrl = mainUrl + "/"
        try {
            val post: JsonNode? = resolvePost(data)
            val slug: String = post?.path("slug")?.asText("") ?: ""
            val link: String = post?.path("link")?.asText("") ?: ""
            watchUrl = when {
                slug.isNotBlank() -> mainUrl + "/" + slug + "/watch/"
                link.startsWith("http") -> link.trimEnd('/') + "/watch/"
                data.startsWith("http") -> data.substringBefore('#').trimEnd('/') + "/watch/"
                else -> mainUrl + "/"
            }
            debug += "watch=" + watchUrl.substringAfter(mainUrl)

            val servers = linkedMapOf<String, String>() // embed url -> label
            for (pageUrl in listOf(watchUrl, link).filter { it.startsWith("http") }.distinct()) {
                val document: Document? = fetchWatch(pageUrl, debug)
                if (document == null) continue
                collectServers(document, servers)
                debug += "servers=" + servers.size
                if (servers.isNotEmpty()) break
            }
            if (servers.isEmpty()) debug += "noServers"

            for ((embed, label) in servers) {
                collectFromEmbed(embed, label, watchUrl, found, subtitleCallback, debug)
            }
        } catch (e: Exception) {
            debug += "EXC " + e.javaClass.simpleName + ":" + (e.message?.take(80) ?: "")
        }

        // Probe every candidate, expand HLS masters, drop dead links.
        val validated = validateFound(found, debug)
        debug += "validated=" + validated.size + "/" + found.size

        // Global quality filter: 360, 480, 720 only (in that order, one per
        // bucket per server) + one labeled fallback when nothing <=720.
        val bucket = { q: Int -> when {
            q in 1..420 -> 360; q in 421..600 -> 480; q in 601..760 -> 720; else -> 0
        } }
        val chosen = mutableListOf<Found>()
        for (target in listOf(360, 480, 720)) {
            validated.filter { bucket(it.quality) == target }
                .distinctBy { it.server }.forEach { chosen.add(it) }
        }
        if (chosen.isEmpty() && validated.isNotEmpty()) {
            val lowest = validated.filter { it.quality > 0 }
                .minByOrNull { it.quality } ?: validated.first()
            emit(callback, lowest, " (fallback)")
            return true
        }
        chosen.sortedBy { bucket(it.quality) }.forEach { emit(callback, it, "") }
        if (chosen.isEmpty()) {
            // DEBUG only on zero playable links, with per-server reasons.
            // A watch/embed page is NEVER emitted as a playable VIDEO link.
            callback(newExtractorLink(name,
                "DEBUG no-links " + debug.joinToString(" ").take(450) + " data=" + data,
                watchUrl, ExtractorLinkType.VIDEO) {
                this.quality = Qualities.Unknown.value
                this.referer = enc(mainUrl + "/")
            })
        }
        return true
    }

    private suspend fun fetchWatch(url: String, debug: MutableList<String>): Document? {
        // CloudflareKiller first (phone WebView passes the challenge), plain second.
        for (useKiller in listOf(true, false)) {
            val response = runCatching {
                if (useKiller) app.get(url, referer = enc(mainUrl + "/"), interceptor = interceptor)
                else app.get(url, referer = enc(mainUrl + "/"))
            }.getOrNull()
            if (response == null) {
                debug += "fetch" + (if (useKiller) "CF" else "") + "=null"
                continue
            }
            debug += "fetch" + (if (useKiller) "CF" else "") + "=" + response.code
            val document: Document = response.document
            val challenged = document.title().contains("Just a moment", ignoreCase = true)
            if (!challenged && response.code in 200..299) return document
        }
        return null
    }

    private fun collectServers(document: Document, servers: MutableMap<String, String>) {
        val items: Elements = document.select("li.server--item[data-link], [data-link]")
        for (item: Element in items) {
            val label: String = item.text().replace("⭐", "").trim().ifBlank { "Server" }
            decodeDataLink(item.attr("data-link"))?.let { embed ->
                if (!servers.containsKey(embed)) servers[embed] = label
            }
        }
        val downloads: Elements = document.select("a.download--item[data-down], [data-down]")
        for (item: Element in downloads) {
            val label: String = item.selectFirst("span")?.text()?.trim()
                ?.ifBlank { null } ?: item.text().trim().ifBlank { "تحميل" }
            decodeDataLink(item.attr("data-down"))?.let { embed ->
                if (!servers.containsKey(embed)) servers[embed] = label + " تحميل"
            }
        }
        val frames: Elements = document.select(
            ".player--iframe iframe[src], iframe[src], [data-src], [data-embed], [data-server]")
        for (frame: Element in frames) {
            val src: String = listOf("src", "data-src", "data-embed", "data-server")
                .map { frame.attr(it).trim() }.firstOrNull { it.startsWith("http") } ?: continue
            if (!isJunkHost(src) && !servers.containsKey(src)) servers[src] = hostLabel(src)
        }
    }

    /**
     * data-link obfuscation verified on raw watch HTML: reverse the part
     * before '&', drop the first 6 chars, base64-decode the rest.
     */
    private fun decodeDataLink(value: String): String? {
        val main: String = value.trim().substringBefore('&')
        if (main.length < 12) return null
        val reversed: String = main.reversed().drop(6)
        val decoded: String = runCatching {
            String(android.util.Base64.decode(reversed, android.util.Base64.DEFAULT),
                Charsets.UTF_8)
        }.getOrNull() ?: return null
        return decoded.trim().takeIf { it.startsWith("http") }
    }

    /** Scrape the embed ourselves first; built-in extractors only as fallback. */
    private suspend fun collectFromEmbed(
        embed: String, label: String, referer: String,
        found: MutableList<Found>,
        subtitleCallback: (SubtitleFile) -> Unit,
        debug: MutableList<String>
    ) {
        if (embed.contains(".m3u8") || embed.contains(".mp4")) {
            if (found.none { it.url == embed })
                found.add(Found(embed, qualityOf(embed), label, referer))
            return
        }
        val before = found.size
        val response = runCatching {
            app.get(embed, headers = mapOf("User-Agent" to USER_AGENT), referer = enc(referer))
        }.getOrNull()
        debug += label + "=" + (response?.code?.toString() ?: "null")
        if (response != null && response.code in 200..299) {
            val html: String = response.text
            collectStreams(unpackPacked(html), embed, label, found)
            for (m in SUBTITLE_REGEX.findAll(html.replace("\\/", "/"))) {
                runCatching { subtitleCallback(SubtitleFile("Arabic", m.value)) }
            }
            // Nested iframe inside the embed page: one level deep.
            if (found.size == before) {
                val frames: Elements = response.document.select("iframe[src]")
                for (frame: Element in frames) {
                    val src: String = frame.attr("src").trim()
                    if (src.startsWith("http") && src != embed && !isJunkHost(src)) {
                        collectFromEmbed(src, label, embed, found, subtitleCallback, debug)
                        if (found.size > before) break
                    }
                }
            }
        }
        if (found.size == before) {
            val collected = mutableListOf<ExtractorLink>()
            runCatching {
                loadExtractor(embed, enc(referer), subtitleCallback) { collected += it }
            }
            for (link: ExtractorLink in collected) {
                val lp = try { URL(link.url).path.lowercase() } catch (e: Exception) { "" }
                // Never accept an embed/watch page itself as VIDEO (3003).
                if (lp.endsWith(".m3u8") || lp.endsWith(".mp4") ||
                    link.type == ExtractorLinkType.M3U8) {
                    if (found.none { it.url == link.url }) found.add(Found(
                        link.url,
                        if (link.quality > 0) link.quality else qualityOf(link.name),
                        label, link.referer.ifBlank { embed }, link.headers))
                }
            }
            debug += label + ":ext=" + collected.size
        }
        if (found.size == before) debug += "noStream:" + label
    }

    private suspend fun validateFound(
        found: List<Found>, debug: MutableList<String>
    ): List<Found> {
        val out = mutableListOf<Found>()
        for (item in found.distinctBy { it.url }.take(16)) {
            val path = try { URL(item.url).path.lowercase() } catch (e: Exception) { "" }
            try {
                if (path.endsWith(".m3u8")) {
                    val resp = app.get(item.url, referer = enc(item.referer),
                        headers = item.headers)
                    val text = resp.text
                    if (resp.code !in 200..299 || !text.contains("#EXTM3U")) {
                        debug += "probeFail:" + item.server + ":" + resp.code
                        continue
                    }
                    val variants = mutableListOf<Found>()
                    val lines = text.lines()
                    for (i in lines.indices) {
                        val line = lines[i].trim()
                        if (!line.startsWith("#EXT-X-STREAM-INF")) continue
                        val uri = lines.drop(i + 1).firstOrNull {
                            it.isNotBlank() && !it.startsWith("#")
                        }?.trim() ?: continue
                        val height = Regex("RESOLUTION=[0-9]+x([0-9]+)").find(line)
                            ?.groupValues?.get(1)?.toIntOrNull()
                            ?: qualityOf(uri).takeIf { it > 0 } ?: continue
                        val resolved = try {
                            URL(URL(item.url), uri).toString()
                        } catch (e: Exception) { continue }
                        variants.add(item.copy(url = resolved, quality = height))
                    }
                    if (variants.isNotEmpty()) out.addAll(variants) else out.add(item)
                } else {
                    // mp4 / get_video: bounded range probe; HTML pages dropped.
                    val probeHeaders = item.headers.toMutableMap()
                    probeHeaders["Range"] = "bytes=0-2047"
                    val resp = app.get(item.url, referer = enc(item.referer),
                        headers = probeHeaders)
                    val ctype = (resp.headers["Content-Type"] ?: "").lowercase()
                    val head = resp.body.byteStream().use { input ->
                        val buf = ByteArray(2048)
                        var read = 0
                        while (read < buf.size) {
                            val n = input.read(buf, read, buf.size - read)
                            if (n < 0) break
                            read += n
                        }
                        buf.copyOf(read)
                    }
                    val isFtyp = head.size > 8 &&
                        String(head, 4, 4, Charsets.US_ASCII) == "ftyp"
                    if (resp.code in 200..299 &&
                        (isFtyp || ctype.contains("video") || ctype.contains("octet-stream"))) {
                        out.add(item)
                    } else {
                        debug += "probeFail:" + item.server + ":" + resp.code
                    }
                }
            } catch (e: Exception) {
                debug += "probeFail:" + item.server + ":" + e.javaClass.simpleName
            }
        }
        return out.distinctBy { it.url }
    }

    private fun collectStreams(html: String, referer: String, server: String,
                               found: MutableList<Found>) {
        val clean = html.replace("\\/", "/").replace("&amp;", "&")
        Regex("https?://[^\"'\\s<>]+/[^\"'\\s<>]*\\.(?:m3u8|mp4)(?:\\?[^\"'\\s<>]*)?")
            .findAll(clean).forEach { m ->
                val u = m.value.trimEnd('.', ',', ';', ')', ']')
                val path = try { URL(u).path.lowercase() } catch (e: Exception) { return@forEach }
                if (!path.endsWith(".m3u8") && !path.endsWith(".mp4")) return@forEach
                if (found.none { it.url == u })
                    found.add(Found(u, qualityOf(u), server, referer,
                        mapOf("Referer" to enc(referer), "User-Agent" to USER_AGENT)))
            }
    }

    private fun unpackPacked(html: String): String {
        // Dean Edwards packer, every block: }('payload',radix,count,'dict'.split('|'))
        val out = StringBuilder(html)
        val blockRe = Regex(
            "\\}\\('([\\s\\S]*?)',([0-9]+),([0-9]+),'([^']*)'\\.split\\('\\|'\\)")
        for (m in blockRe.findAll(html)) {
            val radix = m.groupValues[2].toIntOrNull() ?: continue
            val dict = m.groupValues[4].split("|")
            fun decode(word: String): String {
                val idx = try { word.toInt(radix) } catch (e: Exception) { return word }
                return if (idx in dict.indices && dict[idx].isNotEmpty()) dict[idx] else word
            }
            out.append("\n").append(
                Regex("\\b[0-9a-zA-Z]+\\b").replace(m.groupValues[1]) { decode(it.value) })
        }
        return out.toString()
    }

    private fun qualityOf(text: String): Int {
        val m = Regex("(?:^|[^0-9])(360|480|720|1080|2160)p(?:[^0-9]|$)")
            .find(text.lowercase())
            ?: Regex("/(360|480|720|1080|2160)/").find(text)
        return m?.groupValues?.get(1)?.toIntOrNull() ?: 0
    }

    private suspend fun emit(callback: (ExtractorLink) -> Unit, item: Found, suffix: String) {
        val q = if (item.quality > 0) item.quality else Qualities.Unknown.value
        val label = when {
            item.quality in 1..420 -> 360
            item.quality in 421..600 -> 480
            item.quality in 601..760 -> 720
            item.quality > 760 -> item.quality
            else -> 0
        }
        callback(newExtractorLink(
            name,
            name + " - " + item.server +
                (if (label > 0) " (" + label + "p)" else " (Auto)") + suffix,
            item.url,
            if (item.url.lowercase().contains(".m3u8")) ExtractorLinkType.M3U8
            else ExtractorLinkType.VIDEO
        ) {
            this.referer = enc(item.referer)
            this.quality = q
            val safeHeaders = item.headers.mapValues { (k, v) ->
                if (k.equals("Referer", ignoreCase = true)) enc(v) else v
            }
            if (safeHeaders.isNotEmpty()) this.headers = safeHeaders
        })
    }

    private fun posterOf(post: JsonNode): String? =
        post.path("featured_image_src").asText("").takeIf { it.startsWith("http") }
            ?: post.path("blog_images").path("medium").asText("")
                .takeIf { it.startsWith("http") }
            ?: post.path("blog_images").path("full").asText("")
                .takeIf { it.startsWith("http") }

    // -------------------------------------------------------------- mapping

    private fun JsonNode.intList(field: String): List<Int> {
        val node: JsonNode = path(field)
        if (!node.isArray) return emptyList()
        val values = mutableListOf<Int>()
        for (item: JsonNode in node) values += item.asInt(0)
        return values.filter { it > 0 }
    }

    private fun JsonNode.toSearchResponse(): SearchResponse? {
        val id: Int = path("id").asInt(0)
        val rawTitle: String = htmlText(path("title").path("rendered").asText(""))
        val link: String = path("link").asText("")
        if (id <= 0 || rawTitle.isBlank() || !link.startsWith("http")) return null
        val poster: String? = posterOf(this)
        val year: Int? = YEAR_REGEX.find(rawTitle)?.value?.toIntOrNull()
        val url = link + "#tt-" + id
        return when (typeOf(intList("categories"), rawTitle, link)) {
            TvType.Movie -> newMovieSearchResponse(cleanTitle(rawTitle), url, TvType.Movie) {
                this.posterUrl = poster
                this.year = year
            }
            TvType.Anime -> newTvSeriesSearchResponse(seriesTitle(rawTitle), url, TvType.Anime) {
                this.posterUrl = poster
                this.year = year
            }
            else -> newTvSeriesSearchResponse(seriesTitle(rawTitle), url, TvType.TvSeries) {
                this.posterUrl = poster
                this.year = year
            }
        }
    }

    private fun JsonNode.toEpisode(): Episode? {
        val id: Int = path("id").asInt(0)
        if (id <= 0) return null
        val rawTitle: String = htmlText(path("title").path("rendered").asText(""))
        val link: String = path("link").asText("")
        val poster: String? = posterOf(this)
        val episodeNumber: Int = episodeOf(rawTitle, link) ?: return null
        return newEpisode(id.toString()) {
            this.name = "الحلقة " + episodeNumber
            this.season = seasonOf(rawTitle, link)
            this.episode = episodeNumber
            this.posterUrl = poster
        }
    }

    private fun isEpisode(post: JsonNode): Boolean {
        if (post.intList("categories").any { it in EPISODE_CATEGORIES }) return true
        val title: String = htmlText(post.path("title").path("rendered").asText(""))
        return episodeOf(title, post.path("link").asText("")) != null
    }

    /** Episode markers in title/URL or episode categories => never Movie. */
    private fun typeOf(categories: List<Int>, rawTitle: String, link: String): TvType {
        val episodeLike = categories.any { it in EPISODE_CATEGORIES } ||
            episodeOf(rawTitle, link) != null ||
            Regex("الموسم\\s+(\\d+|الاول|الأول|الثاني|الثالث|الرابع|الخامس|السادس|السابع|الثامن|التاسع|العاشر)")
                .containsMatchIn(rawTitle) ||
            Regex("season[-_ /]?[0-9]+", RegexOption.IGNORE_CASE)
                .containsMatchIn(rawTitle + " " + link) ||
            rawTitle.startsWith("مسلسل") || rawTitle.startsWith("برنامج")
        val animeLike = categories.any { it in ANIME_CATEGORIES } ||
            rawTitle.startsWith("انمي") || rawTitle.startsWith("أنمي")
        return when {
            episodeLike && animeLike -> TvType.Anime
            episodeLike -> TvType.TvSeries
            else -> TvType.Movie
        }
    }

    private fun seasonOf(rawTitle: String, link: String): Int {
        val decoded = try { java.net.URLDecoder.decode(link, "UTF-8") } catch (e: Exception) { link }
        Regex("-s([0-9]+)-e[0-9]+").find(decoded)?.groupValues?.get(1)?.toIntOrNull()
            ?.let { return it }
        Regex("[sS]([0-9]+)[eE][0-9]+").find(decoded)?.groupValues?.get(1)?.toIntOrNull()
            ?.let { return it }
        Regex("(?:season|الموسم)[-_ /]?([0-9]+)", RegexOption.IGNORE_CASE)
            .find(rawTitle + " " + decoded)?.groupValues?.get(1)?.toIntOrNull()
            ?.let { return it }
        val word: String = Regex("الموسم\\s+(\\S+)").find(rawTitle)?.groupValues?.get(1)
            ?: return 1
        return ARABIC_ORDINALS[word] ?: 1
    }

    private fun episodeOf(rawTitle: String, link: String): Int? {
        val decoded = try { java.net.URLDecoder.decode(link, "UTF-8") } catch (e: Exception) { link }
        Regex("-s[0-9]+-e([0-9]+)").find(decoded)?.groupValues?.get(1)?.toIntOrNull()
            ?.let { return it }
        Regex("[sS][0-9]+[eE]([0-9]+)").find(decoded)?.groupValues?.get(1)?.toIntOrNull()
            ?.let { return it }
        Regex("الحلقة\\s*([0-9]+)").find(rawTitle)?.groupValues?.get(1)?.toIntOrNull()
            ?.let { return it }
        Regex("الحلقة[-_ ]?([0-9]+)").find(decoded)?.groupValues?.get(1)?.toIntOrNull()
            ?.let { return it }
        return Regex("(?:episode|ep)[-_ /]?([0-9]+)", RegexOption.IGNORE_CASE)
            .find(rawTitle + " " + decoded)?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun cleanTitle(raw: String): String = raw
        .replace(Regex("^(فيلم|مسلسل|برنامج|انمي|أنمي)\\s+"), "")
        .replace(Regex("\\s+(مترجم|مترجمة|مدبلج|مدبلجة)(\\s+اون\\s+لاين)?\\s*$"), "")
        .replace(Regex("\\s+اون\\s+لاين\\s*$"), "")
        .trim()
        .ifEmpty { raw.trim() }

    private fun seriesTitle(raw: String): String {
        var title: String = cleanTitle(raw)
        title = title.replace(Regex("\\s+الموسم\\s+\\S+.*$"), "")
        title = title.replace(Regex("\\s+الحلقة\\s+[0-9]+.*$"), "")
        title = title.replace(Regex("\\s+(مترجم|مترجمة|كامل|كاملة)\\s*$"), "")
        return title.trim().ifEmpty { cleanTitle(raw) }
    }

    private fun norm(t: String): String =
        t.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .replace(Regex("\\s+"), " ").trim()

    // -------------------------------------------------------------- helpers

    private fun htmlText(html: String): String {
        if (html.isBlank()) return ""
        val document: Document = Jsoup.parse(html)
        return document.text().replace(Regex("\\s+"), " ").trim()
    }

    private fun hostLabel(url: String): String =
        url.substringAfter("://").substringBefore("/").substringBefore(":")
            .removePrefix("www.").substringBefore(".")
            .ifBlank { name }

    private fun isJunkHost(url: String): Boolean {
        val lower = url.lowercase()
        return listOf("imdb.com", "youtube.com", "youtu.be", "facebook.com",
            "twitter.com", "t.me", "google.com", "doubleclick",
            "wp-content/uploads").any { lower.contains(it) }
    }

    /** Percent-encode non-ASCII so Arabic slugs are legal in headers. */
    private fun enc(url: String): String {
        val sb = StringBuilder()
        for (ch in url) {
            val code = ch.code
            if (code > 127 || ch == ' ' || ch == '"' || ch == '<' || ch == '>' ||
                ch == '\\' || ch == '^' || ch == '`' || ch == '{' || ch == '|' || ch == '}'
            ) {
                for (b in ch.toString().toByteArray(Charsets.UTF_8)) {
                    sb.append('%').append(String.format("%02X", b.toInt() and 0xFF))
                }
            } else {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    companion object {
        private const val POST_FIELDS =
            "id,date,slug,link,title,content,categories,tags,featured_image_src,blog_images,class_list"
        private val YEAR_REGEX = Regex("\\b(19[0-9]{2}|20[0-9]{2})\\b")
        private val SUBTITLE_REGEX =
            Regex("https?://[^\\s\"'<>\\\\]+?\\.(?:vtt|srt)(?:\\?[^\\s\"'<>\\\\]*)?")
        private val EPISODE_CATEGORIES = setOf(221258, 221316, 225978, 283152, 238759, 1558902)
        private val ANIME_CATEGORIES = setOf(221271)
        private val ARABIC_ORDINALS = mapOf(
            "الاول" to 1, "الأول" to 1, "الثاني" to 2, "الثالث" to 3,
            "الرابع" to 4, "الخامس" to 5, "السادس" to 6, "السابع" to 7,
            "الثامن" to 8, "التاسع" to 9, "العاشر" to 10
        )
    }
}
