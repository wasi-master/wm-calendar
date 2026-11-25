package com.wasimaster.wmcalendar.ui.common

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.ui.kit.LocalMotion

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
 * Swatches, then any colour at all: hue and shade sliders open under them, with the swatch
 * showing what will be picked.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColorPicker(selected: Int, onPick: (Int) -> Unit, modifier: Modifier = Modifier) {
    val known = CALENDAR_COLORS.any { it.first.toInt() == selected }
    var custom by remember { mutableStateOf(!known) }
    Column(modifier) {
        // No gap between the swatches: each sits in a 48dp touch target, which leaves room enough between the circles.
        FlowRow {
            for ((v, name) in CALENDAR_COLORS) Swatch(Color(v), v.toInt() == selected, name) { onPick(v.toInt()) }
            val label = stringResource(R.string.color_custom)
            Box(
                Modifier.minimumInteractiveComponentSize().clip(CircleShape)
                    .clickable { custom = !custom }
                    .semantics { contentDescription = label; this.selected = !known },
                contentAlignment = Alignment.Center,
            ) {
              Box(
                Modifier.size(34.dp).clip(CircleShape)
                    .background(Brush.sweepGradient(listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)))
                    .then(if (!known) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier),
              )
            }
        }
        AnimatedVisibility(custom) { HueShade(selected, onPick) }
    }
}

@Composable
private fun Swatch(c: Color, on: Boolean, name: String, onClick: () -> Unit) {
    val ring by animateDpAsState(if (on) 3.dp else 0.dp, LocalMotion.current.snap(), label = "ring")
    // The circle is 34dp; the touch target around it is the 48dp a finger needs.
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
    val hsv = remember(selected) { FloatArray(3).also { android.graphics.Color.colorToHSV(selected, it) } }
    var hue by remember { mutableFloatStateOf(hsv[0]) }
    // One slider from pale to deep: saturation rises, then value falls.
    var shade by remember { mutableFloatStateOf(shadeOf(hsv)) }
    // The colour these sliders last gave. Any other one came from outside (a swatch tapped
    // while this is open) and the sliders move to it; their own is left alone, since read
    // back through a whole-number colour it would nudge the thumbs under the finger.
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
        return android.graphics.Color.HSVToColor(floatArrayOf(h, sat.coerceIn(0.15f, 1f), v.coerceIn(0.25f, 1f)))
    }
    Column(Modifier.padding(top = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(Color(colour(hue, shade))))
            Text(stringResource(R.string.color_custom), Modifier.padding(start = 12.dp), style = MaterialTheme.typography.labelLarge)
        }
        Box(Modifier.fillMaxWidth().padding(top = 8.dp).height(10.dp).clip(RoundedCornerShape(5.dp)).background(Brush.horizontalGradient((0..6).map { Color.hsv(it * 60f % 360f, 0.8f, 0.9f) })))
        val hueLabel = stringResource(R.string.color_hue)
        val shadeLabel = stringResource(R.string.color_shade)
        Slider(hue, modifier = Modifier.semantics { contentDescription = hueLabel }, onValueChange = { hue = it; colour(hue, shade).let { c -> given = c; onPick(c) } }, valueRange = 0f..359f, colors = SliderDefaults.colors(thumbColor = Color.hsv(hue, 0.8f, 0.9f)))
        Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(Brush.horizontalGradient((0..4).map { Color(colour(hue, it / 4f)) })))
        Slider(shade, modifier = Modifier.semantics { contentDescription = shadeLabel }, onValueChange = { shade = it; colour(hue, shade).let { c -> given = c; onPick(c) } }, valueRange = 0f..1f, colors = SliderDefaults.colors(thumbColor = Color(colour(hue, shade))))
    }
}

/** Where on the pale-to-deep slider a colour of this hue, saturation and value sits. */
internal fun shadeOf(hsv: FloatArray): Float = if (hsv[1] < 1f) hsv[1] / 2f else 0.5f + (1f - hsv[2]) / 1.2f

/** Opaque ARGB of a Compose colour. */
fun Color.argb(): Int = toArgb() or (0xFF shl 24)
