package com.glasswave.player.data

import com.glasswave.player.model.LyricLine
import com.glasswave.player.model.ResolvedStream
import com.glasswave.player.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.random.Random

object MusicProviders {
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val probeHttp = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    suspend fun search(query: String, platform: String, limit: Int = 12): List<Track> =
        withContext(Dispatchers.IO) {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) return@withContext emptyList()

            if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                return@withContext resolveDirectUrl(trimmed)
            }

            when (platform.lowercase()) {
                "youtube" -> searchYouTube(trimmed, limit)
                "audius" -> searchAudius(trimmed, limit)
                "bandcamp" -> searchBandcamp(trimmed, limit)
                else -> coroutineScope {
                    val yt = async { runCatching { searchYouTube(trimmed, limit) }.getOrDefault(emptyList()) }
                    val au = async { runCatching { searchAudius(trimmed, 4) }.getOrDefault(emptyList()) }
                    val bc = async { runCatching { searchBandcamp(trimmed, 3) }.getOrDefault(emptyList()) }
                    yt.await() + au.await() + bc.await()
                }
            }
        }

    private fun searchYouTube(query: String, limit: Int): List<Track> {
        val url = "https://www.youtube.com/results?search_query=${enc(query)}&sp=EgIQAQ%253D%253D"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/126.0.0.0 Safari/537.36")
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()
        val html = http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            resp.body?.string().orEmpty()
        }
        val jsonText = extractYtInitialData(html) ?: return emptyList()
        val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return emptyList()
        val out = mutableListOf<Track>()
        collectVideoRenderers(root, limit, out)
        return out
    }

    private fun extractYtInitialData(html: String): String? {
        val markers = listOf("var ytInitialData = ", "window[\"ytInitialData\"] = ")
        for (marker in markers) {
            val start = html.indexOf(marker)
            if (start >= 0) {
                val rest = html.substring(start + marker.length)
                val end = rest.indexOf(";</script>")
                if (end > 0) return rest.substring(0, end)
            }
        }
        return null
    }

    private fun collectVideoRenderers(node: Any?, limit: Int, out: MutableList<Track>) {
        if (out.size >= limit || node == null) return
        when (node) {
            is JSONObject -> {
                if (node.has("videoRenderer")) {
                    parseVideoRenderer(node.optJSONObject("videoRenderer"))?.let { track ->
                        if (out.none { it.sourceId == track.sourceId }) {
                            out.add(track)
                        }
                    }
                    return
                }
                val keys = node.keys()
                while (keys.hasNext() && out.size < limit) {
                    collectVideoRenderers(node.opt(keys.next()), limit, out)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    if (out.size >= limit) break
                    collectVideoRenderers(node.opt(i), limit, out)
                }
            }
        }
    }

    private fun parseVideoRenderer(vr: JSONObject?): Track? {
        vr ?: return null
        val vid = vr.optString("videoId").takeIf { it.isNotBlank() } ?: return null
        val title = vr.optJSONObject("title")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")
            ?: vr.optJSONObject("title")?.optString("simpleText")
            ?: return null
        val artist = vr.optJSONObject("ownerText")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")
            ?: vr.optJSONObject("shortBylineText")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")
            ?: "YouTube"
        val lenStr = vr.optJSONObject("lengthText")?.optString("simpleText").orEmpty()
        val durationSecs = parseHmsDuration(lenStr)
        return Track(
            sourceId = "https://www.youtube.com/watch?v=$vid",
            platform = "youtube",
            title = title,
            artist = artist,
            durationSecs = durationSecs,
            thumbnailUrl = "https://i.ytimg.com/vi/$vid/hqdefault.jpg",
            videoId = vid,
        )
    }

    private fun parseHmsDuration(s: String): Long? {
        val parts = s.trim().split(":").mapNotNull { it.toLongOrNull() }
        return when (parts.size) {
            2 -> parts[0] * 60 + parts[1]
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            else -> null
        }
    }

    private fun searchAudius(query: String, limit: Int): List<Track> {
        val url = "https://api.audius.co/v1/tracks/search?query=${enc(query)}&app_name=GlassWave"
        val req = Request.Builder().url(url).header("User-Agent", "GlassWave/1.0").build()
        val body = http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            resp.body?.string().orEmpty()
        }
        val arr = runCatching { JSONObject(body).optJSONArray("data") }.getOrNull() ?: return emptyList()
        val out = mutableListOf<Track>()
        for (i in 0 until minOf(arr.length(), limit)) {
            val item = arr.optJSONObject(i) ?: continue
            val id = item.optString("id").takeIf { it.isNotBlank() } ?: continue
            val artObj = item.optJSONObject("artwork")
            val thumb = artObj?.optString("480x480")?.takeIf { it.isNotBlank() }
                ?: artObj?.optString("150x150")?.takeIf { it.isNotBlank() }
            out.add(
                Track(
                    sourceId = "audius://$id",
                    platform = "audius",
                    title = item.optString("title", "Untitled"),
                    artist = item.optJSONObject("user")?.optString("name", "Audius Artist") ?: "Audius Artist",
                    durationSecs = item.optLong("duration").takeIf { it > 0 },
                    thumbnailUrl = thumb,
                    audiusId = id,
                )
            )
        }
        return out
    }

    private fun searchBandcamp(query: String, limit: Int): List<Track> {
        val url = "https://bandcamp.com/search?q=${enc(query)}&item_type=t"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/126.0.0.0 Mobile Safari/537.36")
            .build()
        val html = http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            resp.body?.string().orEmpty()
        }
        val out = mutableListOf<Track>()
        val parts = html.split("class=\"searchresult data-search\"").drop(1)
        for (block in parts) {
            if (out.size >= limit) break
            val link = extractBetween(block, "<div class=\"itemurl\">", "</div>")
                ?.let { extractBetween(it, "href=\"", "\"") }
                ?.substringBefore("?")
                ?.takeIf { it.startsWith("http") } ?: continue
            val title = extractBetween(block, "<div class=\"heading\">", "</div>")
                ?.let { decodeHtml(stripTags(it)) }
                ?.takeIf { it.isNotBlank() } ?: continue
            val artist = extractBetween(block, "<div class=\"subhead\">", "</div>")
                ?.let { decodeHtml(stripTags(it)).removePrefix("by ").trim() }
                ?.takeIf { it.isNotBlank() } ?: "Bandcamp Artist"
            val thumb = extractBetween(block, "<div class=\"art\">", "</div>")
                ?.let { extractBetween(it, "src=\"", "\"") }
            out.add(
                Track(
                    sourceId = link,
                    platform = "bandcamp",
                    title = title,
                    artist = artist,
                    thumbnailUrl = thumb,
                )
            )
        }
        return out
    }

    private fun resolveDirectUrl(url: String): List<Track> {
        val vid = extractYouTubeId(url)
        if (vid != null) {
            val cpn = generateCpn()
            for (client in innertubeClients(vid, cpn)) {
                val json = callInnerTube(client) ?: continue
                val vd = json.optJSONObject("videoDetails") ?: continue
                return listOf(
                    Track(
                        sourceId = "https://www.youtube.com/watch?v=$vid",
                        platform = "youtube",
                        title = vd.optString("title", "YouTube Track"),
                        artist = vd.optString("author", "YouTube"),
                        durationSecs = vd.optString("lengthSeconds").toLongOrNull(),
                        thumbnailUrl = "https://i.ytimg.com/vi/$vid/hqdefault.jpg",
                        videoId = vid,
                    )
                )
            }
        }
        return emptyList()
    }

    suspend fun resolveStream(track: Track): ResolvedStream = withContext(Dispatchers.IO) {
        val sid = track.sourceId.trim()
        val audiusId = track.audiusId?.takeIf { it.isNotBlank() }
            ?: sid.removePrefix("audius://").takeIf { sid.startsWith("audius://") }
            ?: sid.removePrefix("audius:").takeIf { sid.startsWith("audius:") }
        if (!audiusId.isNullOrBlank()) {
            return@withContext ResolvedStream(
                streamUrl = "https://api.audius.co/v1/tracks/${enc(audiusId)}/stream?app_name=GlassWave",
                contentType = "audio/mpeg",
                headers = mapOf("User-Agent" to "GlassWave/1.0"),
            )
        }
        if (sid.contains("audius.co/v1/tracks/") && sid.contains("/stream")) {
            return@withContext ResolvedStream(
                streamUrl = sid,
                contentType = "audio/mpeg",
                headers = mapOf("User-Agent" to "GlassWave/1.0"),
            )
        }
        val vid = track.videoId?.takeIf { it.isNotBlank() } ?: extractYouTubeId(sid)
        if (vid != null) {
            return@withContext resolveYouTubeStream(vid)
        }
        if (sid.contains("bandcamp.com", ignoreCase = true)) {
            return@withContext resolveBandcampStream(sid)
        }
        error("Unsupported track source on Android: ${track.platform}")
    }

    private data class InnerTubeClient(
        val name: String,
        val endpoint: String,
        val body: JSONObject,
        val userAgent: String,
    )

    private fun generateCpn(): String {
        val chars = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_"
        return buildString(16) {
            repeat(16) { append(chars[Random.nextInt(chars.length)]) }
        }
    }

    private fun appendCpn(url: String, cpn: String): String =
        if (url.contains("cpn=")) url else if (url.contains("?")) "$url&cpn=$cpn" else "$url?cpn=$cpn"

    private fun innertubeClients(videoId: String, cpn: String): List<InnerTubeClient> = listOf(
        InnerTubeClient(
            name = "ANDROID_2AMB",
            endpoint = "https://youtubei.googleapis.com/youtubei/v1/player?prettyPrint=false",
            body = JSONObject().apply {
                put("videoId", videoId)
                put("cpn", cpn)
                put("params", "2AMB")
                put("contentCheckOk", true)
                put("racyCheckOk", true)
                put("context", JSONObject().put("client", JSONObject().apply {
                    put("clientName", "ANDROID")
                    put("clientVersion", "20.10.38")
                    put("deviceMake", "Google")
                    put("deviceModel", "Pixel 9")
                    put("osName", "Android")
                    put("osVersion", "15")
                    put("androidSdkVersion", 35)
                    put("hl", "en")
                    put("gl", "US")
                }))
            },
            userAgent = "com.google.android.youtube/20.10.38 (Linux; U; Android 15; en_US; Pixel 9 Build/AP4A.250205.002) gzip",
        ),
        InnerTubeClient(
            name = "IOS_2AMB",
            endpoint = "https://youtubei.googleapis.com/youtubei/v1/player?prettyPrint=false",
            body = JSONObject().apply {
                put("videoId", videoId)
                put("cpn", cpn)
                put("params", "2AMB")
                put("contentCheckOk", true)
                put("racyCheckOk", true)
                put("context", JSONObject().put("client", JSONObject().apply {
                    put("clientName", "IOS")
                    put("clientVersion", "21.03.2")
                    put("deviceMake", "Apple")
                    put("deviceModel", "iPhone16,2")
                    put("osName", "iPhone")
                    put("osVersion", "18.7.2")
                    put("hl", "en")
                    put("gl", "US")
                }))
            },
            userAgent = "com.google.ios.youtube/21.03.2 (iPhone16,2; U; CPU iOS 18_7_2 like Mac OS X;)",
        ),
        InnerTubeClient(
            name = "VISIONOS",
            endpoint = "https://youtubei.googleapis.com/youtubei/v1/player?prettyPrint=false",
            body = JSONObject().apply {
                put("videoId", videoId)
                put("cpn", cpn)
                put("contentCheckOk", true)
                put("racyCheckOk", true)
                put("context", JSONObject().put("client", JSONObject().apply {
                    put("clientName", "VISIONOS")
                    put("clientVersion", "1.02")
                    put("osName", "visionOS")
                    put("osVersion", "2.0")
                    put("hl", "en")
                    put("gl", "US")
                }))
            },
            userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15",
        ),
        InnerTubeClient(
            name = "ANDROID_DEFAULT",
            endpoint = "https://youtubei.googleapis.com/youtubei/v1/player?prettyPrint=false",
            body = JSONObject().apply {
                put("videoId", videoId)
                put("cpn", cpn)
                put("contentCheckOk", true)
                put("racyCheckOk", true)
                put("context", JSONObject().put("client", JSONObject().apply {
                    put("clientName", "ANDROID")
                    put("clientVersion", "20.10.38")
                    put("deviceMake", "Google")
                    put("deviceModel", "Pixel 9")
                    put("osName", "Android")
                    put("osVersion", "15")
                    put("androidSdkVersion", 35)
                    put("hl", "en")
                    put("gl", "US")
                }))
            },
            userAgent = "com.google.android.youtube/20.10.38 (Linux; U; Android 15; en_US; Pixel 9 Build/AP4A.250205.002) gzip",
        ),
    )

    private fun callInnerTube(client: InnerTubeClient): JSONObject? {
        val req = Request.Builder()
            .url(client.endpoint)
            .header("User-Agent", client.userAgent)
            .header("Accept", "application/json")
            .post(client.body.toString().toRequestBody(JSON_MEDIA))
            .build()
        return runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                JSONObject(resp.body?.string().orEmpty())
            }
        }.getOrNull()
    }

    private fun probeStreamFullAccess(url: String, ua: String, contentLen: Long?): Boolean {
        val probeStart = when {
            contentLen != null && contentLen > 4096L -> contentLen - 2048L
            contentLen != null -> 0L
            else -> 1_200_000L
        }
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", ua)
            .header("Range", "bytes=$probeStart-${probeStart + 1}")
            .build()
        return runCatching {
            probeHttp.newCall(req).execute().use { resp ->
                when (resp.code) {
                    200, 206 -> true
                    416 -> {
                        val headReq = Request.Builder()
                            .url(url)
                            .header("User-Agent", ua)
                            .header("Range", "bytes=0-1")
                            .build()
                        probeHttp.newCall(headReq).execute().use { r2 -> r2.code == 200 || r2.code == 206 }
                    }
                    else -> false
                }
            }
        }.getOrDefault(false)
    }

    private fun resolveYouTubeStream(videoId: String): ResolvedStream {
        val cpn = generateCpn()
        val errors = mutableListOf<String>()
        var unverifiedFallback: ResolvedStream? = null

        for (client in innertubeClients(videoId, cpn)) {
            val json = callInnerTube(client)
            if (json == null) {
                errors.add("${client.name}: network")
                continue
            }
            val status = json.optJSONObject("playabilityStatus")?.optString("status").orEmpty()
            if (status != "OK") {
                errors.add("${client.name}: $status")
                continue
            }
            val sd = json.optJSONObject("streamingData") ?: continue
            val allFormats = mutableListOf<JSONObject>()
            sd.optJSONArray("adaptiveFormats")?.let { arr ->
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let(allFormats::add)
            }
            sd.optJSONArray("formats")?.let { arr ->
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let(allFormats::add)
            }

            var bestScore = -1L
            var bestUrl: String? = null
            var bestMime: String? = null
            var bestLen: Long? = null

            var bestVideoScore = -1
            var bestVideoUrl: String? = null

            for (fmt in allFormats) {
                val rawUrl = fmt.optString("url").takeIf { it.startsWith("http") } ?: continue
                val mimeRaw = fmt.optString("mimeType").lowercase()
                val baseMime = mimeRaw.substringBefore(";").trim()

                if (baseMime.startsWith("audio/")) {
                    val bitrate = fmt.optLong("bitrate", fmt.optLong("averageBitrate", 0L))
                    val isOriginal = fmt.optJSONObject("audioTrack")?.optBoolean("audioIsDefault", true) ?: true
                    val isDrc = fmt.optString("audioQuality").contains("drc", ignoreCase = true)

                    var score = bitrate
                    if (isOriginal) score += 10_000_000L
                    if (!isDrc) score += 1_000_000L
                    if (baseMime == "audio/mp4") score += 500_000L
                    else if (baseMime == "audio/webm") score += 450_000L

                    if (score > bestScore) {
                        bestScore = score
                        bestUrl = appendCpn(rawUrl, cpn)
                        bestMime = baseMime
                        bestLen = fmt.optString("contentLength").toLongOrNull()
                            ?: fmt.optLong("contentLength").takeIf { it > 0L }
                    }
                } else if (baseMime.startsWith("video/")) {
                    val height = fmt.optInt("height", 0)
                    var vScore = when (height) {
                        in 220..380 -> 130
                        in 140..219 -> 105
                        in 381..480 -> 82
                        in 481..720 -> 40
                        else -> 10
                    }
                    if (baseMime == "video/mp4" && mimeRaw.contains("avc1")) vScore += 45
                    else if (baseMime == "video/mp4") vScore += 20
                    else if (baseMime == "video/webm" && mimeRaw.contains("vp9")) vScore += 15

                    if (vScore > bestVideoScore) {
                        bestVideoScore = vScore
                        bestVideoUrl = appendCpn(rawUrl, cpn)
                    }
                }
            }

            if (bestUrl == null) {
                sd.optJSONArray("formats")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val fmt = arr.optJSONObject(i) ?: continue
                        val rawUrl = fmt.optString("url").takeIf { it.startsWith("http") } ?: continue
                        bestUrl = appendCpn(rawUrl, cpn)
                        bestMime = "video/mp4"
                        bestLen = fmt.optString("contentLength").toLongOrNull()
                        break
                    }
                }
            }

            val url = bestUrl ?: continue
            val resolved = ResolvedStream(
                streamUrl = url,
                contentType = bestMime,
                headers = mapOf("User-Agent" to client.userAgent),
                videoUrl = bestVideoUrl,
                videoHeaders = if (bestVideoUrl != null) mapOf("User-Agent" to client.userAgent) else emptyMap(),
            )
            if (probeStreamFullAccess(url, client.userAgent, bestLen)) {
                return resolved
            }
            errors.add("${client.name}: tail-403")
            if (unverifiedFallback == null) unverifiedFallback = resolved
        }

        unverifiedFallback?.let { return it }
        error("Could not resolve YouTube stream (${errors.joinToString("; ")})")
    }

    private fun resolveBandcampStream(url: String): ResolvedStream {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/126.0.0.0 Mobile Safari/537.36")
            .build()
        val html = http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Bandcamp fetch failed: ${resp.code}")
            resp.body?.string().orEmpty()
        }
        val raw = extractBetween(html, "data-tralbum=\"", "\"")
            ?: error("No Bandcamp stream metadata found")
        val json = JSONObject(decodeHtml(raw))
        val streamUrl = json.optJSONArray("trackinfo")
            ?.optJSONObject(0)
            ?.optJSONObject("file")
            ?.optString("mp3-128")
            ?.takeIf { it.startsWith("http") }
            ?: error("No free Bandcamp stream available")
        return ResolvedStream(streamUrl, "audio/mpeg", mapOf("User-Agent" to "GlassWave/1.0"))
    }

    suspend fun fetchTrendingTracks(limit: Int = 10): List<Track> = withContext(Dispatchers.IO) {
        val url = "https://api.audius.co/v1/tracks/trending?limit=$limit&app_name=GlassWave"
        val req = Request.Builder().url(url).header("User-Agent", "GlassWave/1.0").build()
        val body = runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use ""
                resp.body?.string().orEmpty()
            }
        }.getOrDefault("")
        val arr = runCatching { JSONObject(body).optJSONArray("data") }.getOrNull() ?: return@withContext emptyList()
        val out = mutableListOf<Track>()
        for (i in 0 until minOf(arr.length(), limit)) {
            val item = arr.optJSONObject(i) ?: continue
            val id = item.optString("id").takeIf { it.isNotBlank() } ?: continue
            val artObj = item.optJSONObject("artwork")
            val thumb = artObj?.optString("480x480")?.takeIf { it.isNotBlank() }
                ?: artObj?.optString("150x150")?.takeIf { it.isNotBlank() }
            out.add(
                Track(
                    sourceId = "audius://$id",
                    platform = "audius",
                    title = item.optString("title", "Untitled"),
                    artist = item.optJSONObject("user")?.optString("name", "Audius Artist") ?: "Audius Artist",
                    durationSecs = item.optLong("duration").takeIf { it > 0 },
                    thumbnailUrl = thumb,
                    audiusId = id,
                )
            )
        }
        out
    }

    /**
     * Fetches similar tracks for Spotify-style Autoplay Radio when the queue finishes.
     * Uses YouTube InnerTube `/next` RD Radio Mix first, falling back to artist/similar search.
     */
    suspend fun fetchSimilarTracks(
        seed: Track,
        excludeSourceIds: Set<String>,
        limit: Int = 8,
    ): List<Track> = withContext(Dispatchers.IO) {
        val seenIds = excludeSourceIds.toMutableSet()
        seenIds.add(seed.sourceId)
        val seenTitles = mutableSetOf(cleanSongTitle(seed.title).lowercase())
        val out = mutableListOf<Track>()

        val vid = seed.videoId?.takeIf { it.isNotBlank() } ?: extractYouTubeId(seed.sourceId)
        if (vid != null) {
            runCatching {
                val body = JSONObject().apply {
                    put("videoId", vid)
                    put("playlistId", "RD$vid")
                    put("context", JSONObject().put("client", JSONObject().apply {
                        put("clientName", "WEB")
                        put("clientVersion", "2.20250201.00.00")
                        put("hl", "en")
                        put("gl", "US")
                    }))
                }
                val req = Request.Builder()
                    .url("https://www.youtube.com/youtubei/v1/next?prettyPrint=false")
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/126.0.0.0 Safari/537.36")
                    .header("Accept", "application/json")
                    .post(body.toString().toRequestBody(JSON_MEDIA))
                    .build()
                val json = http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) null else JSONObject(resp.body?.string().orEmpty())
                }
                if (json != null) {
                    collectRadioRenderers(json, limit, seenIds, seenTitles, out)
                }
            }
        }

        if (out.size < 3) {
            val cleanArtist = cleanArtistName(seed.artist)
            val fallbackQuery = if (cleanArtist.isNotBlank() && !cleanArtist.equals("YouTube", true)) {
                "$cleanArtist songs mix"
            } else {
                "${cleanSongTitle(seed.title)} similar songs"
            }
            val candidates = runCatching {
                if (seed.platform == "audius") searchAudius(cleanArtist.ifBlank { seed.title }, limit + 4)
                else searchYouTube(fallbackQuery, limit + 6)
            }.getOrDefault(emptyList())

            for (t in candidates) {
                if (out.size >= limit) break
                val normTitle = cleanSongTitle(t.title).lowercase()
                if (t.sourceId in seenIds || normTitle in seenTitles) continue
                seenIds.add(t.sourceId)
                seenTitles.add(normTitle)
                out.add(t)
            }
        }
        out
    }

    private fun collectRadioRenderers(
        node: Any?,
        limit: Int,
        seenIds: MutableSet<String>,
        seenTitles: MutableSet<String>,
        out: MutableList<Track>,
    ) {
        if (out.size >= limit || node == null) return
        when (node) {
            is JSONObject -> {
                if (node.has("playlistPanelVideoRenderer")) {
                    parseRadioVideoRenderer(node.optJSONObject("playlistPanelVideoRenderer"))?.let { t ->
                        val normTitle = cleanSongTitle(t.title).lowercase()
                        if (t.sourceId !in seenIds && normTitle !in seenTitles) {
                            seenIds.add(t.sourceId)
                            seenTitles.add(normTitle)
                            out.add(t)
                        }
                    }
                    return
                }
                if (node.has("compactVideoRenderer")) {
                    parseRadioVideoRenderer(node.optJSONObject("compactVideoRenderer"))?.let { t ->
                        val normTitle = cleanSongTitle(t.title).lowercase()
                        if (t.sourceId !in seenIds && normTitle !in seenTitles) {
                            seenIds.add(t.sourceId)
                            seenTitles.add(normTitle)
                            out.add(t)
                        }
                    }
                    return
                }
                val keys = node.keys()
                while (keys.hasNext() && out.size < limit) {
                    collectRadioRenderers(node.opt(keys.next()), limit, seenIds, seenTitles, out)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    if (out.size >= limit) break
                    collectRadioRenderers(node.opt(i), limit, seenIds, seenTitles, out)
                }
            }
        }
    }

    private fun parseRadioVideoRenderer(vr: JSONObject?): Track? {
        vr ?: return null
        val vid = vr.optString("videoId").takeIf { it.isNotBlank() } ?: return null
        val title = vr.optJSONObject("title")?.optString("simpleText")?.takeIf { it.isNotBlank() }
            ?: vr.optJSONObject("title")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")?.takeIf { it.isNotBlank() }
            ?: return null
        val artist = vr.optJSONObject("shortBylineText")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")
            ?: vr.optJSONObject("longBylineText")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")
            ?: "YouTube"
        val lenStr = vr.optJSONObject("lengthText")?.optString("simpleText").orEmpty()
        val dur = parseHmsDuration(lenStr)
        // Skip full 1-hour mixes/streams in radio autoplay
        if (dur != null && dur > 660L) return null
        return Track(
            sourceId = "https://www.youtube.com/watch?v=$vid",
            platform = "youtube",
            title = title,
            artist = artist,
            durationSecs = dur,
            thumbnailUrl = "https://i.ytimg.com/vi/$vid/hqdefault.jpg",
            videoId = vid,
        )
    }

    suspend fun fetchLyrics(
        artist: String,
        title: String,
        durationSecs: Long? = null,
    ): List<LyricLine> = withContext(Dispatchers.IO) {
        val cleanTitle = cleanSongTitle(title)
        val cleanArt = cleanArtistName(artist)

        val splitSeparators = listOf(" - ", " – ", " — ", " | ")
        var resolvedArtist = cleanArt
        var resolvedTitle = cleanTitle
        for (sep in splitSeparators) {
            val idx = cleanTitle.indexOf(sep)
            if (idx > 0) {
                resolvedArtist = cleanArtistName(cleanTitle.substring(0, idx))
                resolvedTitle = cleanSongTitle(cleanTitle.substring(idx + sep.length))
                break
            }
        }

        val primaryArtist = resolvedArtist
            .split(Regex("\\s*(?:,|&| x | and | feat\\.? | ft\\.? )\\s*", RegexOption.IGNORE_CASE))
            .firstOrNull()?.trim().orEmpty().ifBlank { resolvedArtist }

        // 1. Exact LRCLIB /api/get with duration (accept immediately ONLY if syncedLyrics is returned!)
        var fallbackPlain: String? = null
        val exactCandidates = buildList {
            if (resolvedArtist.isNotBlank() && resolvedTitle.isNotBlank()) add(resolvedArtist to resolvedTitle)
            if (primaryArtist.isNotBlank() && primaryArtist != resolvedArtist && resolvedTitle.isNotBlank()) {
                add(primaryArtist to resolvedTitle)
            }
        }

        for ((art, trk) in exactCandidates) {
            val durParam = if (durationSecs != null && durationSecs > 0L) "&duration=$durationSecs" else ""
            val getUrl = "https://lrclib.net/api/get?artist_name=${enc(art)}&track_name=${enc(trk)}$durParam"
            val obj = runCatching {
                val req = Request.Builder().url(getUrl).header("User-Agent", "GlassWave/1.0").build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) null else JSONObject(resp.body?.string().orEmpty())
                }
            }.getOrNull() ?: continue

            val synced = obj.optString("syncedLyrics").takeIf { it.isNotBlank() && it != "null" }
            if (synced != null) {
                return@withContext parseLrc(synced)
            }
            if (fallbackPlain == null) {
                fallbackPlain = obj.optString("plainLyrics").takeIf { it.isNotBlank() && it != "null" }
            }
        }

        // 2. Smart LRCLIB /api/search scored by synced availability + closest duration + title/artist match
        val searchQueries = linkedSetOf<String>().apply {
            if (resolvedArtist.isNotBlank() && resolvedTitle.isNotBlank()) add("$resolvedArtist $resolvedTitle")
            if (primaryArtist.isNotBlank() && resolvedTitle.isNotBlank()) add("$primaryArtist $resolvedTitle")
            if (resolvedTitle.isNotBlank()) add(resolvedTitle)
        }

        var bestSynced: String? = null
        var bestSyncedScore = Int.MIN_VALUE

        for (q in searchQueries) {
            val searchUrl = "https://lrclib.net/api/search?q=${enc(q)}"
            val arr = runCatching {
                val req = Request.Builder().url(searchUrl).header("User-Agent", "GlassWave/1.0").build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) null else JSONArray(resp.body?.string().orEmpty())
                }
            }.getOrNull() ?: continue

            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val synced = obj.optString("syncedLyrics").takeIf { it.isNotBlank() && it != "null" }
                val plain = obj.optString("plainLyrics").takeIf { it.isNotBlank() && it != "null" }
                if (synced == null) {
                    if (fallbackPlain == null && plain != null) fallbackPlain = plain
                    continue
                }

                val candTitle = obj.optString("trackName").lowercase()
                val candArtist = obj.optString("artistName").lowercase()
                val candDur = obj.optDouble("duration", -1.0)

                var score = 100
                if (durationSecs != null && durationSecs > 0L && candDur > 0.0) {
                    val diff = kotlin.math.abs(candDur - durationSecs.toDouble())
                    score += when {
                        diff <= 2.5 -> 600
                        diff <= 6.0 -> 450
                        diff <= 14.0 -> 250
                        diff <= 25.0 -> 80
                        else -> -250
                    }
                }
                val wantTitle = resolvedTitle.lowercase()
                val wantArt = primaryArtist.lowercase()
                if (wantTitle.isNotBlank() && (candTitle == wantTitle || candTitle.contains(wantTitle) || wantTitle.contains(candTitle))) {
                    score += 220
                }
                if (wantArt.isNotBlank() && (candArtist.contains(wantArt) || wantArt.contains(candArtist))) {
                    score += 180
                }
                if (score > bestSyncedScore) {
                    bestSyncedScore = score
                    bestSynced = synced
                }
            }

            // Stop early if we found a high-confidence duration-matched synced lyric
            if (bestSynced != null && bestSyncedScore >= 550) break
        }

        val chosen = bestSynced ?: fallbackPlain ?: return@withContext emptyList()
        parseLrc(chosen)
    }

    private fun cleanArtistName(artist: String): String {
        return artist
            .replace(Regex("\\s*-\\s*Topic$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("VEVO$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+Official$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun cleanSongTitle(title: String): String {
        return title
            .replace(
                Regex(
                    "\\s*[\\[(][^\\])]*(official|video|audio|lyrics|lyric|hd|4k|mv|visuali[sz]er|remix|remaster|live|feat\\.?|ft\\.?|prod\\.?|music video|color coded)[^\\])]*[\\])]",
                    RegexOption.IGNORE_CASE,
                ),
                "",
            )
            .replace(Regex("\\s+(?:feat\\.?|ft\\.?)\\s+.*$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun parseLrc(raw: String): List<LyricLine> {
        val tagRegex = Regex("\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?]")
        val offsetRegex = Regex("^\\[offset:([+-]?\\d+)]$", RegexOption.IGNORE_CASE)
        var offsetSecs = 0f
        val lines = mutableListOf<LyricLine>()

        for (line in raw.lines()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val offsetMatch = offsetRegex.matchEntire(trimmed)
            if (offsetMatch != null) {
                offsetSecs = (offsetMatch.groupValues[1].toFloatOrNull() ?: 0f) / 1000f
                continue
            }
            val matches = tagRegex.findAll(trimmed).toList()
            if (matches.isNotEmpty()) {
                val text = tagRegex.replace(trimmed, "").trim()
                if (text.isEmpty()) continue
                for (m in matches) {
                    val mins = m.groupValues[1].toFloatOrNull() ?: 0f
                    val secs = m.groupValues[2].toFloatOrNull() ?: 0f
                    val fracStr = m.groupValues[3]
                    val frac = when (fracStr.length) {
                        1 -> (fracStr.toFloatOrNull() ?: 0f) / 10f
                        2 -> (fracStr.toFloatOrNull() ?: 0f) / 100f
                        3 -> (fracStr.toFloatOrNull() ?: 0f) / 1000f
                        else -> 0f
                    }
                    val t = (mins * 60f + secs + frac - offsetSecs).coerceAtLeast(0f)
                    lines.add(LyricLine(t, text))
                }
            } else if (!trimmed.startsWith("[")) {
                lines.add(LyricLine(null, trimmed))
            }
        }
        return if (lines.any { it.timeSecs != null }) {
            lines.sortedBy { it.timeSecs ?: Float.MAX_VALUE }
        } else {
            lines
        }
    }

    fun extractYouTubeId(input: String): String? {
        val s = input.trim()
        if (s.length == 11 && s.all { it.isLetterOrDigit() || it == '-' || it == '_' }) return s
        val regexes = listOf(
            Regex("[?&]v=([a-zA-Z0-9_-]{6,20})"),
            Regex("youtu\\.be/([a-zA-Z0-9_-]{6,20})"),
            Regex("youtube\\.com/(?:shorts|embed|live)/([a-zA-Z0-9_-]{6,20})"),
            Regex("^(?:youtube|yt):(?://)?([a-zA-Z0-9_-]{6,20})$", RegexOption.IGNORE_CASE),
        )
        for (r in regexes) {
            r.find(s)?.groupValues?.getOrNull(1)?.let { return it }
        }
        return null
    }

    private fun extractBetween(haystack: String, start: String, end: String): String? {
        val i = haystack.indexOf(start)
        if (i < 0) return null
        val from = i + start.length
        val j = haystack.indexOf(end, from)
        if (j < 0) return null
        return haystack.substring(from, j)
    }

    private fun stripTags(input: String): String =
        input.replace(Regex("<[^>]+>"), "").trim()

    private fun decodeHtml(input: String): String = input
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
}
