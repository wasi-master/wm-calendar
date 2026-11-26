package com.wasimaster.wmcalendar.shared.ui.common

import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput

/**
 * A right click (or a two-finger click on a trackpad) on this element: [onClick] gets where it
 * landed, in the element's own coordinates, and the press goes no further. The common-code
 * stand-in for the desktop's ContextMenuArea, so the browser gets the same menus.
 */
fun Modifier.onSecondaryClick(onClick: (Offset) -> Unit): Modifier = composed {
    val latest by rememberUpdatedState(onClick)
    pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                if (ev.type == PointerEventType.Press && ev.buttons.isSecondaryPressed) {
                    val c = ev.changes.firstOrNull() ?: continue
                    ev.changes.forEach { it.consume() }
                    latest(c.position)
                }
            }
        }
    }
}

/**
 * The mouse wheel turned on this element, one step at a time: [onStep] gets -1 or 1, at most one
 * step per [coolMs] however fast the wheel or a trackpad sends, so a flick pages once, not ten
 * times. The wheel is taken here and goes no further.
 */
fun Modifier.wheelSteps(enabled: Boolean = true, coolMs: Long = 260, onStep: (Int) -> Unit): Modifier = if (!enabled) this else composed {
    val latest by rememberUpdatedState(onStep)
    pointerInput(Unit) {
        var acc = 0f
        var last = 0L
        awaitPointerEventScope {
            while (true) {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                if (ev.type != PointerEventType.Scroll) continue
                val c = ev.changes.firstOrNull() ?: continue
                val d = c.scrollDelta
                acc += if (kotlin.math.abs(d.y) >= kotlin.math.abs(d.x)) d.y else d.x
                ev.changes.forEach { it.consume() }
                val at = c.uptimeMillis
                if (kotlin.math.abs(acc) >= 1f && at - last > coolMs) {
                    val dir = if (acc > 0) 1 else -1
                    acc = 0f
                    last = at
                    latest(dir)
                }
            }
        }
    }
}
