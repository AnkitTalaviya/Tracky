package com.shifttracker.app.format

import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.LocaleList
import androidx.annotation.ChecksSdkIntAtLeast
import java.util.Locale

/** The languages the app can be shown in. */
enum class AppLanguage(private val code: String?) {
    SYSTEM(null),
    ENGLISH("en"),
    GERMAN("de"),
    ;

    /** Written in the language itself, so that everyone finds their own. Null for [SYSTEM]. */
    val ownName: String?
        get() = code?.let { Locale.forLanguageTag(it).run { getDisplayLanguage(this) } }

    companion object {
        /** Android keeps the choice itself, and offers it in its own settings as well. */
        @get:ChecksSdkIntAtLeast(api = Build.VERSION_CODES.TIRAMISU)
        val canChoose: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

        fun chosen(context: Context): AppLanguage {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return SYSTEM
            val locales = context.getSystemService(LocaleManager::class.java).applicationLocales
            if (locales.isEmpty) return SYSTEM
            return entries.firstOrNull { it.code == locales[0].language } ?: SYSTEM
        }

        /** Restarts the open screens in [language]. */
        fun choose(context: Context, language: AppLanguage) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
            context.getSystemService(LocaleManager::class.java).applicationLocales =
                if (language.code == null) LocaleList.getEmptyLocaleList()
                else LocaleList(inRegion(language.code, phoneLocale(context)))
        }

        /** What the phone is set to, whatever language was chosen for the app. */
        fun phoneLocale(context: Context): Locale {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return Locale.getDefault()
            val locales = context.getSystemService(LocaleManager::class.java).systemLocales
            return if (locales.isEmpty) Locale.getDefault() else locales[0]
        }

        /** Only the language changes. The first day of the week stays that of the phone's region. */
        internal fun inRegion(language: String, phone: Locale): Locale =
            Locale.Builder().setLocale(phone).setLanguage(language).setScript("").setVariant("").build()
    }
}
