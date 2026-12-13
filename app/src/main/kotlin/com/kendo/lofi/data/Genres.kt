package com.kendo.lofi.data

import android.content.Context
import com.kendo.lofi.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Género y moods de una canción. */
data class TrackMood(
    val genre: String,
    val moods: List<String>,
)

/**
 * Género y mood de lo que suena con las etiquetas de Last.fm, como lofi de terminal
 * (moods.py `classify` + genres.py `lookup`). Las etiquetas se guardan por canción.
 */
object Genres {
    const val UNKNOWN = "Sin clasificar"
    private const val CACHE_FILE = "lofi_track_tags.json"

    // Mood → adjetivos de Last.fm que lo dicen explícitamente (peso completo)
    private val moodWords =
        mapOf(
            "Chill" to listOf("chill", "chillout", "relax", "relaxing", "mellow", "calm", "smooth", "dreamy", "chillhop"),
            "Energía" to listOf("energetic", "upbeat", "party", "workout", "hype", "fun", "driving"),
            "Melancolía" to
                listOf(
                    "sad", "melancholic", "melancholy", "depressing", "emotional", "heartbreak",
                    "lonely", "nostalgic", "nostalgia", "bittersweet",
                ),
            "Oscuro" to listOf("dark", "aggressive", "heavy", "brooding"),
            "Concentración" to listOf("instrumental", "study", "focus"),
            "Buen rollo" to listOf("happy", "feel good", "feelgood", "summer", "sunny", "uplifting", "groovy"),
            "Romántico" to listOf("love", "romantic", "sexy", "love songs", "sensual"),
        )

    // Género → moods con los que suele sonar (peso reducido)
    private val genreMoods =
        mapOf(
            "Chill" to
                listOf(
                    "lo-fi", "lofi", "jazz rap", "abstract hip hop", "instrumental hip hop", "lo-fi hip hop", "jazz hop",
                    "jazzhop", "lounge", "trip-hop", "trip hop", "chillwave", "bedroom pop", "dream pop", "alternative rnb",
                    "neo-soul", "bossa nova", "city pop", "vaporwave", "downtempo", "folk", "indie folk", "acoustic", "indie pop",
                ),
            "Energía" to
                listOf(
                    "rock", "indie rock", "alternative rock", "alternative", "hard rock", "classic rock", "garage rock",
                    "stoner rock", "punk", "punk rock", "hardcore", "trap", "hardcore hip hop", "drum and bass", "techno",
                    "gabber", "house", "dance", "edm", "electro", "synthpop", "new wave", "rock en espanol", "rock argentino",
                    "rock chileno", "blues rock", "math rock", "maidcore", "nu metal", "disco",
                ),
            "Melancolía" to
                listOf(
                    "shoegaze", "dream pop", "post-punk", "coldwave", "cold wave", "slowcore", "emo", "midwest emo",
                    "sadcore", "indie folk", "grunge", "singer-songwriter", "blues", "russian post-punk", "soviet wave",
                ),
            "Oscuro" to
                listOf(
                    "darkwave", "gothic", "gothic rock", "goth", "metal", "nu metal", "stoner metal", "doom", "doom metal",
                    "sludge", "industrial", "coldwave", "post-punk", "progressive metal",
                ),
            "Concentración" to
                listOf(
                    "post-rock", "math rock", "ambient", "soundtrack", "video game music", "ost", "classical", "jazz",
                    "lo-fi", "piano", "experimental", "progressive rock", "psychedelic", "electronic", "idm",
                ),
            "Buen rollo" to
                listOf(
                    "soul", "funk", "disco", "motown", "northern soul", "pop", "indie pop", "city pop", "reggae", "latin",
                    "70s", "art pop", "vocaloid", "neo-soul",
                ),
            "Romántico" to listOf("rnb", "r&b", "alternative rnb", "neo-soul", "slow jams", "soul"),
            "Soundtracks & Juegos" to
                listOf(
                    "soundtrack", "video game music", "video game", "ost", "game", "anime", "videogame",
                    "game soundtrack", "score", "chiptune",
                ),
            "Rap & Beats" to
                listOf(
                    "hip-hop", "hip hop", "rap", "underground hip-hop", "underground hip hop", "jazz rap", "jazz hop",
                    "abstract hip hop", "boom bap", "east coast rap", "east coast hip hop", "west coast hip hop",
                    "conscious hip hop", "experimental hip hop", "hardcore hip hop", "pop rap", "cloud rap", "trap rap",
                    "turntablism", "instrumental hip hop", "lo-fi hip hop", "alternative hip hop",
                ),
        )
    private const val GENRE_WEIGHT = 0.6

    // Etiquetas que no dicen nada del género
    private val junk =
        Regex(
            "seen live|favou?rite|albums i own|my |under \\d|spotify|check out|awesome|beautiful|" +
                "amazing|cool|good|best|^\\d+s?$|male vocalists|female vocalists|vocal|cover|^usa?$|" +
                "american|british|russian|japanese|belarus|polish|english|^uk$|norway|norwegian|chile|" +
                "argentina|mexic|canad|french|spanish|german|swedish|brazil|korean|^wsum|radio|" +
                "moonbase alpha|dectalk|utau|mashup|^ai$|meme",
        )

