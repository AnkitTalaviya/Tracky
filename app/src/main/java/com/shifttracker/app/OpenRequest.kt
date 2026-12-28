package com.shifttracker.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.shifttracker.app.ui.home.CustomQuestion

/** Where a tapped notification leads. */
sealed interface OpenRequest {
    data object Home : OpenRequest

    data object TrackingSetup : OpenRequest

    data class Shift(val id: Long) : OpenRequest

    /** Asks for a time on the Home screen. [id] is the workplace, the shift or the visit. */
    data class CustomTime(val question: CustomQuestion, val id: Long) : OpenRequest

    fun toIntent(context: Context): Intent {
        val target = when (this) {
            Home -> HOME
            TrackingSetup -> SETUP
            is Shift -> SHIFT_PREFIX + id
            is CustomTime -> TIME_PREFIX + question.name + "/" + id
        }
        return Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .setData(Uri.fromParts(SCHEME, target, null))
    }

    companion object {
        private const val SCHEME = "shifttracker"
        private const val HOME = "home"
        private const val SETUP = "setup"
        private const val SHIFT_PREFIX = "shift/"
        private const val TIME_PREFIX = "time/"

        /** Null when the app was opened normally. */
        fun from(intent: Intent): OpenRequest? {
            val target = intent.data?.takeIf { it.scheme == SCHEME }?.schemeSpecificPart
                ?: return null
            return when {
                target == HOME -> Home
                target == SETUP -> TrackingSetup
                target.startsWith(SHIFT_PREFIX) ->
                    target.removePrefix(SHIFT_PREFIX).toLongOrNull()?.let(::Shift)

                target.startsWith(TIME_PREFIX) -> {
                    val (name, id) = target.removePrefix(TIME_PREFIX).split("/")
                        .takeIf { it.size == 2 } ?: return null
                    val question = CustomQuestion.entries.firstOrNull { it.name == name }
                    val number = id.toLongOrNull()
                    if (question != null && number != null) CustomTime(question, number) else null
                }

                else -> null
            }
        }
    }
}
