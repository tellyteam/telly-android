package io.github.tellyteam.telly.ui.player

import androidx.compose.ui.res.painterResource
import androidx.compose.material3.Icon
import io.github.tellyteam.telly.R
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.tellyteam.telly.ui.theme.Telly

/*
 * The card that sits in the bottom-right corner through an episode's credits (PLAYBACK.md): the
 * next episode, counting down, or the end of the series. Sized to read from the sofa, never over
 * the controls (the player hides it while its controls show).
 */

private val CardWidth = 400.dp
private val CardFill = Color(0xEB151A22) // Telly.Background, letting a little picture through

/** The next episode: when it starts and its title, with a line along the card's foot filling as the minute runs out. */
@Composable
internal fun NextEpisodeCard(state: PlayerUiState, actions: PlayerActions) {
    val secs = state.nextPromptSecs ?: return
    val title = state.nextTitle.orEmpty()
    // Ticks arrive twice a second; easing linearly between them keeps the line moving steadily.
    val filled by animateFloatAsState(state.promptFraction.coerceIn(0f, 1f), tween(500, easing = LinearEasing), label = "filled")
    val starts = state.nextSeason?.let { "$it starts" } ?: "Next episode"

    CreditsCard(
        touch = state.touch,
        onClick = actions.next,
        description = "$starts in $secs seconds: $title",
        progress = filled,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "$starts in ${secs}s",
                fontSize = 13.sp,
                color = Telly.Muted,
                maxLines = 1,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
            Text(
                title,
                fontSize = 17.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.SemiBold,
                color = Telly.Text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
            Spacer(Modifier.height(10.dp))
            Hints(state.touch, "Play now", actions.next, actions.dismissPrompt)
        }
    }
}

/** The series' last episode: nothing to count down to, so the credits say it's the end. */
@Composable
internal fun SeriesEndCard(state: PlayerUiState, actions: PlayerActions) {
    CreditsCard(
        touch = state.touch,
        onClick = actions.close,
        description = "Last episode of ${state.title}. New episodes will appear in Continue watching.",
    ) {
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(Telly.AccentSoft).border(1.5.dp, Telly.Accent, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = Telly.Accent, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f)) {
            Text("Last episode", fontSize = 13.sp, color = Telly.Muted)
            Text(
                state.title,
                fontSize = 17.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.SemiBold,
                color = Telly.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
            Text(
                "New episodes will appear in Continue watching.",
                fontSize = 14.sp,
                lineHeight = 19.sp,
                color = Telly.Muted,
                modifier = Modifier.padding(top = 4.dp),
            )
            Spacer(Modifier.height(10.dp))
            Hints(state.touch, "Close", actions.close, actions.dismissPrompt)
        }
    }
}

/** [progress], 0..1: a thin accent line along the card's foot, or none. */
@Composable
private fun CreditsCard(
    touch: Boolean,
    onClick: () -> Unit,
    description: String,
    progress: Float? = null,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        Modifier
            .padding(end = 36.dp, bottom = 32.dp)
            .width(CardWidth)
            .clip(Telly.ControlShape)
            .background(CardFill)
            .border(1.dp, Telly.Line, Telly.ControlShape)
            .drawWithContent {
                drawContent()
                if (progress != null) {
                    val h = 3.dp.toPx()
                    drawRect(Telly.Accent, topLeft = Offset(0f, size.height - h), size = Size(size.width * progress, h))
                }
            }
            .then(if (touch) Modifier.clickable(onClick = onClick) else Modifier)
            .semantics(mergeDescendants = true) { contentDescription = description }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** What the remote's keys do here; on a touch screen, buttons that do the same. */
@Composable
private fun Hints(touch: Boolean, action: String, onAction: () -> Unit, onHide: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        if (touch) {
            Text(
                action,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = Telly.AccentInk,
                modifier = Modifier.clip(Telly.SmallShape).background(Telly.Accent).clickable(onClick = onAction)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            )
            Text(
                "Hide",
                fontSize = 14.sp,
                color = Telly.Muted,
                modifier = Modifier.clip(Telly.SmallShape).clickable(onClick = onHide).padding(horizontal = 10.dp, vertical = 8.dp),
            )
        } else {
            KeyHint("OK", action)
            KeyHint("Back", "Hide")
        }
    }
}

@Composable
private fun KeyHint(key: String, label: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            key,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = Telly.Text,
            modifier = Modifier.border(1.dp, Telly.Faint, Telly.SmallShape).padding(horizontal = 6.dp, vertical = 1.dp),
        )
        Text(label, fontSize = 13.sp, color = Telly.Muted)
    }
}