    // Adjetivos de mood: nunca cuentan como género
    private val moodOnly = moodWords.values.flatten().toSet() + setOf("game")

    // Mismo género escrito de varias formas en Last.fm
    private val aliases =
        mapOf(
            "Hip Hop" to "Hip-Hop", "Rap" to "Hip-Hop", "Rnb" to "R&B", "R&B" to "R&B", "Alternative Rnb" to "R&B",
            "Lofi" to "Lo-Fi", "Indie" to "Indie Rock", "Alternative" to "Alternative Rock", "Electronica" to "Electronic",
            "Soviet Wave" to "Post-Punk", "Coldwave" to "Post-Punk", "Cold Wave" to "Post-Punk",
        )

    private val mutex = Mutex()
    private var cache: JSONObject? = null

    private val apiKey get() = BuildConfig.LASTFM_API_KEY

    fun classify(tags: List<Pair<String, Int>>): TrackMood {
        val genre = tags.firstOrNull { (name, _) -> name !in moodOnly && !junk.containsMatchIn(name) }?.first
        val scores = mutableMapOf<String, Double>()
        for ((name, count) in tags) {
            val weight = maxOf(count, 5).toDouble()
            moodWords.forEach { (mood, words) -> if (name in words) scores.merge(mood, weight, Double::plus) }
            genreMoods.forEach { (mood, genres) -> if (name in genres) scores.merge(mood, weight * GENRE_WEIGHT, Double::plus) }
        }
        val ranked = scores.entries.sortedByDescending { it.value }.take(2)
        val moods = ranked.filter { it.value >= 15 && it.value >= ranked.first().value * 0.5 }.map { it.key }
        return TrackMood(normalize(genre?.titleCase() ?: UNKNOWN), moods)
    }

    fun normalize(genre: String): String {
        val g = genre.replace(" (cover)", "").replace(" (AI cover)", "")
        return aliases[g] ?: g
    }

    /** Género y moods de una canción (Last.fm, con caché por artista + título). */
    suspend fun lookup(
        context: Context,
        artist: String,
        title: String,
    ): TrackMood =
        withContext(Dispatchers.IO) {
            if (apiKey.isBlank() || title.isBlank()) return@withContext TrackMood(UNKNOWN, emptyList())
            classify(tagsFor(context, artist, title))
        }

    private suspend fun tagsFor(
        context: Context,
        artist: String,
        title: String,
    ): List<Pair<String, Int>> {
        val key = "$artist\u001f$title".lowercase()
        mutex.withLock { load(context).optJSONArray(key)?.let { if (it.length() > 0) return decode(it) } }
        val candidates =
            buildList {
                add(artist to title)
                if (", " in artist) add(artist.substringBefore(", ") to title)
                if (" - " in title) add(title.substringBefore(" - ").trim() to title.substringAfter(" - ").trim())
            }
        var tags = emptyList<Pair<String, Int>>()
        for ((a, t) in candidates) {
            tags = topTags("track.gettoptags", "artist" to a, "track" to t)
            if (tags.isNotEmpty()) break
        }
        if (tags.isEmpty()) {
            for ((a, _) in candidates) {
                tags = topTags("artist.gettoptags", "artist" to a).map { (n, c) -> n to c / 2 }
                if (tags.isNotEmpty()) break
            }
        }
        tags = tags.take(15)
        mutex.withLock {
            val json = load(context)
            json.put(key, JSONArray(tags.map { JSONArray().put(it.first).put(it.second) }))
            runCatching { File(context.filesDir, CACHE_FILE).writeText(json.toString()) }
        }
        return tags
    }

    private fun load(context: Context): JSONObject =
        cache ?: runCatching { JSONObject(File(context.filesDir, CACHE_FILE).readText()) }.getOrDefault(JSONObject()).also { cache = it }

    private fun decode(array: JSONArray) = List(array.length()) { array.getJSONArray(it).let { t -> t.getString(0) to t.getInt(1) } }

    private fun topTags(
        method: String,
        vararg params: Pair<String, String>,
    ): List<Pair<String, Int>> =
        runCatching {
            val query =
                params.joinToString("") { (k, v) -> "&$k=" + URLEncoder.encode(v, "UTF-8") }
            val url = URL("https://ws.audioscrobbler.com/2.0/?method=$method&api_key=$apiKey&format=json&autocorrect=1$query")
            val connection = url.openConnection() as HttpURLConnection
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            try {
                val tags = JSONObject(connection.inputStream.bufferedReader().readText()).optJSONObject("toptags")?.optJSONArray("tag") ?: return@runCatching emptyList()
                List(tags.length()) { tags.getJSONObject(it) }
                    .mapNotNull { t -> t.optString("name").lowercase().trim().takeIf(String::isNotEmpty)?.let { it to t.optInt("count") } }
            } finally {
                connection.disconnect()
            }
        }.onFailure {
            // 404 (FileNotFound) = Last.fm no conoce ese artista o canción: es normal, no es un error
            if (it is java.io.FileNotFoundException) Timber.d("Last.fm sin etiquetas para esa búsqueda") else Timber.w("Last.fm: no se pudieron leer etiquetas (%s)", it.javaClass.simpleName)
        }.getOrDefault(emptyList())

    private fun String.titleCase() = split(" ").joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
}
