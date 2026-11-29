package jp.noppy.lumamusic

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.annotation.StringRes

internal fun Context.localizedText(@StringRes id: Int, vararg args: Any): String =
    AppLanguage.localizedContext(this).getString(id, *args)

internal enum class AppLanguage(val tag: String, @param:StringRes val label: Int) {
    SYSTEM("", R.string.language_system),
    JAPANESE("ja", R.string.language_japanese),
    ENGLISH("en", R.string.language_english);

    companion object {
        private const val PREFS = "aurio_app_language"
        private const val LANGUAGE = "language"

        fun read(context: Context): AppLanguage {
            val tag = if (Build.VERSION.SDK_INT >= 33) {
                context.getSystemService(LocaleManager::class.java).applicationLocales[0]?.language
            } else {
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(LANGUAGE, null)
            }
            return entries.firstOrNull { it.tag == tag } ?: SYSTEM
        }

        fun apply(activity: Activity, language: AppLanguage) {
            if (language == read(activity)) return
            if (Build.VERSION.SDK_INT >= 33) {
                activity.getSystemService(LocaleManager::class.java).applicationLocales =
                    LocaleList.forLanguageTags(language.tag)
            } else {
                activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(LANGUAGE, language.tag).apply()
                activity.recreate()
            }
        }

        fun localizedContext(base: Context): Context {
            if (Build.VERSION.SDK_INT >= 33) return base
            val language = read(base)
            if (language == SYSTEM) return base
            val configuration = Configuration(base.resources.configuration).apply {
                setLocales(LocaleList.forLanguageTags(language.tag))
            }
            return base.createConfigurationContext(configuration)
        }
    }
}
