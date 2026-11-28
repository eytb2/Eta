package io.github.mangi.eta.data.repository

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import io.github.mangi.eta.R
import java.util.Locale
import org.xmlpull.v1.XmlPullParser

/** Android 13 uses the system language setting; Android 12 keeps an app-local selection. */
class LanguageSettingsRepository(private val context: Context) {
    val supportedLocales: List<Locale> = context.resources.getXml(R.xml.locales_config).use { parser ->
        buildList {
            while (parser.eventType != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == XmlPullParser.START_TAG && parser.name == "locale") {
                    parser.getAttributeValue("http://schemas.android.com/apk/res/android", "name")
                        ?.let { add(Locale.forLanguageTag(it)) }
                }
                parser.next()
            }
        }
    }

    init {
        if (Build.VERSION.SDK_INT >= 33) {
            val old = legacyTag(context)
            if (old.isNotBlank()) {
                if (NativeLocales.selected(context) == null) NativeLocales.select(context, Locale.forLanguageTag(old))
                preferences(context).edit().remove(KEY).apply()
            }
        }
    }

    fun selectedLocale(): Locale? = if (Build.VERSION.SDK_INT >= 33) NativeLocales.selected(context)
        else legacyTag(context).takeIf(String::isNotBlank)?.let(Locale::forLanguageTag)

    fun selectLocale(locale: Locale?) {
        require(locale == null || locale in supportedLocales)
        if (Build.VERSION.SDK_INT >= 33) NativeLocales.select(context, locale)
        else {
            preferences(context).edit().putString(KEY, locale?.toLanguageTag().orEmpty()).apply()
            applyLegacyLocale(context)
        }
    }

    companion object {
        private const val KEY = "language_tag"
        private fun preferences(context: Context) = context.getSharedPreferences("eta_legacy_language", Context.MODE_PRIVATE)
        private fun legacyTag(context: Context) = preferences(context).getString(KEY, "").orEmpty()
        private fun locales(context: Context): LocaleList = legacyTag(context).takeIf(String::isNotBlank)
            ?.let { LocaleList(Locale.forLanguageTag(it)) } ?: Resources.getSystem().configuration.locales

        /** Apply before Application/Activity attachment, so every resource lookup sees the selection. */
        fun wrapLegacyContext(base: Context): Context {
            if (Build.VERSION.SDK_INT >= 33 || legacyTag(base).isBlank()) return base
            val locales = locales(base)
            LocaleList.setDefault(locales)
            return base.createConfigurationContext(Configuration(base.resources.configuration).apply { setLocales(locales) })
        }

        @Suppress("DEPRECATION")
        fun applyLegacyLocale(context: Context) {
            if (Build.VERSION.SDK_INT >= 33) return
            val locales = locales(context)
            LocaleList.setDefault(locales)
            context.resources.updateConfiguration(Configuration(context.resources.configuration).apply { setLocales(locales) }, context.resources.displayMetrics)
        }
    }

    @androidx.annotation.RequiresApi(33)
    private object NativeLocales {
        private fun manager(context: Context) = requireNotNull(context.getSystemService(android.app.LocaleManager::class.java))
        fun selected(context: Context): Locale? = manager(context).applicationLocales.takeIf { !it.isEmpty }?.get(0)
        fun select(context: Context, locale: Locale?) {
            val manager = manager(context)
            val requested = locale?.let(::LocaleList) ?: LocaleList.getEmptyLocaleList()
            if (manager.applicationLocales != requested) manager.applicationLocales = requested
        }
    }
}
