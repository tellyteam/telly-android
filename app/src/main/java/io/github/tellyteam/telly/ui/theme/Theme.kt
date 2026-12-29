package io.github.tellyteam.telly.ui.theme

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import io.github.tellyteam.telly.R
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * telly's design tokens: blue-slate, lightly rounded, a soft blue focus glow. Agreed in the
 * browser mockup (mockup/index.html); keep new screens on these rather than ad-hoc values.
 */
object Telly {
    val Background = Color(0xFF151A22)
    val BackgroundHigh = Color(0xFF1F2838)
    val BackgroundLow = Color(0xFF12161D)
    val Surface = Color(0xFF1E2531)
    val SurfaceHigh = Color(0xFF273041)
    val Line = Color(0xFF2F3A4C)
    val Text = Color(0xFFE9EDF2)
    val Muted = Color(0xFF98A4B4)
    val Faint = Color(0xFF8A96A8) // 4.5:1 or more on the background and on cards
    val Accent = Color(0xFF4FC3F7)
    val AccentInk = Color(0xFF062330)
    val AccentSoft = Color(0x294FC3F7) // ~16% accent, for selected/focused fills
    val LogoTile = Color(0xFFEEF2F6) // channel logos read better on a pale tile
    val Warning = Color(0xFFFFB74D) // what an unencrypted connection exposes
    val Error = Color(0xFFFF9287) // something that didn't work; blue is for focus, selection and progress

    val CardShape = RoundedCornerShape(10.dp)
    val ControlShape = RoundedCornerShape(12.dp)
    val RowShape = RoundedCornerShape(8.dp)
    val SmallShape = RoundedCornerShape(6.dp)

    /** The rail's collapsed width; screens start to its right. */
    val RailWidth = 64.dp

    /** Soft light from the top right, fading to the base slate: drawn once, costs nothing per frame. */
    val BackgroundBrush = Brush.radialGradient(
        0f to BackgroundHigh,
        0.55f to Background,
        1f to BackgroundLow,
        radius = 2200f,
        center = androidx.compose.ui.geometry.Offset(1300f, -200f),
    )
}

private val colors = darkColorScheme(
    primary = Telly.Accent,
    onPrimary = Telly.AccentInk,
    background = Telly.Background,
    onBackground = Telly.Text,
    surface = Telly.Surface,
    onSurface = Telly.Text,
    secondary = Telly.Accent,
    onSecondary = Telly.AccentInk,
    secondaryContainer = Telly.SurfaceHigh,
    onSecondaryContainer = Telly.Text,
    surfaceVariant = Telly.SurfaceHigh,
    onSurfaceVariant = Telly.Muted,
    outline = Telly.Line,
    error = Telly.Error,
)

private val shapes = Shapes(
    extraSmall = Telly.SmallShape,
    small = Telly.RowShape,
    medium = Telly.CardShape,
    large = Telly.ControlShape,
    extraLarge = Telly.ControlShape,
)

/**
 * Roboto as drawn. Material's own styles add space between letters and a fixed 24sp line, which every
 * Text here that only sets a size would inherit; the line height follows the text's size instead.
 */
private val typography = Typography().run {
    fun TextStyle.plain() = copy(letterSpacing = 0.sp, lineHeight = 1.35.em)
    Typography(
        displayLarge.plain(), displayMedium.plain(), displaySmall.plain(),
        headlineLarge.plain(), headlineMedium.plain(), headlineSmall.plain(),
        titleLarge.plain(), titleMedium.plain(), titleSmall.plain(),
        bodyLarge.plain(), bodyMedium.plain(), bodySmall.plain(),
        labelLarge.plain(), labelMedium.plain(), labelSmall.plain(),
    )
}

@Composable
fun TellyTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, shapes = shapes, typography = typography, content = content)
}

/**
 * The telly wordmark: one drawing shared by every app and icon (telly-wordmark.svg in telly-brand), sized
 * like text of [fontSize] so callers keep their sizes.
 */
@Composable
fun TellyWordmark(modifier: Modifier = Modifier, fontSize: TextUnit = 28.sp) {
    Image(
        painter = painterResource(R.drawable.telly_wordmark),
        contentDescription = "telly",
        modifier = modifier.height((fontSize.value * 0.96f).dp),
    )
}

/** The app background: soft slate gradient behind every screen. */
fun Modifier.tellyBackground(): Modifier = background(Telly.BackgroundBrush)

/** A visible ring around whatever has D-pad focus; essential on a TV. */
fun Modifier.focusRing(shape: Shape = Telly.RowShape): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    this
        .onFocusChanged { focused = it.isFocused }
        .border(2.dp, if (focused) Telly.Accent else Color.Transparent, shape)
}

/** How long focus effects and row scrolling take; shared so they move as one. */
const val FOCUS_MS = 200

/**
 * Card focus: a blue ring and soft glow, and full brightness (cards rest a little dimmed). Cards
 * never change size, so a row keeps exactly the same height and shape as focus moves along it;
 * scaling the focused card made rows appear to swell and settle on every move. All effects follow
 * one animated value, with the same timing as row scrolling.
 *
 * Kept cheap for TV sticks: the value is read only while drawing, so a move doesn't rebuild the
 * cards on every frame, and dimming is a veil of the page's colour rather than transparency, which
 * would draw every resting card to a layer of its own first.
 */
fun Modifier.focusCard(): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    val amount = animateFloatAsState(if (focused) 1f else 0f, tween(FOCUS_MS, easing = FastOutSlowInEasing), label = "cardFocus")
    this
        .onFocusChanged { focused = it.isFocused }
        .graphicsLayer {
            shadowElevation = 14.dp.toPx() * amount.value
            shape = Telly.CardShape
            clip = false
            ambientShadowColor = Telly.Accent
            spotShadowColor = Telly.Accent
        }
        .drawWithContent {
            drawContent()
            val t = amount.value
            val radius = Telly.CardShape.topStart.toPx(size, this)
            if (t < 1f) drawRoundRect(Telly.BackgroundLow, alpha = 0.18f * (1f - t), cornerRadius = CornerRadius(radius))
            if (t > 0f) {
                val ring = 2.dp.toPx()
                drawRoundRect(
                    Telly.Accent,
                    topLeft = Offset(ring / 2, ring / 2),
                    size = Size(size.width - ring, size.height - ring),
                    cornerRadius = CornerRadius(radius - ring / 2),
                    alpha = t,
                    style = Stroke(ring),
                )
            }
        }
}
