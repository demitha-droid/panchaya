package org.jethavanarama.dhammasermons.data.extractor

import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jethavanarama.dhammasermons.data.model.Language
import org.jethavanarama.dhammasermons.data.model.PaginatedSermons
import org.jethavanarama.dhammasermons.data.model.Sermon
import org.jethavanarama.dhammasermons.data.model.SermonCategory
import org.jethavanarama.dhammasermons.data.model.SermonSource
import org.jethavanarama.dhammasermons.data.model.Thero
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class JethavanaramaExtractor(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
) {

    private val baseUrl = "https://www.jethavanarama.org"
    private val defaultBannerUrl = "https://cdn.jethavanarama.org/jvmedia/uploads/sermons_banner_bf18dcdb9c.webp"
    private val resolvedCache = ConcurrentHashMap<String, Sermon>()
    val durationCache = ConcurrentHashMap<String, Long>()

    private data class CachedFeed(
        val sermons: List<Sermon>,
        val fetchedAtMs: Long
    )

    private val feedCache = ConcurrentHashMap<Language, CachedFeed>()
    private val feedMutex = Mutex()
    private val cacheTtlMs = 10 * 60 * 1000L

    val defaultCategories = listOf(
        SermonCategory("all", "සියලු දේශනා (All)", "/sermons/sinhala", ""),
        SermonCategory("maha-dehanawa", "මහා දේශනාව", "/sermons/sinhala/category/maha-dehanawa", "https://as-prod-jethavanarama-deezdkghfmfygade.southeastasia-01.azurewebsites.net/media/2gnmpbdu/smd.webp"),
        SermonCategory("savako", "සාවකෝ", "/sermons/sinhala/category/savako", "https://as-prod-jethavanarama-deezdkghfmfygade.southeastasia-01.azurewebsites.net/media/vmblgaku/sawako-web-1.webp"),
        SermonCategory("anuththaro", "අනුත්තරෝ", "/sermons/sinhala/category/anuththaro", "https://as-prod-jethavanarama-deezdkghfmfygade.southeastasia-01.azurewebsites.net/media/acwevlnk/anuththaro.webp"),
        SermonCategory("yathiwara-yathrawa", "යතිවර යාත්‍රාව", "/sermons/sinhala/category/yathiwara-yathrawa", "https://as-prod-jethavanarama-deezdkghfmfygade.southeastasia-01.azurewebsites.net/media/50vklkzt/yathiwara-yathrawa.webp"),
        SermonCategory("theravaru", "තෙරවරු", "/sermons/sinhala/category/theravaru", "https://as-prod-jethavanarama-deezdkghfmfygade.southeastasia-01.azurewebsites.net/media/3xdbddjl/tw.webp"),
        SermonCategory("niyaya-deshana", "න්‍යාය දේශනා", "/sermons/sinhala/category/niyaya-deshana", "https://as-prod-jethavanarama-deezdkghfmfygade.southeastasia-01.azurewebsites.net/media/fwzc1xae/niyaya.webp"),
        SermonCategory("bawana-wadasatahana", "භාවනා වැඩසටහන", "/sermons/sinhala/category/bawana-wadasatahana", "https://as-prod-jethavanarama-deezdkghfmfygade.southeastasia-01.azurewebsites.net/media/g2dgiumd/bawanawa.webp"),
        SermonCategory("aarya-mithree-bawabawa", "ආර්ය මෛත්‍රී භාවනාව", "/sermons/sinhala/category/aarya-mithree-bawabawa", "https://as-prod-jethavanarama-deezdkghfmfygade.southeastasia-01.azurewebsites.net/media/cnpjmae3/arya.webp"),
        SermonCategory("prayogika-niwan-maga", "ප්‍රායෝගික නිවන් මග", "/sermons/sinhala/category/prayogika-niwan-maga", "https://as-prod-jethavanarama-deezdkghfmfygade.southeastasia-01.azurewebsites.net/media/q2bnwmvh/prayogika-niwan-maga.webp"),
        SermonCategory("theropadeshaya", "ථේරෝපදේශය", "/sermons/sinhala/category/theropadeshaya", "https://as-prod-jethavanarama-deezdkghfmfygade.southeastasia-01.azurewebsites.net/media/rqehnz2j/theropadeshaya.webp"),
        SermonCategory("preaching-at-aramaya", "Dhamma Talk", "/sermons/sinhala/category/preaching-at-aramaya", defaultBannerUrl)
    )

    val theros = listOf(
        Thero("j5ldinjpsp1pfkebuwp6e71v", "ගුරු ස්වාමීන් වහන්සේ"),
        Thero("ak2ltetdakdk8jrihoskmnzw", "පූජ්‍ය බත්තරමුල්ලේ අමාදස්සන හිමි"),
        Thero("bcslnhh5nkfyts90qdcgi018", "පූජ්‍ය දොඩංගොඩ ධම්ම ජීව හිමි"),
        Thero("qdbvdfn7sj6wcbb64u13n1rc", "පූජ්‍ය පොල්ගහවෙල වොස්සග්ගධම්ම හිමි"),
        Thero("jvi05ocojvpf6vzsojpe7zea", "පූජ්‍ය මහරගම මෙත්තාරාම හිමි"),
        Thero("mpas1puyw0x43rt0jagfb3ua", "පූජ්‍ය අරකාවිල දූතානන්ද හිමි"),
        Thero("j76q87wj7mzm835tvdcqnn4p", "පූජ්‍ය ගංගොඩවිල ධාරණධම්ම හිමි"),
        Thero("lgub5u3mhrj01ld4f9okvl0a", "පූජ්‍ය මොරගොල්ලේ ඉන්දසුමන හිමි")
    )

    private val legacyTheroIdMap = mapOf(
        "1584" to "j5ldinjpsp1pfkebuwp6e71v",
        "1583" to "ak2ltetdakdk8jrihoskmnzw",
        "1585" to "bcslnhh5nkfyts90qdcgi018",
        "1586" to "qdbvdfn7sj6wcbb64u13n1rc",
        "1587" to "jvi05ocojvpf6vzsojpe7zea",
        "1588" to "mpas1puyw0x43rt0jagfb3ua",
        "1597" to "j76q87wj7mzm835tvdcqnn4p",
        "1598" to "lgub5u3mhrj01ld4f9okvl0a"
    )

    private val theroSpeakerKeys = ConcurrentHashMap<String, String>()

    fun clearCache() {
        feedCache.clear()
    }

    suspend fun fetchCategorySermons(
        categorySlugOrPath: String,
        page: Int = 1,
        language: Language = Language.SINHALA
    ): PaginatedSermons = withContext(Dispatchers.IO) {
        val cleanSlug = categorySlugOrPath
            .removePrefix("/sermons/sinhala/category/")
            .removePrefix("/sermons/sinhala/")
            .removePrefix("/")
            .trim()

        val effectiveCategory = if (cleanSlug == "all" || cleanSlug.isBlank() || cleanSlug == "sermons") {
            ""
        } else {
            cleanSlug
        }

        val allSermons = loadLanguageFeed(language)
        val filtered = if (effectiveCategory.isEmpty()) {
            allSermons
        } else {
            allSermons.filter { it.category.equals(effectiveCategory, ignoreCase = true) }
        }
        paginateSermons(filtered, page)
    }

    suspend fun fetchLatestSermons(language: Language = Language.SINHALA): List<Sermon> = withContext(Dispatchers.IO) {
        fetchCategorySermons("all", 1, language).sermons
    }

    suspend fun searchSermons(
        query: String = "",
        theroId: String = "",
        categoryId: String = "",
        page: Int = 1,
        language: Language = Language.SINHALA
    ): PaginatedSermons = withContext(Dispatchers.IO) {
        val effectiveCat = if (categoryId == "all" || categoryId == "/sermons/sinhala") "" else categoryId.trim()
        val effectiveTheroKey = resolveSpeakerKey(theroId.trim())
        val trimmedQuery = query.trim()

        val allSermons = loadLanguageFeed(language)
        val filtered = allSermons.filter { sermon ->
            val catMatch = effectiveCat.isEmpty() || sermon.category.equals(effectiveCat, ignoreCase = true)
            val theroMatch = effectiveTheroKey.isEmpty() ||
                theroSpeakerKeys[sermon.id] == effectiveTheroKey ||
                sermon.thero.contains(effectiveTheroKey, ignoreCase = true)
            val queryMatch = trimmedQuery.isEmpty() ||
                sermon.title.contains(trimmedQuery, ignoreCase = true) ||
                sermon.thero.contains(trimmedQuery, ignoreCase = true)
            catMatch && theroMatch && queryMatch
        }
        paginateSermons(filtered, page)
    }

    private suspend fun loadLanguageFeed(language: Language, forceRefresh: Boolean = false): List<Sermon> {
        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            feedCache[language]?.let { cached ->
                if (now - cached.fetchedAtMs < cacheTtlMs && cached.sermons.isNotEmpty()) {
                    return cached.sermons
                }
            }
        }

        return feedMutex.withLock {
            val recheckNow = System.currentTimeMillis()
            if (!forceRefresh) {
                feedCache[language]?.let { cached ->
                    if (recheckNow - cached.fetchedAtMs < cacheTtlMs && cached.sermons.isNotEmpty()) {
                        return@withLock cached.sermons
                    }
                }
            }

            val url = "$baseUrl/sermons/${language.code}"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36")
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .build()

            try {
                val response = client.newCall(request).execute()
                if (!response.isSuccessful) {
                    return@withLock feedCache[language]?.sermons ?: emptyList()
                }
                val html = response.body?.string().orEmpty()
                val parsed = parseFeedFromHtml(html, language)
                if (parsed.isNotEmpty()) {
                    feedCache[language] = CachedFeed(parsed, System.currentTimeMillis())
                }
                parsed
            } catch (e: Exception) {
                e.printStackTrace()
                feedCache[language]?.sermons ?: emptyList()
            }
        }
    }

    private fun parseFeedFromHtml(html: String, language: Language): List<Sermon> {
        val doc = Jsoup.parse(html)
        val container = doc.selectFirst(".sermons-feed-container[data-sermons]")
        val rawJson = container?.attr("data-sermons")?.trim()

        if (!rawJson.isNullOrEmpty()) {
            val jsonParsed = parseSermonsJson(rawJson, language)
            if (jsonParsed.isNotEmpty()) {
                return jsonParsed
            }
        }

        // Fallback: parse rendered <article class="sermon-feed-card"> elements
        val sermonItems = mutableListOf<Sermon>()
        val seenIds = HashSet<String>()
        val cards = doc.select("article.sermon-feed-card")
        for (card in cards) {
            val linkEl = card.selectFirst("a[href^=/sermons/]") ?: continue
            val href = linkEl.attr("href").trim()
            if (href.isBlank() || !seenIds.add(href)) continue

            val title = card.attr("data-title").trim()
                .ifBlank { card.selectFirst(".sermon-feed-card__title")?.text()?.trim().orEmpty() }
            if (title.isBlank()) continue

            val category = card.attr("data-category").trim().ifBlank { null }
            val speakerKey = card.attr("data-speaker-key").trim()
            val rawSpeaker = card.attr("data-speaker").trim()
                .ifBlank { card.selectFirst(".sermon-feed-card__speaker")?.text()?.removePrefix("👤")?.trim().orEmpty() }
            val thero = resolveTheroDisplayName(speakerKey, rawSpeaker)
            if (speakerKey.isNotBlank()) {
                theroSpeakerKeys[href] = speakerKey
            }

            val imgSrc = card.selectFirst("img")?.attr("src")?.trim()
            val youtubeId = extractYouTubeId(imgSrc)
            val thumb = resolveThumbnailUrl(youtubeId, imgSrc, category)

            val downloadHref = card.selectFirst("a.download-btn[href]")?.attr("href")?.trim()
            val audioUrl = downloadHref?.takeIf { isValidAudioFileUrl(it) }

            val dateTag = card.selectFirst(".date-tag")?.text()?.replace("📅", "")?.trim()
                ?: card.attr("data-date").trim().ifBlank { null }

            sermonItems.add(
                Sermon(
                    id = href,
                    title = title,
                    thero = thero,
                    source = SermonSource.JETHAVANARAMA,
                    audioUrl = audioUrl,
                    youtubeVideoId = youtubeId,
                    thumbnailUrl = thumb,
                    durationSeconds = durationCache[youtubeId ?: href] ?: 0L,
                    date = dateTag,
                    category = category,
                    language = language
                )
            )
        }
        return sermonItems
    }

    private fun parseSermonsJson(rawJson: String, language: Language): List<Sermon> {
        val sermonItems = mutableListOf<Sermon>()
        val seenIds = HashSet<String>()

        try {
            val root = JsonParser.parseString(rawJson)
            if (!root.isJsonArray) return emptyList()

            for (el in root.asJsonArray) {
                if (!el.isJsonObject) continue
                val obj = el.asJsonObject

                val documentId = obj.get("documentId")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                if (documentId.isBlank()) continue
                val id = "/sermons/$documentId"
                if (!seenIds.add(id)) continue

                val title = obj.get("title")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                if (title.isBlank()) continue

                val category = obj.get("category")?.takeIf { !it.isJsonNull }?.asString?.trim()?.ifBlank { null }
                val speakerKey = obj.get("speakerKey")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                val rawSpeaker = obj.get("speaker")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                val thero = resolveTheroDisplayName(speakerKey, rawSpeaker)
                if (speakerKey.isNotBlank()) {
                    theroSpeakerKeys[id] = speakerKey
                }

                val rawYoutubeId = obj.get("youtubeId")?.takeIf { !it.isJsonNull }?.asString?.trim()
                val youtubeId = if (!rawYoutubeId.isNullOrBlank()) {
                    extractYouTubeId(rawYoutubeId) ?: rawYoutubeId.takeIf { it.length == 11 }
                } else {
                    null
                }

                val rawAudioUrl = obj.get("audioUrl")?.takeIf { !it.isJsonNull }?.asString?.trim()
                val audioUrl = rawAudioUrl?.takeIf { isValidAudioFileUrl(it) }

                val date = obj.get("date")?.takeIf { !it.isJsonNull }?.asString?.trim()?.ifBlank { null }
                val thumb = resolveThumbnailUrl(youtubeId, null, category)
                val cachedDur = durationCache[youtubeId ?: id] ?: 0L

                sermonItems.add(
                    Sermon(
                        id = id,
                        title = title,
                        thero = thero,
                        source = SermonSource.JETHAVANARAMA,
                        audioUrl = audioUrl,
                        youtubeVideoId = youtubeId,
                        thumbnailUrl = thumb,
                        durationSeconds = cachedDur,
                        date = date,
                        category = category,
                        language = language
                    )
                )
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }

        return sermonItems
    }

    private fun paginateSermons(sermons: List<Sermon>, page: Int, pageSize: Int = DEFAULT_PAGE_SIZE): PaginatedSermons {
        if (sermons.isEmpty()) {
            return PaginatedSermons(
                sermons = emptyList(),
                currentPage = page,
                totalPages = 1,
                hasNextPage = false,
                hasPreviousPage = page > 1
            )
        }
        val totalPages = ((sermons.size - 1) / pageSize) + 1
        val safePage = page.coerceIn(1, totalPages)
        val fromIndex = (safePage - 1) * pageSize
        val toIndex = minOf(fromIndex + pageSize, sermons.size)
        val slice = if (fromIndex < sermons.size) sermons.subList(fromIndex, toIndex) else emptyList()

        return PaginatedSermons(
            sermons = slice,
            currentPage = safePage,
            totalPages = totalPages,
            hasNextPage = safePage < totalPages,
            hasPreviousPage = safePage > 1
        )
    }

    private fun resolveSpeakerKey(theroId: String): String {
        if (theroId.isBlank()) return ""
        return legacyTheroIdMap[theroId] ?: theroId
    }

    private fun resolveTheroDisplayName(speakerKey: String, rawSpeaker: String): String {
        theros.firstOrNull { it.id == speakerKey }?.let { return it.name }
        val normalized = rawSpeaker.replace("පූූ", "පූ").trim()
        return normalized.ifBlank { "ජෙතවනාරාම ස්වාමීන් වහන්සේ" }
    }

    private fun resolveThumbnailUrl(youtubeId: String?, rawThumb: String?, categorySlug: String?): String {
        if (!youtubeId.isNullOrBlank()) {
            return "https://i.ytimg.com/vi/$youtubeId/hqdefault.jpg"
        }
        if (!rawThumb.isNullOrBlank() &&
            !rawThumb.contains("elementor-placeholder-image") &&
            !rawThumb.contains("/logo.") &&
            !rawThumb.endsWith("logo.png")
        ) {
            return if (rawThumb.startsWith("http")) rawThumb else "$baseUrl$rawThumb"
        }
        val catBanner = defaultCategories.firstOrNull { it.id == categorySlug }?.bannerImageUrl
        return if (!catBanner.isNullOrBlank()) catBanner else defaultBannerUrl
    }

    private fun isValidAudioFileUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val lower = url.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false
        return AUDIO_EXTENSION_REGEX.containsMatchIn(lower)
    }

    suspend fun resolveSermonAudioUrl(sermon: Sermon): Sermon = withContext(Dispatchers.IO) {
        if (isValidAudioFileUrl(sermon.audioUrl)) return@withContext sermon
        resolvedCache[sermon.id]?.let { return@withContext it }

        val detailUrl = if (sermon.id.startsWith("http")) sermon.id else "$baseUrl${sermon.id}"

        val request = Request.Builder()
            .url(detailUrl)
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36")
            .build()

        try {
            val response = client.newCall(request).execute()
            val html = response.body?.string().orEmpty()
            val doc = Jsoup.parse(html)

            var audioUrl: String? = null

            // 1. Direct <audio source src="..."> or <audio src="...">
            val audioElement = doc.selectFirst("audio source[src], audio[src]")
            if (audioElement != null) {
                val candidate = audioElement.attr("src").trim()
                if (isValidAudioFileUrl(candidate) || candidate.startsWith("/")) {
                    audioUrl = candidate
                }
            }

            // 2. Direct download mp3 link
            if (audioUrl.isNullOrBlank()) {
                val mp3Link = doc.selectFirst("a[href*='.mp3'], a[download*='.mp3']")
                if (mp3Link != null) {
                    audioUrl = mp3Link.attr("href").trim()
                }
            }

            // 3. Media storage URL in HTML scripts or links
            if (audioUrl.isNullOrBlank()) {
                val mediaRegex = """https?://[^\s"'<>]+\.mp3""".toRegex()
                val match = mediaRegex.find(html)
                if (match != null) {
                    audioUrl = match.value
                }
            }

            // Clean relative URLs
            if (!audioUrl.isNullOrBlank() && !audioUrl.startsWith("http")) {
                audioUrl = "$baseUrl$audioUrl"
            }
            if (!isValidAudioFileUrl(audioUrl)) {
                audioUrl = null
            }

            // 4. YouTube fallback if present on page
            var youtubeId = extractYouTubeId(sermon.youtubeVideoId) ?: sermon.youtubeVideoId?.takeIf { it.length == 11 }
            if (youtubeId.isNullOrBlank()) {
                val iframe = doc.selectFirst("iframe[src*='youtube.com'], iframe[src*='youtu.be']")
                if (iframe != null) {
                    youtubeId = extractYouTubeId(iframe.attr("src"))
                }
            }
            if (youtubeId.isNullOrBlank()) {
                val ytImg = doc.selectFirst("img[src*='youtube.com/vi/'], img[src*='ytimg.com/vi/']")
                if (ytImg != null) {
                    youtubeId = extractYouTubeId(ytImg.attr("src"))
                }
            }

            var thumb = sermon.thumbnailUrl
            if (thumb.isNullOrBlank() || thumb.contains("elementor-placeholder-image") || thumb.contains("/logo.") || thumb.endsWith("logo.png")) {
                thumb = resolveThumbnailUrl(youtubeId, null, sermon.category)
            } else {
                val thumbYtId = extractYouTubeId(thumb)
                if (thumbYtId != null) {
                    thumb = "https://i.ytimg.com/vi/$thumbYtId/hqdefault.jpg"
                }
            }

            var dur = sermon.durationSeconds
            if (dur == 0L && !youtubeId.isNullOrBlank()) {
                dur = resolveDurationSeconds(youtubeId)
            }

            val resolved = sermon.copy(
                audioUrl = audioUrl,
                youtubeVideoId = youtubeId,
                thumbnailUrl = thumb,
                durationSeconds = dur
            )
            resolvedCache[sermon.id] = resolved
            resolved
        } catch (e: Exception) {
            e.printStackTrace()
            sermon
        }
    }

    suspend fun resolveDurationSeconds(videoIdOrId: String): Long = withContext(Dispatchers.IO) {
        if (videoIdOrId.isBlank()) return@withContext 0L
        durationCache[videoIdOrId]?.let { return@withContext it }

        // Clean video ID
        val videoId = if (videoIdOrId.startsWith("/sermons/")) {
            resolvedCache[videoIdOrId]?.youtubeVideoId.orEmpty()
        } else {
            extractYouTubeId(videoIdOrId) ?: videoIdOrId
        }

        if (videoId.isNotBlank()) {
            try {
                val req = Request.Builder()
                    .url("https://www.youtube.com/watch?v=$videoId")
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36")
                    .build()
                val resp = client.newCall(req).execute()
                val body = resp.body?.string().orEmpty()
                val match = """"lengthSeconds":"(\d+)"""".toRegex().find(body)
                val sec = match?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                if (sec > 0L) {
                    durationCache[videoId] = sec
                    durationCache[videoIdOrId] = sec
                    return@withContext sec
                }
            } catch (e: Exception) {
                // Non-fatal fallback
            }
        }

        0L
    }

    companion object {
        private const val DEFAULT_PAGE_SIZE = 20
        private val AUDIO_EXTENSION_REGEX = Regex("""\.(mp3|m4a|wav|ogg|aac|opus)(\?.*)?$""")
        private val YOUTUBE_ID_REGEX = Regex("""(?:youtube\.com/vi/|ytimg\.com/vi/|/vi/|/embed/|watch\?v=|youtu\.be/)([a-zA-Z0-9_-]{11})""")

        fun extractYouTubeId(urlOrText: String?): String? {
            if (urlOrText.isNullOrBlank()) return null
            val text = urlOrText.replace("&amp;", "&")
            val match = YOUTUBE_ID_REGEX.find(text)
            if (match != null) return match.groupValues[1]
            if (text.contains("/vi/")) {
                val raw = text.substringAfter("/vi/").substringBefore("/").substringBefore("&").substringBefore("?").trim()
                if (raw.length >= 11) return raw.take(11)
            }
            return null
        }
    }
}
