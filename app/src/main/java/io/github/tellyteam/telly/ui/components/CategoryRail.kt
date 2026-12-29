package io.github.tellyteam.telly.ui.components

import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.Icon
import io.github.tellyteam.telly.R
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.tellyteam.telly.ui.theme.Telly

/** What sits at the right of a category: a count, how many are new, or a dot for a new category. */
sealed interface CategoryBadge {
    data class Count(val n: Int) : CategoryBadge
    data class New(val n: Int) : CategoryBadge
    data object Appeared : CategoryBadge
}

/**
 * One category in a page's category column (Live TV, Films, Series): focus outline as on Live TV,
 * the selected one lightly filled. OK opens it; the remote's Menu button or holding OK runs [onPin].
 */
@Composable
fun CategoryRailItem(
    name: String,
    badge: CategoryBadge?,
    selected: Boolean,
    onFocus: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    pinned: Boolean = false,
    onPin: (() -> Unit)? = null,
    focusRequester: FocusRequester? = null,
    /** Drawn before the name. */
    icon: Int? = null,
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .fillMaxWidth()
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocus()
            }
            .border(2.dp, if (focused) Telly.Accent else Color.Transparent, Telly.RowShape)
            .clip(Telly.RowShape)
            .background(
                when {
                    focused -> Telly.AccentSoft
                    selected -> Color.White.copy(alpha = 0.06f)
                    else -> Color.Transparent
                },
            )
            .mediaClick(onClick, onPin)
            .heightIn(min = 38.dp)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(if (pinned) 15.dp else 0.dp)) { if (pinned) PinMark(Modifier.size(9.dp)) }
        if (icon != null) Icon(painterResource(icon), contentDescription = null, tint = if (focused || selected) Color.White else Telly.Muted, modifier = Modifier.padding(end = 6.dp).size(14.dp))
        Text(
            name,
            fontSize = 14.sp,
            color = if (focused || selected) Color.White else Telly.Muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        when (badge) {
            is CategoryBadge.Count -> Text("${badge.n}", fontSize = 12.sp, color = Telly.Faint)
            is CategoryBadge.New -> Text(
                "${badge.n} new",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = Telly.Accent,
                modifier = Modifier.background(Telly.AccentSoft, CircleShape).padding(horizontal = 7.dp, vertical = 3.dp),
            )
            CategoryBadge.Appeared -> Box(Modifier.size(7.dp).background(Telly.Accent, CircleShape))
            null -> Unit
        }
    }
}

/** A heading between groups of categories ("Pinned", "All categories"). */
@Composable
fun CategoryRailHeading(text: String) {
    Text(
        text.uppercase(),
        fontSize = 10.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.2.sp,
        color = Telly.Faint,
        modifier = Modifier.padding(start = 12.dp, top = 12.dp, bottom = 4.dp),
    )
}

/** A small drawing pin: marks a pinned category (★ already means Favourites on Live TV). */
@Composable
fun PinMark(modifier: Modifier = Modifier, color: Color = Telly.Muted) {
    Canvas(modifier) {
        val r = size.minDimension * 0.3f
        drawCircle(color, r, Offset(size.width / 2, r))
        drawLine(color, Offset(size.width / 2, r), Offset(size.width / 2, size.height), strokeWidth = size.width * 0.16f, cap = StrokeCap.Round)
    }
}
