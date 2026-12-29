package local.phonent

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.text.Html
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import org.json.JSONObject

/** Looks things up in open sources: Open-Meteo, Google News and Wikipedia. Only the search words leave the phone. */
object Web {
    enum class Mode(val label: String, val about: String) {
        ASK("Web: ask", "Ask me before every search"),
        ON("Web: on", "Search by itself on Wi-Fi, ask on mobile data"),
        OFF("Web: off", "Never go online"),
    }
    class Found(val text: String, val sources: String)

    private val pool = Executors.newFixedThreadPool(4)
    private val extracts = Executors.newFixedThreadPool(4)
    private fun prefs(c: Context) = c.getSharedPreferences("web", 0)
    fun mode(c: Context) = Mode.entries[prefs(c).getInt("mode", 0)]
    fun mode(c: Context, m: Mode) = prefs(c).edit().putInt("mode", m.ordinal).apply()

    private fun network(c: Context) = c.getSystemService(ConnectivityManager::class.java).run { getNetworkCapabilities(activeNetwork) }
    fun online(c: Context) = network(c)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    fun free(c: Context) = network(c)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true

    private val times = mapOf(
        "en" to "today|tonight|tomorrow|yesterday|now|right now|this morning|this evening|this week|this weekend|next week",
        "fr" to "aujourd'hui|aujourdhui|demain|hier|maintenant|ce matin|ce soir|cette nuit|cette semaine|ce week-end|la semaine prochaine",
        "ar" to "اليوم|غدا|غد|امس|الان|الليلة|هذا الصباح|هذا المساء|هذا الاسبوع|الاسبوع القادم",
        "es" to "hoy|manana|ayer|ahora|esta manana|esta noche|esta tarde|esta semana|este fin de semana|la semana que viene"
    ).mapValues { it.value.split('|') }

    /** The prompt, test intercept and browser link must all see the same search. */
    internal fun query(query: String, kind: String, place: String): String {
        val time = Instant.fold(query.trim().trimEnd('?', '؟', '.', '!'))
        val language = if (time.isEmpty()) Words.language else times.entries.firstOrNull { time in it.value }?.key ?: return query
        val topic = when (language) {
            "fr" -> when (kind) { "weather" -> "météo"; "news" -> "actualités"; else -> "informations" }
            "ar" -> when (kind) { "weather" -> "طقس"; "news" -> "أخبار"; else -> "معلومات" }
            "es" -> when (kind) { "weather" -> "clima"; "news" -> "noticias"; else -> "información" }
            else -> kind
        }
        return listOf(topic, place.trim(), query.trim()).filter { it.isNotEmpty() }.joinToString(" ")
    }

    // Prices and scores also arrive as "facts". Don't give the model a chance to guess them.
    private val live = Regex("(?<![\\p{L}\\d])(?:weather|forecast|temperature|news|prices?|costs?|how much|scores?|results?|latest|current(?:ly)?|live|exchange rates?|stocks?|traffic|opening hours|" +
        "meteo|previsions?|actualites?|nouvelles|prix|tarifs?|coute|cours|resultats?|actuel(?:le)?s?|derniers?|dernieres?|" +
        "clima|tiempo|pronostico|noticias|precios?|cuesta|cotizacion|marcador|resultados?|actual(?:es)?|ultim[oa]s?|" +
        "(?:ال)?(?:طقس|جو|حرارة|اخبار|سعر|اسعار|تكلفة|نتيجة|نتائج|اخر|حاليا)|${times.values.flatten().joinToString("|")})(?![\\p{L}\\d])")

    internal const val NO_MODEL = "I didn't check online and couldn't get a model answer; choose a model or reconnect your computer and try again."

    internal fun unchecked(question: String, kind: String, query: String, answer: () -> String?): String {
        val needsWeb = "I didn't check online, so I can't verify that, but I can search when you ask again."
        if (kind != "facts" || live.containsMatchIn(Instant.fold("$question $query"))) return needsWeb
        val text = answer()?.trim().orEmpty()
        if (text.isEmpty()) return NO_MODEL
        if (text.contains("NEEDS_WEB", true) || typed(text) != null) return needsWeb
        return "I didn't check online.\n\n$text"
    }

    private val notPlaces = (times.values.flatten() + "weather|forecast|meteo|clima|tiempo|pronostico|طقس|الطقس|today|tomorrow|tonight|now|this week".split('|'))
        .map { it.split(' ') }.sortedByDescending { it.size }

    /** The place in a weather question, or nothing when it only says when. */
    internal fun spot(query: String, place: String): String {
        val said = place.ifBlank { Regex("\\b(?:in|at|à|a|en)\\s+(.+)", RegexOption.IGNORE_CASE).find(query)?.groupValues?.get(1) ?: query }
        val words = said.split(Regex("[\\s?؟!,]+")).filter { it.isNotEmpty() }.toMutableList()
        for (phrase in notPlaces) {
            var at = 0
            while (at + phrase.size <= words.size) if (words.subList(at, at + phrase.size).map(Instant::fold) == phrase) repeat(phrase.size) { words.removeAt(at) } else at++
        }
        return words.joinToString(" ")
    }

