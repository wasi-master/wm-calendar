package com.wasimaster.wmcalendar.ui.common

import androidx.compose.runtime.saveable.Saver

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
