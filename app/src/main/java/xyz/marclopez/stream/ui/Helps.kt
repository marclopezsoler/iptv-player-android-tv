package xyz.marclopez.stream.ui

import xyz.marclopez.stream.R
import xyz.marclopez.stream.catalog.*
import xyz.marclopez.stream.source.Kind
import xyz.marclopez.stream.ui.Try.*
import xyz.marclopez.stream.ui.Need.*

/** What a profile must have for a help to make sense. */
enum class Need { ANY, CHANNELS, TITLES, SERIES, GUIDE, PAST, FILES, SYNC, XTREAM, SOURCE, SEVERAL, SEVERAL_SYNC }

/** What there is to see right now: nothing hidden, nothing behind the PIN. [several]: there are viewers to choose from. [kid]: a child is watching, who finds next to nothing in Settings. */
data class Has(val channels: Boolean, val films: Boolean, val series: Boolean, val guide: Boolean, val past: Boolean, val login: Login, val several: Boolean = false, val kid: Boolean = false)

operator fun Has.contains(n: Need): Boolean = when (n) {
    ANY -> true
    CHANNELS -> channels
    TITLES -> films || series
    SERIES -> series
    GUIDE -> channels && guide
    PAST -> channels && past
    Need.FILES -> login == Login.FILES
    SYNC -> login != Login.LINK && login != Login.FILE
    XTREAM -> login == Login.XTREAM
    SOURCE -> login != Login.FILES
    SEVERAL -> several
    SEVERAL_SYNC -> several && SYNC in this
}

/** From the catalogue on the device; nobody is asked. */
suspend fun CatalogDao.has(p: Profile, now: Long): Has {
    val channels = any(p.id, Kind.LIVE); val viewers = viewers()
    return Has(channels, any(p.id, Kind.MOVIE), any(p.id, Kind.SERIES), channels && anyComing(p.id, Kind.LIVE, now), channels && p.login == Login.XTREAM && anyPast(p.id, Kind.LIVE), p.login, viewers.size > 1, gate()?.shut == true && viewers.any { it.id == p.viewer && it.kids })
}

/** Where a help is shown. */
enum class Spot { MAIN, SETTINGS, LIVE, GUIDE, NOW, STATION, TITLE, SEARCH, MULTI, PLAY_LIVE, PLAY_FILM }

/** What the viewer is asked to try. */
enum class Try { NONE, HOLD, UP_DOWN, LEFT, RIGHT, SLIDE, TWICE }

/** The first card or channel of a screen, whatever its name. */
const val FIRST = "@first"
/** The whole menu. */
const val MENU = "@menu"

/** [key] names the button to point at, or with a * how it begins; without it there is only the card. [section] is one of the settings. */
class Pointer(val text: Int, val at: Spot, val key: String? = null, val section: String? = null, val act: Try = NONE)

class Help(val id: String, val topic: String, val title: Int, val tv: Pointer?, val phone: Pointer?, val need: Need = ANY, val tour: (Has) -> Boolean = { false })

private val always = { _: Has -> true }
/** The same place on both. */
private fun set(id: String, topic: String, title: Int, tv: Int, phone: Int, section: String, key: String, need: Need = ANY, tour: (Has) -> Boolean = { false }) =
    Help(id, topic, title, Pointer(tv, Spot.SETTINGS, key, section), Pointer(phone, Spot.SETTINGS, key, section), need, tour)

