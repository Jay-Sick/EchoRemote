package com.example.echoremote

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Bluetooth on this ROM doesn't pass album art from the phone, so look it up online
 * from the song title and artist. Several free services are tried in order until one
 * finds a cover. None need an account or key. Must be called off the main thread.
 */
object ArtworkLookup {

    private const val USER_AGENT = "EchoRemote/1.0 (personal Echo Show music remote)"

    /** A found cover and the name of the service it came from. */
    class Result(val bitmap: Bitmap, val source: String)

    /** Tried top to bottom; the first one that returns an image wins. */
    private val sources: List<Pair<String, (Query) -> String?>> = listOf(
        "Apple Music" to ::itunes,
        "MusicBrainz" to ::musicBrainz,
        "Deezer" to ::deezer
    )

    class Query(val title: String, val artist: String?) {
        val cleanTitle: String = title
            .replace(Regex("""\s*[(\[].*?[)\]]"""), "")   // "(Remastered 2011)", "[Official Video]"
            .replace(Regex("""\s+-\s+.*$"""), "")          // " - Live", " - Radio Edit"
            .replace(Regex("""(?i)\s+(feat\.?|ft\.?)\s+.*$"""), "")
            .trim()
            .ifBlank { title }
        val cleanArtist: String? = artist
            ?.replace(Regex("""(?i)(\s*,|\s+&|\s+feat\.?|\s+ft\.?|\s+x)\s+.*$"""), "") // first artist only
            ?.removeSuffix(" - Topic")                                     // YouTube auto channels
            ?.trim()
            ?.takeIf { it.isNotBlank() }
    }

    private val cache = object : LinkedHashMap<String, Result?>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Result?>?) = size > 30
    }

    fun find(title: String, artist: String?): Result? {
        val key = "$title|${artist.orEmpty()}".lowercase()
        synchronized(cache) {
            if (cache.containsKey(key)) return cache[key]
        }
        val query = Query(title, artist)
        var result: Result? = null
        for ((name, source) in sources) {
            val imageUrl = runCatching { source(query) }.getOrNull() ?: continue
            val bitmap = runCatching { download(imageUrl) }.getOrNull()
            if (bitmap != null) {
                result = Result(bitmap, name)
                break
            }
        }
        synchronized(cache) { cache[key] = result }
        return result
    }

    // ---- Sources ----

    /** Apple iTunes Search. */
    private fun itunes(q: Query): String? {
        val term = listOfNotNull(q.cleanArtist, q.cleanTitle).joinToString(" ")
        val json = getJson("https://itunes.apple.com/search?media=music&entity=song&limit=1&term=${enc(term)}")
            ?: return null
        val results = json.optJSONArray("results") ?: return null
        if (results.length() == 0) return null
        val small = results.getJSONObject(0).optString("artworkUrl100").takeIf { it.isNotBlank() } ?: return null
        return small.replace("100x100bb", "600x600bb")
    }

    /** Deezer search: exact artist + track first, then a looser search. */
    private fun deezer(q: Query): String? {
        val queries = buildList {
            if (q.cleanArtist != null) add("artist:\"${q.cleanArtist}\" track:\"${q.cleanTitle}\"")
            add(listOfNotNull(q.cleanArtist, q.cleanTitle).joinToString(" "))
        }
        for (term in queries) {
            val json = getJson("https://api.deezer.com/search?limit=1&q=${enc(term)}") ?: continue
            val data = json.optJSONArray("data") ?: continue
            if (data.length() == 0) continue
            val album = data.getJSONObject(0).optJSONObject("album") ?: continue
            val cover = album.optString("cover_xl").ifBlank { album.optString("cover_big") }
            if (cover.isNotBlank()) return cover
        }
        return null
    }

    /** MusicBrainz finds the release, Cover Art Archive has the image. Good for obscure music. */
    private fun musicBrainz(q: Query): String? {
        val lucene = buildString {
            append("recording:\"").append(q.cleanTitle.replace("\"", "")).append('"')
            if (q.cleanArtist != null) append(" AND artist:\"").append(q.cleanArtist.replace("\"", "")).append('"')
        }
        val json = getJson("https://musicbrainz.org/ws/2/recording/?fmt=json&limit=5&query=${enc(lucene)}")
            ?: return null
        val recordings = json.optJSONArray("recordings") ?: return null

        // Collect a few candidate releases and return the first that actually has front art.
        var checked = 0
        for (i in 0 until recordings.length()) {
            val releases = recordings.getJSONObject(i).optJSONArray("releases") ?: continue
            for (j in 0 until releases.length()) {
                val id = releases.getJSONObject(j).optString("id").takeIf { it.isNotBlank() } ?: continue
                val url = "https://coverartarchive.org/release/$id/front-500"
                if (exists(url)) return url
                if (++checked >= 4) return null
            }
        }
        return null
    }

    // ---- HTTP helpers ----

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 8_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json, image/*")
        }

    private fun getBytes(url: String): ByteArray? {
        var current = url
        // Follow up to 3 redirects manually (Cover Art Archive redirects to archive.org).
        repeat(4) {
            val conn = open(current)
            try {
                val code = conn.responseCode
                if (code in 300..399) {
                    current = conn.getHeaderField("Location") ?: return null
                    return@repeat
                }
                return if (code == 200) conn.inputStream.use { it.readBytes() } else null
            } finally {
                conn.disconnect()
            }
        }
        return null
    }

    private fun getJson(url: String): JSONObject? =
        getBytes(url)?.let { JSONObject(it.toString(Charsets.UTF_8)) }

    private fun exists(url: String): Boolean {
        val conn = open(url)
        return try {
            conn.requestMethod = "HEAD"
            conn.responseCode in 200..399
        } catch (e: Exception) {
            false
        } finally {
            conn.disconnect()
        }
    }

    private fun download(url: String): Bitmap? {
        val bytes = getBytes(url) ?: return null
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }
}
