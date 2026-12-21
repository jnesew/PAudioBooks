package io.github.jnesew.paudiobooks.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.jnesew.paudiobooks.R

/** One native action/name, a tooltip for sighted users and a minimum 48dp target. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun IconAction(@DrawableRes icon: Int, label: String, onClick: () -> Unit,
    enabled: Boolean = true, state: String? = null, active: Boolean = false,
    prominent: Boolean = false, seconds: Int? = null, targetSize: Dp = 48.dp) {
    val description = state?.let { stringResource(R.string.action_state, label, it) } ?: label
    TooltipBox(positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(description) } }, state = rememberTooltipState()) {
        IconButton(onClick, enabled = enabled,
            modifier = Modifier.size(targetSize).semantics {
                contentDescription = label
                state?.let { stateDescription = it }
            }, colors = IconButtonDefaults.iconButtonColors(
                containerColor = if (prominent) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent,
                contentColor = if (prominent) MaterialTheme.colorScheme.onPrimary else LocalContentColor.current,
                disabledContainerColor = if (prominent) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
                    else androidx.compose.ui.graphics.Color.Transparent,
                disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f))) {
            Box(Modifier.size(if (prominent) targetSize / 2 else targetSize * (28f / 48f)), contentAlignment = Alignment.Center) {
                Icon(painterResource(icon), null, Modifier.fillMaxSize())
                seconds?.let {
                    // The numeral is part of the glyph. The accessible name includes the full interval.
                    val numeral = with(LocalDensity.current) {
                        (targetSize * if (it >= 100) 0.16f else 0.21f).toSp()
                    }
                    Text(it.toString(), fontSize = numeral, lineHeight = numeral, maxLines = 1,
                        modifier = Modifier.padding(top = targetSize / 12))
                }
                if (active) Box(Modifier.align(Alignment.BottomCenter).offset(y = 6.dp).size(6.dp)
                    .background(MaterialTheme.colorScheme.primary, CircleShape))
            }
        }
    }
}
