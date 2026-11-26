package com.wasimaster.wmcalendar.ui.common

import androidx.compose.runtime.saveable.Saver
import kotlinx.datetime.LocalDate

/**
 * This saver for a value that may be null, as an optional dialog's target is: null saves
 * nothing, and comes back as null.
 */
fun <T : Any, S : Any> Saver<T, S>.orNull(): Saver<T?, S> {
    val inner = this
    return Saver(
        save = { v -> v?.let { with(inner) { save(it) } } },
        restore = { inner.restore(it) },
    )
}

/** A day as its ISO text: kotlinx-datetime's LocalDate is not a type a Bundle is known to hold. */
val LocalDateSaver: Saver<LocalDate, String> = Saver(save = { it.toString() }, restore = { LocalDate.parse(it) })
