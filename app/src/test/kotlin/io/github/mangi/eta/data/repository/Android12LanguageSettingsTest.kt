package io.github.mangi.eta.data.repository

import android.app.Application
import android.content.Context
import android.os.Build
import android.os.LocaleList
import java.util.Locale
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 32, 33, 36], application = Application::class)
class Android12LanguageSettingsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val original = LocaleList.getDefault()
    @After fun restoreLocale() {
        context.getSharedPreferences("eta_legacy_language", Context.MODE_PRIVATE).edit().clear().commit()
        LocaleList.setDefault(original)
    }
    @Test fun selectedLanguageSurvivesRepositoryRecreationAndCanReturnToSystem() {
        val repository = LanguageSettingsRepository(context)
        assertEquals(listOf("en", "zh-Hans", "zh-Hant"), repository.supportedLocales.map(Locale::toLanguageTag))
        val selected = Locale.forLanguageTag("zh-Hans")
        repository.selectLocale(selected)
        assertEquals(selected, LanguageSettingsRepository(context).selectedLocale())
        if (Build.VERSION.SDK_INT < 33) {
            val attached = LanguageSettingsRepository.wrapLegacyContext(context)
            assertEquals("zh", attached.resources.configuration.locales[0].language)
            assertEquals("语言", attached.getString(io.github.mangi.eta.R.string.settings_language))
        }
        repository.selectLocale(null)
        assertNull(LanguageSettingsRepository(context).selectedLocale())
    }
    @Test fun unsupportedLanguageCannotBeSaved() {
        assertThrows(IllegalArgumentException::class.java) {
            LanguageSettingsRepository(context).selectLocale(Locale.FRENCH)
        }
    }
}
