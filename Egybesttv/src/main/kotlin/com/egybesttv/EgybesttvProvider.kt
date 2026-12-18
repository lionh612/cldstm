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
        mainUrl + "/category/movies/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d8%b3%d9%8a%d9%88%d9%8a" to "افلام اسيوي",
        mainUrl + "/category/movies/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%aa%d8%b1%d9%83%d9%8a%d8%a9" to "افلام تركية",
        mainUrl + "/category/movies/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%b9%d8%b1%d8%a8%d9%8a" to "افلام عربي",
        mainUrl + "/category/movies/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d9%87%d9%86%d8%af%d9%8a%d8%a9" to "افلام هندية",
        mainUrl + "/category/anime/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d9%83%d8%b1%d8%aa%d9%88%d9%86" to "افلام كرتون",
        mainUrl + "/category/anime/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d9%83%d8%b1%d8%aa%d9%88%d9%86" to "مسلسلات كرتون"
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
            // External-host links are ads/parked pages, never title cards.
            val hrefHost = try { java.net.URL(href).host } catch (e: Exception) { "" }
            val mainHost = try { java.net.URL(mainUrl).host } catch (e: Exception) { "" }
            if (hrefHost.isNotEmpty() && mainHost.isNotEmpty() && hrefHost != mainHost &&
                !hrefHost.endsWith("." + mainHost.removePrefix("www."))) continue
            // Exclude homepage/logo card and category/nav links.
            val path = href.removePrefix(mainUrl).substringBefore("?").substringBefore("#")
            if (path.length <= 1) continue
            if (Regex("(^|/)(category|categories|cat|channel|tag|genre|section|main|home|login|register|search|page)(/|$)",
                    RegexOption.IGNORE_CASE).containsMatchIn(path)) continue
            if (!block.contains("<img", true) && !block.contains("background-image", true) &&
                !Regex("data-(?:img|src|echo|image|bg)=[\"']https?://", RegexOption.IGNORE_CASE).containsMatchIn(block)) continue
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
                ?: Regex("<(?:div|span|p)[^>]+class=[\"'][^\"']*(?:title|caption|name)[^\"']*[\"'][^>]*>([\\s\\S]*?)</(?:div|span|p)>",
                    RegexOption.IGNORE_CASE).find(block)?.groupValues?.get(1)
                    ?.replace(Regex("<[^>]+>"), " ")
                ?: Regex("<strong[^>]*>([\\s\\S]*?)</strong>", RegexOption.IGNORE_CASE)
                    .find(block)?.groupValues?.get(1)?.replace(Regex("<[^>]+>"), " ")
                ?: Regex("title=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
                    .find(block)?.groupValues?.get(1)
                ?: continue
            val cleanTitle = title.replace(Regex("\\s+"), " ").trim()
            if (cleanTitle.length < 2 || cleanTitle.contains("+18")) continue
            if (isSiteTitleCard(cleanTitle)) continue
            out.add(Card(cleanTitle, href, poster))
        }
        // Overlay-sibling cards: poster <img> then empty overlay <a>
        // (anime4up/vidbox style); title from img alt.
        val overlay = Regex(
            "<img[^>]+>\\s*(?:<[^>]+>\\s*)*<a[^>]+href=[\"']([^\"']+)[\"'][^>]*>\\s*</a>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        for (m in overlay.findAll(html)) {
            val href = abs(m.groupValues[1].trim())
            val path = href.removePrefix(mainUrl).substringBefore("?").substringBefore("#")
            if (path.length <= 1 || !seen.add(href)) continue
            if (Regex("(^|/)(category|categories|cat|channel|tag|genre|section|main|home|login|register|search|page|all-content|live|browse)(/|$)",
                    RegexOption.IGNORE_CASE).containsMatchIn(path)) continue
            val img = Regex("<img[^>]+>", RegexOption.IGNORE_CASE).find(m.value)?.value ?: continue
            val poster = pickPoster(img) ?: continue
            val t = Regex("alt=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
                .find(img)?.groupValues?.get(1)?.replace(Regex("\\s+"), " ")?.trim() ?: continue
            if (t.length < 2 || t.contains("+18") || isSiteTitleCard(t)) continue
            out.add(Card(t, href, poster))
        }
        // Sibling pairing: <img alt="Poster for X"> + separate title anchor
        // with matching text (stardima style).
        val imgAlt = Regex("<img[^>]+alt=[\"'](?:Poster for )?([^\"']{2,})[\"'][^>]*>", RegexOption.IGNORE_CASE)
        for (m in imgAlt.findAll(html)) {
            val altTitle = cleanText(m.groupValues[1])
            val poster = pickPoster(m.value) ?: continue
            val window = html.substring(m.range.last, minOf(html.length, m.range.last + 3000))
            val a = Regex("<a[^>]+href=[\"']([^\"']+)[\"'][^>]*>([\\s\\S]*?)</a>",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .findAll(window).firstOrNull { cleanText(it.groupValues[2]).equals(altTitle, true) } ?: continue
            val href = abs(a.groupValues[1].trim())
            val path = href.removePrefix(mainUrl).substringBefore("?").substringBefore("#")
            if (path.length <= 1 || !seen.add(href)) continue
            if (Regex("(^|/)(category|categories|cat|channel|tag|genre|section|main|home|login|register|search|page|all-content|live|browse)(/|$)",
                    RegexOption.IGNORE_CASE).containsMatchIn(path)) continue
            if (altTitle.length < 2 || altTitle.contains("+18") || isSiteTitleCard(altTitle)) continue
            out.add(Card(altTitle, href, poster))
        }
        // Text-only cards (alooytv series-card): no poster, title in anchor.
        val textCard = Regex("<div[^>]+class=[\"'][^\"']*(?:series-card|movie-card|title-card)[^\"']*[\"'][^>]*>\\s*<a[^>]+href=[\"']([^\"']+)[\"'][^>]*>([\\s\\S]*?)</a>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        for (m in textCard.findAll(html)) {
            val href = abs(m.groupValues[1].trim())
            val path = href.removePrefix(mainUrl).substringBefore("?").substringBefore("#")
            if (path.length <= 1 || !seen.add(href)) continue
            val lastSeg = path.trim('/').substringAfterLast('/').lowercase()
            if (lastSeg in setOf("series", "movies", "films", "anime", "shows")) continue
            val t = cleanText(m.groupValues[2].substringBefore("<span"))
            if (t.length < 2 || t.contains("+18") || isSiteTitleCard(t)) continue
            out.add(Card(t, href, null))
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

    // ---- detail scoping (v2.4): related/recommended/sidebar cards must
    // never leak into poster, episodes or servers of THIS title. On
    // egybesttv a film page's "latest episodes" cards made the film a
    // series with unrelated episodes that played other titles.
    private fun cleanText(raw: String?): String = (raw ?: "")
        .replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), " ")
        .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), " ")
        .replace(Regex("<[^>]+>"), " ")
        .replace("&nbsp;", " ").replace("&amp;", "&").replace("&quot;", "\"")
        .replace("&#039;", "'").replace("&apos;", "'")
        .replace(Regex("\\s+"), " ").trim()

    private fun metaContent(html: String, key: String): String? =
        Regex("(?:property|name)=[\"']" + Regex.escape(key) + "[\"'][^>]*content=[\"']([^\"']*)[\"']",
            RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)
            ?: Regex("content=[\"']([^\"']*)[\"'][^>]*(?:property|name)=[\"']" + Regex.escape(key) + "[\"']",
                RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)

    private fun relatedCut(html: String, from: Int): Int {
        val markers = listOf("related-posts", "relatedposts", "related_posts",
            "recommended", "similar-posts", "sidebar", "latest-episodes",
            "recent-posts", "postSlider", "slideItem", "أحدث الحلقات",
            "المضاف حديثًا", "أحدث الإضافات", "جديد الموقع", "ذات صلة", "قد يعجبك", "مقترحات")
        return markers.map { html.indexOf(it, from, ignoreCase = true) }
            .filter { it > from }.minOrNull() ?: html.length
    }

    private fun tagMarkerIndex(html: String, names: List<String>): Int? {
        // class/id attributes only: the same names appear in <style> CSS at
        // the top of egybesttv pages and must not anchor the scope there.
        var best: Int? = null
        for (name in names) {
            val m = Regex("(?:class|id)=[\"'][^\"']*" + Regex.escape(name),
                RegexOption.IGNORE_CASE).find(html) ?: continue
            if (best == null || m.range.first < best) best = m.range.first
        }
        return best
    }

    private fun detailScope(html: String): String {
        val tagStart = tagMarkerIndex(html, listOf("postImg", "postCover", "mainContent"))
        val h1 = html.indexOf("<h1", ignoreCase = true).takeIf { it >= 0 }
        val start = listOfNotNull(tagStart, h1).minOrNull() ?: 0
        val end = relatedCut(html, start + 300)
        return html.substring(start, maxOf(end, start))
    }

    private fun watchScope(html: String): String {
        val markers = listOf("watch-servers-list", "servList", "blockWatch",
            "postPlayer", "streamNames", "watch-servers", "server-list",
            "servers-list", "player-servers", "watchServers", "getEmbed",
            "modern-player", "fullscreen-clickable", "serversList")
        val idx = tagMarkerIndex(html, markers)
        if (idx == null) return html.substring(0, relatedCut(html, 0))
        val start = maxOf(0, idx - 1200)
        val end = minOf(relatedCut(html, idx + 300), idx + 40000, html.length)
        return html.substring(start, maxOf(end, idx))
    }

    private fun detailTitle(html: String, scope: String): String {
        // Best h1: logo h1 ("Cima4u"/"TopCinema") must not beat post-title.
        val og = cleanText(metaContent(html, "og:title"))
        val h1s = Regex("<h1[^>]*>([\\s\\S]*?)</h1>", RegexOption.IGNORE_CASE)
            .findAll(scope).map { cleanText(it.groupValues[1]) }
            .filter { it.length >= 2 && !isSiteTitleCard(it) &&
                !Regex("تسجيل الدخول|إنشاء حساب|login|sign in|register", RegexOption.IGNORE_CASE).containsMatchIn(it) }
            .toList()
        // Prefer h1 that appears in og:title (login-modal/logo h1s do not).
        var t = h1s.filter { og.isNotEmpty() && normTitle(og).contains(normTitle(it)) }
            .maxByOrNull { it.length } ?: h1s.maxByOrNull { it.length } ?: ""
        if (t.isBlank() || isSiteTitleCard(t)) t = og.ifBlank { t }
        if (t.isBlank()) t = cleanText(
            Regex("<title[^>]*>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.get(1))
        // Strip site suffix: "Title | Site | tagline", "Title - Site"
        t = t.substringBefore(" | ").trim()
        val siteName = normTitle(siteTitle.substringBefore("|").substringBefore("-"))
        if (siteName.isNotEmpty()) {
            for (sep in listOf(" - ", " – ", " — ")) {
                val tail = t.substringAfterLast(sep, "")
                if (tail.isNotEmpty() && normTitle(tail) == siteName)
                    t = t.substringBeforeLast(sep).trim()
            }
        }
        return t.ifBlank { name }
    }

    private fun detailPoster(html: String, scope: String, title: String): String? {
        // 1) Main cover img (postImg/poster/cover class or alt == title):
        //    real attrs first via pickPoster (data-img/data-src before src).
        val core = normTitle(title)
        val imgs = Regex("<img[^>]*>", RegexOption.IGNORE_CASE).findAll(scope).map { it.value }.toList()
        val ranked = imgs.sortedByDescending { tag ->
            val low = tag.lowercase()
            var score = 0
            if (low.contains("postimg") || low.contains("wp-post-image") ||
                low.contains("poster") || low.contains("cover")) score += 4
            val alt = Regex("alt=[\"']([^\"']*)[\"']", RegexOption.IGNORE_CASE)
                .find(tag)?.groupValues?.get(1) ?: ""
            if (core.isNotEmpty() && normTitle(alt) == core) score += 4
            if (low.contains("actor") || low.contains("user.png") ||
                low.contains("avatar")) score -= 8
            score
        }
        for (tag in ranked) {
            val low = tag.lowercase()
            if (low.contains("actor") || low.contains("user.png")) continue
            pickPoster(tag)?.let { return it }
        }
        // 2) og:image only if it is a real poster, not the site logo.
        metaContent(html, "og:image")?.let { og ->
            if (!isPlaceholderPoster(og)) return abs(og.replace("&amp;", "&"))
        }
        // 3) First real poster in the scoped detail area.
        return pickPoster(scope.substringBefore("watch-servers-list"))
    }

    private fun detailPlot(html: String, scope: String): String? {
        val p = Regex("<p[^>]+class=[\"'][^\"']*(?:description|story|plot|synopsis|summary)[^\"']*[\"'][^>]*>([\\s\\S]*?)</p>",
            RegexOption.IGNORE_CASE).find(scope)?.groupValues?.get(1)
        var plot = cleanText(p)
        if (plot.length < 30) plot = cleanText(metaContent(html, "og:description")
            ?: metaContent(html, "description"))
        plot = plot.replace(Regex("^\\([^)]{1,30}\\)\\s*"), "").trim()
        return plot.takeIf { it.length >= 20 }
    }

    private fun titleTokens(title: String): Set<String> {
        val stop = setOf("فيلم", "مسلسل", "انمي", "أنمي", "مترجم", "مترجمة",
            "مدبلج", "مدبلجة", "الحلقة", "حلقة", "الموسم", "كامل", "كاملة",
            "جميع", "المواسم", "movie", "series", "episode", "season",
            "watch", "online", "hd", "full")
        return normTitle(title).split(" ")
            .filter { it.length >= 3 && it !in stop && !it.all { c -> c.isDigit() } }
            .toSet()
    }

    private data class Ep(val href: String, val season: Int, val episode: Int)

    private fun scopedEpisodes(html: String, scope: String, url: String, title: String): List<Ep> {
        val ogType = (metaContent(html, "og:type") ?: "").lowercase()
        val movieEvidence = ogType.contains("video.movie") ||
            title.trim().startsWith("فيلم") || url.contains("/movies/")
        val seriesEvidence = ogType.contains("tv") ||
            title.trim().startsWith("مسلسل") || url.contains("/series/")
        val tokens = titleTokens(title)
        val currentPath = try {
            java.net.URLDecoder.decode(
                java.net.URL(url).path, "UTF-8").trimEnd('/')
        } catch (e: Exception) { "" }
        // Explicit episode containers (not latest/related lists).
        val containerRanges = mutableListOf<IntRange>()
        for (m in Regex("(?:class|id)=[\"'][^\"']*(?:episodes-list|episode-list|episodesList|season-list|seasons|episodes)[^\"']*[\"']",
                RegexOption.IGNORE_CASE).findAll(scope)) {
            val around = scope.substring(maxOf(0, m.range.first - 200),
                minOf(scope.length, m.range.first + 200)).lowercase()
            if (around.contains("latest") || around.contains("recent") ||
                around.contains("related")) continue
            containerRanges.add(m.range.first..minOf(scope.length, m.range.first + 30000))
        }
        val out = mutableListOf<Ep>()
        val anchorRe = Regex("<a[^>]+href=[\"']([^\"']+)[\"'][^>]*>([\\s\\S]*?)</a>",
            RegexOption.IGNORE_CASE)
        for (m in anchorRe.findAll(scope)) {
            val block = m.value
            val low = block.lowercase()
            // Cards (related/latest/sidebar) are never episode links.
            if (low.contains("postblock") || low.contains("card") ||
                low.contains("related") || low.contains("sidebar") ||
                low.contains("latest") || low.contains("recent")) continue
            if (low.contains("<img") && low.contains("<h3")) continue
            val href = abs(m.groupValues[1].trim().replace("&amp;", "&"))
            val decoded = try { java.net.URLDecoder.decode(href, "UTF-8") }
                catch (e: Exception) { href }
            val path = try { java.net.URLDecoder.decode(java.net.URL(href).path, "UTF-8") }
                catch (e: Exception) { decoded }
            if (Regex("/(category|tag|genre|actor|director|release-year|language|country|search|page)/",
                    RegexOption.IGNORE_CASE).containsMatchIn(path)) continue
            val text = cleanText(m.groupValues[2])
            val epNum = Regex("الحلقة\\s*(\\d+)").find(text)?.groupValues?.get(1)?.toIntOrNull()
                ?: Regex("الحلقة[-_ ]?(\\d+)").find(decoded)?.groupValues?.get(1)?.toIntOrNull()
                ?: Regex("(?:episode|ep)[-_ /]?(\\d+)", RegexOption.IGNORE_CASE)
                    .find(text + " " + decoded)?.groupValues?.get(1)?.toIntOrNull()
                ?: Regex("[sS]\\d+[eE](\\d+)").find(decoded)?.groupValues?.get(1)?.toIntOrNull()
                ?: continue
            val season = Regex("الموسم\\s*(\\d+)").find(text)?.groupValues?.get(1)?.toIntOrNull()
                ?: Regex("[sS](\\d+)[eE]\\d+").find(decoded)?.groupValues?.get(1)?.toIntOrNull()
                ?: 1
            val inContainer = containerRanges.any { m.range.first in it }
            val nested = currentPath.isNotEmpty() &&
                path.trimEnd('/').startsWith(currentPath + "/")
            val slugTokens = normTitle(path.replace('/', ' ')).split(" ").toSet()
            val overlap = if (tokens.isEmpty()) 0
                else tokens.count { it in slugTokens }
            val sameTitle = tokens.isNotEmpty() &&
                overlap >= maxOf(1, (tokens.size * 3 + 4) / 5)
            if (!inContainer && !nested && !sameTitle) continue
            if (movieEvidence && !inContainer && !nested) continue
            out.add(Ep(href, season, epNum))
        }
        val distinct = out.distinctBy { it.season to it.episode }
            .sortedWith(compareBy({ it.season }, { it.episode }))
        // A film must not become a series from stray links: require real
        // structure evidence (>=2 same-title eps, or series evidence).
        return when {
            distinct.size >= 2 -> distinct
            distinct.size == 1 && seriesEvidence && !movieEvidence -> distinct
            else -> emptyList()
        }
    }

    override suspend fun load(url: String): LoadResponse {
        val html = app.get(url, referer = enc(mainUrl), headers = authHeaders()).text
        val scope = detailScope(html)
        val title = detailTitle(html, scope)
        val poster = detailPoster(html, scope, title)
        val plot = detailPlot(html, scope)
        val episodes = scopedEpisodes(html, scope, url, title)
        return if (episodes.isNotEmpty()) {
            newTvSeriesLoadResponse(title, url, TvType.TvSeries,
                episodes.map { ep ->
                    newEpisode(ep.href) {
                        this.name = "الحلقة " + ep.episode
                        this.season = ep.season
                        this.episode = ep.episode
                        this.posterUrl = poster
                    }
                }) {
                posterUrl = poster
                this.plot = plot
            }
        } else {
            newMovieLoadResponse(title, url, TvType.Movie, url) {
                posterUrl = poster
                this.plot = plot
            }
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
            // Exact watch/server area of THIS title/episode only: related
            // cards and sidebar players must not add wrong-title links.
            val watchPage = watchScope(page)
            debug.append(" scoped=").append(watchPage.length).append("/").append(page.length)
            val embeds = mutableListOf<String>()
            Regex("<iframe[^>]+(?:src|data-src)=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
                .findAll(watchPage).forEach { embeds.add(abs(it.groupValues[1])) }
            Regex("data-(?:src|embed|url)=[\"'](https?://[^\"']+)[\"']", RegexOption.IGNORE_CASE)
                .findAll(watchPage).forEach { embeds.add(it.groupValues[1]) }

            // Watch-page links of THIS title (e.g. /watch?post=<base64>
            // servers payload): fetch and scan for embeds/streams.
            Regex("href=[\"']([^\"']*(?:/watch\\?|/watch/|embed\\.php)[^\"']*)[\"']", RegexOption.IGNORE_CASE)
                .findAll(watchPage).map { abs(it.groupValues[1].replace("&amp;", "&")) }
                .distinct().take(3).forEach { wurl ->
                    if (wurl != data) try {
                        val w = watchScope(app.get(wurl, referer = enc(data)).text)
                        Regex("<iframe[^>]+(?:src|data-src)=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
                            .findAll(w).forEach { embeds.add(abs(it.groupValues[1])) }
                        Regex("data-(?:src|embed|url)=[\"'](https?://[^\"']+)[\"']", RegexOption.IGNORE_CASE)
                            .findAll(w).forEach { embeds.add(it.groupValues[1]) }
                        collectStreams(unpackPacked(w), wurl, "Watch", found)
                    } catch (e: Exception) { debug.append(" watchHrefFail") }
                }
            // direct streams inside the watch area only
            collectStreams(unpackPacked(watchPage), data, "Direct", found)

            // سلسلة القالب المتعرف عليه (متدربة على 30 موقع معروف)

            // قالب base64: onclick loadIframe(.../watch/?url=<base64 embed>)
            // watchPage فقط (قائمة سيرفرات هذا العنوان) — لا روابط ذات صلة.
            Regex("watch/\\?url=([A-Za-z0-9+/=%_-]+)").findAll(watchPage).forEach { m ->
                try {
                    val raw = java.net.URLDecoder.decode(m.groupValues[1], "UTF-8")
                    val decoded = String(android.util.Base64.decode(raw, android.util.Base64.DEFAULT))
                    if (decoded.startsWith("http")) embeds.add(decoded)
                } catch (e: Exception) { /* not base64 */ }
            }
            Regex("onclick=[\"'][^\"']*loadIframe[^\"']*[\"'](https?://[^\"']+)[\"']")
                .findAll(watchPage).forEach { embeds.add(it.groupValues[1]) }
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
                val embedLow = embed.lowercase()
                if (embedLow.endsWith(".jpg") || embedLow.endsWith(".png") ||
                    embedLow.contains("facebook.com") || embedLow.contains("twitter.com") ||
                    embedLow.contains("t.me/") || embed == "about:blank") continue
                // Same-site links are only valid as decoded watch wrappers;
                // a same-site title/category link is a related title, skip it.
                if (embedHost == siteHost && !embedLow.contains("/watch") &&
                    !embedLow.contains("embed") && !embedLow.contains("player")) {
                    debug.append(" skipSameSite=").append(embed.substringAfter(siteHost).take(40))
                    continue
                }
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