/** Everything the ball can explain, in the order of the tour. */
val HELPS: List<Help> = listOf(
    Help("menu", "start", R.string.h_menu, Pointer(R.string.h_menu_tv, Spot.MAIN, MENU), Pointer(R.string.h_menu_ph, Spot.MAIN, MENU), tour = always),
    Help("holdcard", "start", R.string.h_holdcard, Pointer(R.string.h_holdcard_tv, Spot.MAIN, FIRST, act = HOLD), null, TITLES, tour = { !it.channels }),
    set("startlast", "start", R.string.h_startlast, R.string.h_startlast_tv, R.string.h_startlast_ph, "playback", "startLast", CHANNELS),
    set("profiles", "start", R.string.h_profiles, R.string.h_profiles_tv, R.string.h_profiles_tv, "profiles", "add"),

    Help("zap", "live", R.string.h_zap, Pointer(R.string.h_zap_tv, Spot.PLAY_LIVE, act = UP_DOWN), Pointer(R.string.h_zap_ph, Spot.PLAY_LIVE, "channels"), CHANNELS, always),
    Help("chlist", "live", R.string.h_chlist, Pointer(R.string.h_chlist_tv, Spot.PLAY_LIVE, act = LEFT), null, CHANNELS),
    Help("numbers", "live", R.string.h_numbers, Pointer(R.string.h_numbers_tv, Spot.PLAY_LIVE), null, CHANNELS),
    Help("record", "live", R.string.record, Pointer(R.string.h_record_tv, Spot.PLAY_LIVE, "record"), Pointer(R.string.h_record_tv, Spot.PLAY_LIVE, "record"), CHANNELS, always),
    Help("recordrow", "live", R.string.record_list, Pointer(R.string.h_recordrow, Spot.STATION, "r/*"), Pointer(R.string.h_recordrow, Spot.STATION, "r/*"), GUIDE, always),
    Help("last", "live", R.string.h_last, Pointer(R.string.h_last_tv, Spot.PLAY_LIVE, act = HOLD), Pointer(R.string.h_last_ph, Spot.PLAY_LIVE, "last"), CHANNELS, always),
    Help("station", "live", R.string.h_station, Pointer(R.string.h_station_tv, Spot.LIVE, FIRST, act = HOLD), Pointer(R.string.h_station_ph, Spot.LIVE, FIRST, act = HOLD), CHANNELS, always),
    Help("pauselive", "live", R.string.h_pauselive, Pointer(R.string.h_pauselive_tv, Spot.PLAY_LIVE, "toggle"), Pointer(R.string.h_pauselive_ph, Spot.PLAY_LIVE, "toggle"), CHANNELS),
    Help("now", "live", R.string.h_now, Pointer(R.string.h_now_tv, Spot.NOW, FIRST), Pointer(R.string.h_now_tv, Spot.NOW, FIRST), GUIDE),
    Help("remind", "live", R.string.h_remind, Pointer(R.string.h_remind_tv, Spot.GUIDE, FIRST), Pointer(R.string.h_remind_ph, Spot.GUIDE, FIRST), GUIDE, always),
    Help("radio", "live", R.string.h_radio, null, Pointer(R.string.h_radio_ph, Spot.PLAY_LIVE), CHANNELS),
    Help("catchup", "live", R.string.h_catchup, Pointer(R.string.h_catchup_tv, Spot.STATION, "past"), Pointer(R.string.h_catchup_tv, Spot.STATION, "past"), PAST),

    Help("tracks", "player", R.string.h_tracks, Pointer(R.string.h_tracks_tv, Spot.PLAY_FILM, "tracks"), Pointer(R.string.h_tracks_ph, Spot.PLAY_FILM, "tracks")),
    Help("lag", "player", R.string.h_lag, Pointer(R.string.h_lag_tv, Spot.PLAY_FILM, "tracks"), Pointer(R.string.h_lag_tv, Spot.PLAY_FILM, "tracks")),
    Help("shape", "player", R.string.picture_shape, Pointer(R.string.h_shape_tv, Spot.PLAY_FILM, "shape"), Pointer(R.string.h_shape_tv, Spot.PLAY_FILM, "shape")),
    Help("seek", "player", R.string.h_seek, Pointer(R.string.h_seek_tv, Spot.PLAY_FILM, act = RIGHT), Pointer(R.string.h_seek_ph, Spot.PLAY_FILM, act = TWICE), TITLES),
    Help("slide", "player", R.string.h_slide, null, Pointer(R.string.h_slide_ph, Spot.PLAY_FILM, act = SLIDE), tour = always),
    Help("lock", "player", R.string.h_lock, null, Pointer(R.string.h_lock_ph, Spot.PLAY_FILM, "lock")),
    Help("pip", "player", R.string.h_pip, null, Pointer(R.string.h_pip_ph, Spot.PLAY_FILM)),
    Help("sleep", "player", R.string.h_sleep, Pointer(R.string.h_sleep_tv, Spot.PLAY_FILM, "sleep"), Pointer(R.string.h_sleep_ph, Spot.PLAY_FILM, "sleep")),
    Help("next", "player", R.string.h_next, Pointer(R.string.h_next_tv, Spot.TITLE, "lead"), Pointer(R.string.h_next_tv, Spot.TITLE, "lead"), SERIES),

    Help("multi", "multi", R.string.h_multi, Pointer(R.string.h_multi_tv, Spot.PLAY_LIVE, "multi"), Pointer(R.string.h_multi_ph, Spot.PLAY_LIVE, "multi")),
    Help("multibig", "multi", R.string.h_multibig, Pointer(R.string.h_multibig_tv, Spot.MULTI), Pointer(R.string.h_multibig_ph, Spot.MULTI)),

    Help("match", "find", R.string.h_match, Pointer(R.string.h_match_tv, Spot.SEARCH, "field"), Pointer(R.string.h_match_ph, Spot.SEARCH, "field"), GUIDE, always),
    Help("voice", "find", R.string.h_voice, Pointer(R.string.h_voice_tv, Spot.SEARCH, "end"), Pointer(R.string.h_voice_ph, Spot.SEARCH, "end")),
    Help("similar", "find", R.string.h_similar, Pointer(R.string.h_similar_tv, Spot.TITLE), Pointer(R.string.h_similar_ph, Spot.TITLE), TITLES),

    Help("save", "yours", R.string.keep, null, Pointer(R.string.h_save_ph, Spot.TITLE, "save"), TITLES, always),
    Help("fav", "yours", R.string.h_fav, Pointer(R.string.h_fav_tv, Spot.TITLE, "fav"), Pointer(R.string.h_fav_ph, Spot.TITLE, "fav")),
    Help("lists", "yours", R.string.h_lists, Pointer(R.string.h_lists_tv, Spot.TITLE, "lists"), Pointer(R.string.h_lists_tv, Spot.TITLE, "lists")),
    set("cats", "yours", R.string.h_cats, R.string.h_cats_tv, R.string.h_cats_tv, "catalogue", "at*"),
    Help("hide", "yours", R.string.h_hide, Pointer(R.string.h_hide_tv, Spot.STATION, "hide"), Pointer(R.string.h_hide_tv, Spot.STATION, "hide"), CHANNELS),
    Help("look", "yours", R.string.h_look, Pointer(R.string.h_look_tv, Spot.SETTINGS, "view", "look"), Pointer(R.string.h_look_ph, Spot.SETTINGS, "style", "look"), tour = always),
    set("subsize", "yours", R.string.h_subsize, R.string.h_subsize_tv, R.string.h_subsize_ph, "playback", "size"),
    Help("shelf", "yours", R.string.h_shelf, Pointer(R.string.h_shelf_tv, Spot.SETTINGS, "shelf", "privacy"), null),

    // The main viewer is always there, and cannot be for kids.
    set("viewers", "viewers", R.string.viewers, R.string.viewers_desc, R.string.viewers_desc, "viewers", "addViewer", tour = always),
    set("openas", "viewers", R.string.open_as, R.string.h_openas_tv, R.string.h_openas_tv, "viewers", "openAs", SEVERAL),
    set("viewerlock", "viewers", R.string.pin_lock_it, R.string.viewer_lock_desc, R.string.viewer_lock_desc, "viewers", "v0"),
    set("kids", "viewers", R.string.kids, R.string.h_kids_tv, R.string.h_kids_tv, "viewers", "addViewer"),
    set("whose", "viewers", R.string.kids_pick, R.string.h_see_tv, R.string.h_see_tv, "viewers", "v0", SEVERAL),
    set("who", "viewers", R.string.h_who, R.string.h_who_tv, R.string.h_who_tv, "playback", "sync", SEVERAL_SYNC),

    set("addfiles", "files", R.string.h_addfiles, R.string.h_addfiles_tv, R.string.h_addfiles_ph, "profiles", "add"),
    set("sharefiles", "files", R.string.h_sharefiles, R.string.h_sharefiles_tv, R.string.h_sharefiles_ph, "catalogue", "places", Need.FILES),

    Help("send", "devices", R.string.h_send, Pointer(R.string.h_send_tv, Spot.SETTINGS, "phones", "playback"), Pointer(R.string.h_send_ph, Spot.PLAY_FILM, "share"), tour = always),
    Help("arrive", "devices", R.string.h_arrive, Pointer(R.string.h_arrive_tv, Spot.SETTINGS, "arrival", "playback"), null),
    set("sync", "devices", R.string.h_sync, R.string.h_sync_tv, R.string.h_sync_tv, "playback", "sync", SYNC),
    set("move", "devices", R.string.h_move, R.string.h_move_tv, R.string.h_move_ph, "profiles", "export"),
    Help("calendar", "devices", R.string.h_calendar, Pointer(R.string.h_calendar_tv, Spot.SETTINGS, "sync", "playback"), Pointer(R.string.h_calendar_ph, Spot.SETTINGS, "calendar", "playback"), GUIDE),

    set("pin", "private", R.string.h_pin, R.string.h_pin_tv, R.string.h_pin_tv, "privacy", "pin"),
    set("clear", "private", R.string.h_clear, R.string.h_clear_tv, R.string.h_clear_tv, "privacy", "clear"),
    set("art", "private", R.string.h_art, R.string.h_art_tv, R.string.h_art_tv, "privacy", "art"),

    set("update", "devices", R.string.auto_update, R.string.auto_update_note, R.string.auto_update_note, "about", "auto"),

    set("busy", "trouble", R.string.h_busy, R.string.h_busy_tv, R.string.h_busy_tv, "profiles", "close", XTREAM),
    set("sound", "trouble", R.string.h_sound, R.string.h_sound_tv, R.string.h_sound_tv, "playback", "decode"),
    Help("backup", "trouble", R.string.backup, Pointer(R.string.h_backup_tv, Spot.SETTINGS, "backup", "playback"), Pointer(R.string.h_backup_tv, Spot.SETTINGS, "backup", "playback"), CHANNELS),
    Help("rate", "trouble", R.string.h_rate, Pointer(R.string.h_rate_tv, Spot.SETTINGS, "rate", "playback"), null),
    set("refresh", "trouble", R.string.h_refresh, R.string.h_refresh_tv, R.string.h_refresh_tv, "catalogue", "refresh", SOURCE),
)

