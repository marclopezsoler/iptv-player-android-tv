package xyz.marclopez.stream.catalog

import java.text.Normalizer

enum class Genre { FOOTBALL, SPORT, FILMS, NEWS, KIDS, MUSIC, OTHER }

private fun words(vararg w: String) = Regex("(?<![\\p{L}\\p{N}])(" + w.joinToString("|") + ")(?![\\p{L}\\p{N}])")

private val notFootball = words("nfl", "american football", "futbol americano", "football americain", "australian football", "afl", "ncaa")
private val football = words("futbol", "futebol", "football", "soccer", "fussball", "calcio", "voetbal", "fotbal", "fotboll", "fodbold", "nogomet", "futbola", "la ?liga", "champions( league)?", "premier league", "bundesliga", "serie a", "ligue 1", "europa league", "conference league", "copa del rey", "eredivisie", "fa cup", "coppa italia", "libertadores", "liga f")
private val sport = words("deportes?", "esports?", "sports?", "desporto", "sportivo", "tennis", "tenis", "basket(ball|bol)?", "baloncesto", "basquet", "nba", "nfl", "nhl", "mlb", "ufc", "formula ?1", "f1", "moto ?gp", "ciclismo", "ciclisme", "cycling", "golf", "rugby", "boxeo", "boxing", "handball", "balonmano", "dazn", "eurosport", "gol", "olympics?")
private val news = words("noticias", "noticies", "telenoticies", "informatius?", "informativos?", "telediario", "news", "nachrichten", "tagesschau", "journal", "telegiornale", "tg[1-9]", "tg", "noticiario", "actualites", "infos?", "24 ?h(oras|ores)?", "weather", "el tiempo", "berriak", "novas")
private val films = words("cine", "cinema", "films?", "peliculas?", "pel·licul(a|es)", "pel licul(a|es)", "movies?", "kino", "filme", "zine", "hollywood")
private val kids = words("infantil(es)?", "kids", "ninos", "nens", "children", "kinder", "enfants", "jeunesse", "bambini", "cartoon", "boing", "clan", "disney( junior| channel)?", "nick(elodeon| jr)?", "junior", "super ?3", "sx3", "haurrak")
/** Too wide to say what a programme is, but good enough to offer a category. */
private val childish = words("kid", "child", "dibujos", "dibuixos", "animacion", "animacio", "animation", "animated", "zeichentrick", "dessins? animes?", "cartoni", "cartoons", "family", "familiar", "familia", "famille", "familie", "famiglia", "criancas", "desenhos", "dzieci", "bajki", "copii", "barn", "born", "lapset", "cocuk", "дет(и|ям|ские|ское)", "мультфильмы", "اطفال", "أطفال")
private val music = words("musica", "music", "musik", "musique", "mtv", "hits", "concierto", "concert", "concerto", "konzert", "radio")

private fun plain(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

/** A guess from the words themselves, since most guides do not say. What the programme is called counts before where it is shown. */
fun genreOf(title: String, desc: String?, channel: String, category: String): Genre {
    val t = plain(title); val place = plain("$channel | $category"); val d = plain(desc.orEmpty().take(300))
    val sporty = sport in place || football in place
    return when {
        notFootball in t -> Genre.SPORT
        football in t -> Genre.FOOTBALL
        news in t && !sporty -> Genre.NEWS
        sporty -> if (football in d && notFootball !in d) Genre.FOOTBALL else if (football in place && sport !in place) Genre.FOOTBALL else Genre.SPORT
        sport in t -> Genre.SPORT
        kids in place -> Genre.KIDS
        news in place -> Genre.NEWS
        films in place || films in t -> Genre.FILMS
        music in place || music in t -> Genre.MUSIC
        else -> Genre.OTHER
    }
}

private operator fun Regex.contains(s: String) = containsMatchIn(s)

/** The name of a category sounds like something for children. Only good for what is offered first. */
fun forKids(name: String) = plain(name).let { kids in it || childish in it }
