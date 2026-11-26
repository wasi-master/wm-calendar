package com.wasimaster.wmcalendar.shared.ui.common

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.shared.ui.kit.LocalMotion

/** Calendar colours: the editor's twelve, and twelve more for many calendars. */
val CALENDAR_COLORS: List<Pair<Long, String>> = listOf(
    0xFFD50000 to "Tomato", 0xFFE67C73 to "Flamingo", 0xFFF4511E to "Tangerine", 0xFFF6BF26 to "Banana",
    0xFF33B679 to "Sage", 0xFF0B8043 to "Basil", 0xFF039BE5 to "Peacock", 0xFF3F51B5 to "Blueberry",
    0xFF7986CB to "Lavender", 0xFF8E24AA to "Grape", 0xFF616161 to "Graphite", 0xFF795548 to "Cocoa",
    0xFFAD1457 to "Cherry", 0xFFEF6C00 to "Pumpkin", 0xFFC0CA33 to "Avocado", 0xFF009688 to "Eucalyptus",
    0xFF1E5BC6 to "Cobalt", 0xFF4285F4 to "Cornflower", 0xFFB39DDB to "Wisteria", 0xFFD81B60 to "Beetroot",
    0xFFA79B8E to "Birch", 0xFF0B6E79 to "Lagoon", 0xFF5B6B2F to "Olive", 0xFF263238 to "Ink",
)

/**
 * A colour to pick, in a dialog: the swatches, any colour at all from hue and shade, and, when
 * [initial] may be left unset, "Default" for none (the calendar's own colour). [onPick] gets the
 * choice and the dialog closes; [onDismiss] closes it with nothing picked.
 */
@Composable
fun ColorPickerDialog(initial: Int?, onPick: (Int?) -> Unit, onDismiss: () -> Unit) {
    var chosen by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Colour") },
        text = {
            Column(Modifier.widthIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                ColorPicker(chosen ?: CALENDAR_COLORS[16].first.toInt(), onPick = { chosen = it }, highlight = chosen != null)
            }
        },
        confirmButton = { TextButton(onClick = { onPick(chosen) }) { Text("Done") } },
        dismissButton = {
            Row {
                TextButton(onClick = { onPick(null) }) { Text("Default") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

/**
 * Swatches, then any colour at all: hue and shade sliders open under them, with the swatch
 * showing what will be picked. With [highlight] off no swatch is marked as chosen.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColorPicker(selected: Int, onPick: (Int) -> Unit, modifier: Modifier = Modifier, highlight: Boolean = true) {
    val known = CALENDAR_COLORS.any { it.first.toInt() == selected }
    var custom by remember { mutableStateOf(!known && highlight) }
    Column(modifier) {
        // No gap between the swatches: each sits in a 48dp target, which leaves room enough between the circles.
        FlowRow {
            for ((v, name) in CALENDAR_COLORS) Swatch(Color(v), highlight && v.toInt() == selected, name) { onPick(v.toInt()) }
            val label = "Any colour"
            Box(
                Modifier.minimumInteractiveComponentSize().clip(CircleShape)
                    .clickable { custom = !custom }
                    .semantics { contentDescription = label; this.selected = highlight && !known },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(34.dp).clip(CircleShape)
                        .background(Brush.sweepGradient(listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)))
                        .then(if (highlight && !known) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier),
                )
            }
        }
        AnimatedVisibility(custom) { HueShade(selected, onPick) }
    }
}

@Composable
private fun Swatch(c: Color, on: Boolean, name: String, onClick: () -> Unit) {
    val ring by animateDpAsState(if (on) 3.dp else 0.dp, LocalMotion.current.snap(), label = "ring")
    Box(
        Modifier.minimumInteractiveComponentSize().clip(CircleShape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = name; selected = on },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(34.dp).clip(CircleShape).background(c).border(ring, MaterialTheme.colorScheme.onSurface, CircleShape))
    }
}

@Composable
private fun HueShade(selected: Int, onPick: (Int) -> Unit) {
    val hsv = remember(selected) { hsvOf(selected) }
    var hue by remember { mutableFloatStateOf(hsv[0]) }
    // One slider from pale to deep: saturation rises, then value falls.
    var shade by remember { mutableFloatStateOf(shadeOf(hsv)) }
    // The colour these sliders last gave. Any other one came from outside (a swatch picked
    // while this is open) and the sliders move to it; their own is left alone, since read
    // back through a whole-number colour it would nudge the thumbs under the pointer.
    var given by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(selected) {
        if (selected != given) {
            hue = hsv[0]
            shade = shadeOf(hsv)
        }
    }
    fun colour(h: Float, s: Float): Int {
        val sat = if (s <= 0.5f) s * 2f else 1f
        val v = if (s <= 0.5f) 1f else 1f - (s - 0.5f) * 1.2f
        return Color.hsv(h.coerceIn(0f, 359.99f), sat.coerceIn(0.15f, 1f), v.coerceIn(0.25f, 1f)).argb()
    }
    Column(Modifier.padding(top = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(Color(colour(hue, shade))))
            Text("Any colour", Modifier.padding(start = 12.dp), style = MaterialTheme.typography.labelLarge)
        }
        Box(Modifier.fillMaxWidth().padding(top = 8.dp).height(10.dp).clip(RoundedCornerShape(5.dp)).background(Brush.horizontalGradient((0..6).map { Color.hsv(it * 60f % 360f, 0.8f, 0.9f) })))
        Slider(hue, modifier = Modifier.semantics { contentDescription = "Hue" }, onValueChange = { hue = it; colour(hue, shade).let { c -> given = c; onPick(c) } }, valueRange = 0f..359f, colors = SliderDefaults.colors(thumbColor = Color.hsv(hue.coerceIn(0f, 359.99f), 0.8f, 0.9f)))
        Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(Brush.horizontalGradient((0..4).map { Color(colour(hue, it / 4f)) })))
        Slider(shade, modifier = Modifier.semantics { contentDescription = "Shade" }, onValueChange = { shade = it; colour(hue, shade).let { c -> given = c; onPick(c) } }, valueRange = 0f..1f, colors = SliderDefaults.colors(thumbColor = Color(colour(hue, shade))))
    }
}

/** Hue (0 to 360), saturation and value of an ARGB colour, as Android's colorToHSV gives them. */
internal fun hsvOf(argb: Int): FloatArray {
    val r = ((argb shr 16) and 0xFF) / 255f
    val g = ((argb shr 8) and 0xFF) / 255f
    val b = (argb and 0xFF) / 255f
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val d = max - min
    val h = when {
        d == 0f -> 0f
        max == r -> 60f * (((g - b) / d).mod(6f))
        max == g -> 60f * ((b - r) / d + 2f)
        else -> 60f * ((r - g) / d + 4f)
    }
    return floatArrayOf(h, if (max == 0f) 0f else d / max, max)
}

/** Where on the pale-to-deep slider a colour of this hue, saturation and value sits. */
internal fun shadeOf(hsv: FloatArray): Float = if (hsv[1] < 1f) hsv[1] / 2f else 0.5f + (1f - hsv[2]) / 1.2f

/** Opaque ARGB of a Compose colour. */
fun Color.argb(): Int = toArgb() or (0xFF shl 24)