val Spot.plays get() = this == Spot.PLAY_LIVE || this == Spot.PLAY_FILM
/** The section of the first screen it is in, if it is one. */
val Spot.tab get() = when (this) { Spot.LIVE -> Tab.LIVE; Spot.SEARCH -> Tab.SEARCH; else -> null }

/**
 * Where [h] is shown: with what was watched last, otherwise with the first there is, and never with anything locked. Without films and
 * series a channel stands in. Null if there is nothing to open. [load] fetches the episodes of a series.
 */
suspend fun CatalogDao.routeTo(at: Spot, h: Help, p: Profile, now: Long, load: suspend (Item) -> Unit = {}): Route? {
    suspend fun one(kind: Kind, past: Int = 0) = seenLast(p.id, kind, past, p.own) ?: firstOf(p.id, kind, past)
    suspend fun title() = (if (h.need == SERIES) null else one(Kind.MOVIE)) ?: one(Kind.SERIES)
    return when (at) {
        Spot.MAIN, Spot.LIVE, Spot.SEARCH -> Route.Main
        Spot.SETTINGS -> Route.Settings
        Spot.NOW -> Route.Now
        Spot.GUIDE -> channelsOnAir(p.id, Kind.LIVE, now).firstOrNull()?.let { Route.Guide(it.categoryId, it.key) } ?: Route.Guide(null)
        Spot.STATION -> one(Kind.LIVE, if (h.need == PAST) 1 else 0)?.let { Route.Station(it) }
        Spot.TITLE -> title()?.let { Route.Details(it) } ?: one(Kind.LIVE)?.let { Route.Station(it) }
        Spot.MULTI -> (one(Kind.LIVE) ?: one(Kind.MOVIE))?.let { Route.Multi(listOf(Pick(it))) }
        Spot.PLAY_LIVE -> (one(Kind.LIVE) ?: one(Kind.MOVIE))?.let { resume(it, p.viewer) }
        Spot.PLAY_FILM -> {
            val x = title() ?: one(Kind.LIVE) ?: return null
            resume(x, p.viewer).takeIf { it.video } ?: run {
                if (episodes(p.id, x.key).isEmpty()) load(x)
                episodes(p.id, x.key).firstOrNull()?.let { Route.Show(x, it, 0) }
            }
        }
    }
}

fun helps(has: Has, touch: Boolean): List<Help> = HELPS.filter { h ->
    val at = (if (touch) h.phone else h.tv)?.at
    h.need in has && at != null && !(has.kid && (at == Spot.SETTINGS || h.id in setOf("hide", "record", "recordrow", "save")))
}
fun tour(has: Has, touch: Boolean): List<Help> = helps(has, touch).filter { it.tour(has) }
