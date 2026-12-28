package xyz.marclopez.stream.source

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Public lists of stations that broadcast openly. Only addresses are fetched here;
 * the streams themselves come from each broadcaster.
 */
class FreeSource(
    private val spain: String = "https://www.tdtchannels.com",
    private val tv: String = "https://raw.githubusercontent.com/Free-TV/IPTV/master/playlists",
    private val radio: String = "https://all.api.radio-browser.info",
) {
    data class Part(val url: String, val stations: Boolean)
    data class Channel(val title: String, val url: String, val group: String, val logo: String?, val epgId: String?)

    @Serializable
    private data class Station(val name: String = "", val url_resolved: String = "", val favicon: String = "", val hls: Int = 0)
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    fun parts(country: String): List<Part> =
        if (country == "ES") listOf(Part("$spain/lists/tv.m3u8", false), Part("$spain/lists/radio.m3u8", false))
        else listOfNotNull(
            TV[country]?.let { Part("$tv/playlist_$it.m3u8", false) },
            Part("$radio/json/stations/bycountrycodeexact/$country?hidebroken=true&order=votes&reverse=true&limit=200", true),
        )

    fun guide(country: String): String = if (country == "ES") "$spain/epg/TV.xml.gz" else ""

    fun stations(body: String): List<Channel> = json.decodeFromString<List<Station>>(body)
        .filter { it.name.isNotBlank() && it.url_resolved.startsWith("http") && (it.hls == 0 || ".m3u8" in it.url_resolved) }
        .map { Channel(it.name.trim(), it.url_resolved, "Radio", it.favicon.takeIf { f -> f.startsWith("http") }, null) }
        .distinctBy { it.title.lowercase() }

    /** Null for web pages and for addresses that still have blanks to fill in. */
    fun channel(e: M3uEntry, country: String): Channel? {
        if (pages.any { it in e.url } || blank.containsMatchIn(e.url)) return null
        val group = when {
            country != "ES" -> "TV"
            e.group.startsWith("Radio_") -> "Radio · " + e.group.removePrefix("Radio_")
            else -> e.group
        }
        return Channel(e.title.trim(' ', 'Ⓢ', 'Ⓖ', 'Ⓨ'), e.url, group, e.logo, e.epgId)
    }

    companion object {
        private val pages = listOf("youtube.com", "youtu.be", "twitch.tv", "dailymotion.com")
        private val blank = Regex("\\[[A-Z_]+]")

        /** Who keeps the lists for a country, shown before anything is fetched. */
        const val CREDIT = "TDTChannels, Free-TV, Radio Browser"

        private val TV = mapOf(
            "AL" to "albania", "AD" to "andorra", "AR" to "argentina", "AM" to "armenia", "AU" to "australia", "AT" to "austria", "AZ" to "azerbaijan",
            "BY" to "belarus", "BE" to "belgium", "BA" to "bosnia_and_herzegovina", "BR" to "brazil", "BG" to "bulgaria", "CA" to "canada", "TD" to "chad",
            "CL" to "chile", "CN" to "china", "CR" to "costa_rica", "HR" to "croatia", "CY" to "cyprus", "CZ" to "czech_republic", "DK" to "denmark",
            "DO" to "dominican_republic", "EG" to "egypt", "EE" to "estonia", "FO" to "faroe_islands", "FI" to "finland", "FR" to "france", "GE" to "georgia",
            "DE" to "germany", "GR" to "greece", "GL" to "greenland", "HK" to "hong_kong", "HU" to "hungary", "IS" to "iceland", "IN" to "india",
            "ID" to "indonesia", "IR" to "iran", "IQ" to "iraq", "IE" to "ireland", "IL" to "israel", "IT" to "italy", "JP" to "japan", "KZ" to "kazakhstan",
            "KE" to "kenya", "KR" to "korea", "XK" to "kosovo", "LV" to "latvia", "LB" to "lebanon", "LT" to "lithuania", "LU" to "luxembourg", "MO" to "macau",
            "MT" to "malta", "MX" to "mexico", "MD" to "moldova", "MC" to "monaco", "MN" to "mongolia", "ME" to "montenegro", "NL" to "netherlands",
            "NG" to "nigeria", "KP" to "north_korea", "MK" to "north_macedonia", "NO" to "norway", "PY" to "paraguay", "PE" to "peru", "PL" to "poland",
            "PT" to "portugal", "QA" to "qatar", "RO" to "romania", "RU" to "russia", "SM" to "san_marino", "SA" to "saudi_arabia", "RS" to "serbia",
            "SK" to "slovakia", "SI" to "slovenia", "SO" to "somalia", "SE" to "sweden", "CH" to "switzerland", "TW" to "taiwan", "TT" to "trinidad",
            "TR" to "turkey", "TM" to "turkmenistan", "GB" to "uk", "UA" to "ukraine", "AE" to "united_arab_emirates", "US" to "usa", "VE" to "venezuela",
        )

        /** Countries with a television list, or with at least 15 working radio stations. */
        val COUNTRIES: Set<String> = TV.keys + (
            "ES AF AO AW BB BD BH BJ BO CD CI CM CO CU CV CW DZ EC ET FJ GH GP GT GY HN HT JM JO KW LK MA MG ML MQ MU MW MY MZ NA NI NP NZ OM PA PH PK PR RE RW " +
                "SD SG SN SR SV SY TG TH TN TZ UG UY VN YE ZA ZM ZW"
            ).split(' ')
    }
}
