package xyz.marclopez.stream

import android.content.Context
import android.content.res.Configuration
import java.text.Collator
import java.util.Locale

/** The languages the interface is written in. */
val APP_LANGUAGES = ("en ca es gl eu fr de it pt pt-BR nl sv da nb fi is pl cs sk hu ro lt lv et ru uk bg sr hr sl el tr ar he fa ur hi bn ta " +
    "zh zh-Hant ja ko id vi th ms fil sw").split(' ')

/** Each language by its own name, so that it can be found from any other. */
fun ownName(tag: String): String {
    val l = Locale.forLanguageTag(if (tag == "zh") "zh-Hans" else tag)
    return l.getDisplayName(l).replaceFirstChar { it.titlecase(l) }
}

fun appLanguages(): List<Pair<String, String>> {
    val order = Collator.getInstance(Locale.ENGLISH)
    return APP_LANGUAGES.map { it to ownName(it) }.sortedWith { a, b -> order.compare(a.second, b.second) }
}

/** The language chosen in the app, or null to follow the TV. */
fun chosenLanguage(context: Context): Configuration? {
    val tag = context.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("language", "")!!
    if (tag.isEmpty()) return null
    return Configuration().apply { fontScale = 0f; setLocale(Locale.forLanguageTag(tag)); setLayoutDirection(locales[0]) }
}

/** This context in the language chosen in the app. Only the activity has it by itself: the app and its services speak the device's. */
fun Context.spoken(): Context = chosenLanguage(this)?.let(::createConfigurationContext) ?: this
