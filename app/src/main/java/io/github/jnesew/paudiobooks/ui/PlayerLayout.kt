package io.github.jnesew.paudiobooks.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.jnesew.paudiobooks.R

internal data class TransportSizes(val play: Dp, val skip: Dp, val secondary: Dp, val split: Boolean = false)

private fun transportSizes(width: Dp, height: Dp) = when {
    width >= 380.dp && height >= 720.dp -> TransportSizes(80.dp, 64.dp, 56.dp)
    width >= 304.dp && height >= 600.dp -> TransportSizes(72.dp, 56.dp, 48.dp)
    else -> TransportSizes(64.dp, 48.dp, 48.dp, split = width < 260.dp)
}

@Composable
internal fun PlayerLayout(
    onClose: () -> Unit,
    cover: @Composable (Modifier) -> Unit,
    metadata: @Composable () -> Unit,
    timeline: @Composable () -> Unit,
    transport: @Composable (TransportSizes) -> Unit,
    utilities: @Composable (Dp) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.Center) {
        val wide = maxWidth >= 600.dp && maxWidth > maxHeight
        val compact = maxHeight < 600.dp || maxWidth < 344.dp
        val margin = when {
            maxWidth < 284.dp -> 0.dp
            compact -> 12.dp
            maxWidth >= 440.dp -> 24.dp
            else -> 20.dp
        }
        val fontScale = LocalDensity.current.fontScale
        val artLimit = minOf(300.dp, maxHeight * if (maxWidth >= 600.dp) 0.35f else 0.32f)
        // Keep a scrollable fallback when even the fixed rows exceed the viewport.
        val height = maxOf(maxHeight, if (wide) 208.dp else if (maxWidth < 284.dp) 368.dp else 304.dp)
        Row(Modifier.widthIn(max = 960.dp).fillMaxWidth().verticalScroll(rememberScrollState())
            .height(height).padding(horizontal = margin, vertical = if (compact) 0.dp else 12.dp),
            horizontalArrangement = Arrangement.Center) {
            if (wide) {
                Column(Modifier.weight(0.44f).fillMaxHeight()) {
                    PlayerHeader(onClose)
                    PlayerInfo(Modifier.weight(1f), artLimit, fontScale, cover, metadata)
                }
                Spacer(Modifier.width(20.dp))
            }
            val pane = if (wide) Modifier.weight(0.56f) else Modifier.widthIn(max = 480.dp).fillMaxWidth()
            BoxWithConstraints(pane.fillMaxHeight(), contentAlignment = Alignment.Center) {
                val sizes = transportSizes(minOf(maxWidth, 480.dp), maxHeight)
                val utilityLimit = if (maxWidth < 256.dp) 112.dp else 64.dp
                Column(Modifier.widthIn(max = 480.dp).fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center) {
                    // Measure the buttons first. Give the timeline all remaining space on
                    // wide screens, keeping a minimum reading area in the stacked layout.
                    if (wide) {
                        PlayerTimeline(Modifier.weight(1f, fill = false), timeline)
                    } else {
                        PlayerHeader(onClose)
                        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                            val limit = (maxHeight - 48.dp).coerceAtLeast(48.dp)
                            Column(Modifier.fillMaxSize()) {
                                PlayerInfo(Modifier.weight(1f), artLimit, fontScale, cover, metadata)
                                PlayerTimeline(Modifier.heightIn(max = limit), timeline)
                            }
                        }
                    }
                    transport(sizes)
                    Box(Modifier.fillMaxWidth().heightIn(max = utilityLimit)
                        .verticalScroll(rememberScrollState())) { utilities(sizes.secondary) }
                }
            }
        }
    }
}

@Composable
private fun PlayerTimeline(modifier: Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally) {
        content()
    }
}

@Composable
private fun PlayerHeader(onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconAction(R.drawable.ic_collapse, stringResource(R.string.collapse_player), onClose)
        Text(stringResource(R.string.player), Modifier.weight(1f), textAlign = TextAlign.Center,
            style = MaterialTheme.typography.titleLarge, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        Spacer(Modifier.width(48.dp))
    }
}

@Composable
private fun PlayerInfo(
    modifier: Modifier,
    artLimit: Dp,
    fontScale: Float,
    cover: @Composable (Modifier) -> Unit,
    metadata: @Composable () -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val artWidth = minOf(maxWidth, 360.dp)
        val art = minOf(artLimit, maxHeight - 124.dp * fontScale)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            if (art >= 48.dp) {
                cover(Modifier.sizeIn(maxWidth = artWidth, maxHeight = art))
                Spacer(Modifier.height(12.dp))
            }
            metadata()
        }
    }
}