    fun search(query: String, kind: String, place: String, home: String = ""): Found {
        if (kind == "weather") return weather(spot(query, place).ifEmpty { home })
        val language = Locale.getDefault().language
        val news = pool.submit<String> { news(query, if (kind == "news") 8 else 4) }
        val facts = if (kind == "news") null else pool.submit<String> { facts(query, "en").ifEmpty { if (language == "en") "" else facts(query, language) } }
        val found = listOf("Wikipedia" to facts.result(), "Google News" to news.result()).filter { it.second.isNotBlank() }
        check(found.isNotEmpty()) { "nothing was found" }
        return Found(found.joinToString("\n\n") { "${it.first}:\n${it.second}" }, found.joinToString { it.first })
    }

    private fun Future<String>?.result() = runCatching { this?.get(8, TimeUnit.SECONDS) }.getOrNull() ?: ""

    private fun get(url: String, hops: Int = 3): String = (URL(url).openConnection() as javax.net.ssl.HttpsURLConnection).run {
        instanceFollowRedirects = false
        connectTimeout = 4000
        readTimeout = 5000
        setRequestProperty("User-Agent", "Phonent/1.0 (Android)")
        try {
            if (responseCode in 300..399 && hops > 0) {
                // The search words go only to the site that was asked. Google News adds a country to its own address.
                val from = URL(url)
                val next = URL(from, getHeaderField("Location").orEmpty())
                check(next.protocol == "https" && next.host == from.host) { "the site has moved" }
                get(next.toString(), hops - 1)
            } else inputStream.bufferedReader().use { it.readText() }
        } finally { disconnect() }
    }
    private fun plain(html: String) = Html.fromHtml(html, 0).toString().replace(Regex("\\s+"), " ").trim()

    private fun news(query: String, count: Int): String {
        val xml = get("https://news.google.com/rss/search?q=${Uri.encode(query)}&hl=${Locale.getDefault().toLanguageTag()}")
        return Regex("<item>.*?<title>(.*?)</title>.*?<pubDate>(.*?)</pubDate>", RegexOption.DOT_MATCHES_ALL).findAll(xml).take(count)
            .joinToString("\n") { "- ${plain(it.groupValues[1])} (${it.groupValues[2].take(16)})" }
    }

    private fun facts(query: String, language: String): String {
        val site = "https://$language.wikipedia.org/w"
        val pages = JSONObject(get("$site/rest.php/v1/search/page?limit=3&q=${Uri.encode(query)}")).getJSONArray("pages")
        return (0 until minOf(3, pages.length())).map { pages.getJSONObject(it) }.map { page ->
            extracts.submit<String> {
                val text = JSONObject(get("$site/api.php?action=query&prop=extracts&explaintext=1&exchars=1200&format=json&formatversion=2&pageids=${page.getInt("id")}"))
                    .getJSONObject("query").getJSONArray("pages").getJSONObject(0).optString("extract")
                "- ${page.getString("title")}: ${plain(page.optString("excerpt"))} … ${text.replace(Regex("\\s+"), " ")}"
            }
        }.joinToString("\n") { it.result() }.trim()
    }

    private fun weather(place: String): Found {
        val spot = JSONObject(get("https://geocoding-api.open-meteo.com/v1/search?count=1&name=${Uri.encode(place)}"))
            .optJSONArray("results")?.optJSONObject(0) ?: error("I don't know a place called $place")
        val w = JSONObject(get("https://api.open-meteo.com/v1/forecast?latitude=${spot.getDouble("latitude")}&longitude=${spot.getDouble("longitude")}" +
            "&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max&forecast_days=4&timezone=auto"))
        val now = w.getJSONObject("current")
        val days = w.getJSONObject("daily")
        fun day(key: String, i: Int) = days.getJSONArray(key).get(i)
        return Found("Weather in ${spot.getString("name")}, ${spot.optString("country")}. Now: ${now.get("temperature_2m")}°C, feels like ${now.get("apparent_temperature")}°C, " +
            "${sky(now.getInt("weather_code"))}, wind ${now.get("wind_speed_10m")} km/h.\n" + (0..3).joinToString("\n") {
                "${day("time", it)}: ${sky(day("weather_code", it) as Int)}, ${day("temperature_2m_min", it)} to ${day("temperature_2m_max", it)}°C, rain chance ${day("precipitation_probability_max", it)}%"
            }, "Open-Meteo")
    }

    private fun sky(code: Int) = when (code) {
        0 -> "clear"; 1, 2 -> "partly cloudy"; 3 -> "cloudy"; 45, 48 -> "fog"
        in 51..57 -> "drizzle"; in 61..67, in 80..82 -> "rain"; in 71..77, 85, 86 -> "snow"; else -> "thunderstorm"
    }
}
