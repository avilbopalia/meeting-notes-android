package com.meetingnotes.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.meetingnotes.app.data.SearchSource
import kotlin.math.abs
import kotlin.math.sin

@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier) {
    Text(
        text = title.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
            .padding(bottom = 8.dp, top = 4.dp)
            .semantics { heading() },
    )
}

/** Decorative or labelled status dot indicator. */
@Composable
fun StatusDot(
    color: Color,
    modifier: Modifier = Modifier,
    description: String? = null,
) {
    Box(
        modifier = modifier
            .size(10.dp)
            .background(color, CircleShape)
            .then(
                if (description != null) {
                    Modifier.semantics { contentDescription = description }
                } else {
                    Modifier.clearAndSetSemantics {}
                }
            ),
    )
}

/** Small icon inside a tonal circle — the app's recurring motif. */
@Composable
fun IconMedallion(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    containerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    iconSize: androidx.compose.ui.unit.Dp = 22.dp,
) {
    Box(
        modifier = modifier.size(44.dp).background(containerColor, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = contentDescription, tint = contentColor, modifier = Modifier.size(iconSize))
    }
}

enum class PillKind { SUCCESS, INFO, ERROR, NEUTRAL }

@Composable
fun StatusPill(text: String, kind: PillKind, modifier: Modifier = Modifier) {
    val (container, content) = when (kind) {
        PillKind.SUCCESS -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        PillKind.INFO -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        PillKind.ERROR -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        PillKind.NEUTRAL -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = container,
        contentColor = content,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (kind == PillKind.SUCCESS) {
                Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(4.dp))
            }
            // One line, always: in a squeezed Row this otherwise wraps per-letter
            // into a tall narrow column (seen on Detail's meta-chip row).
            Text(text, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }
}

/** Segmented pill tab bar with animated selection, used on the Detail screen. */
@Composable
fun PillTabs(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    badges: List<Int> = emptyList(),
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(50),
        color = colors.surfaceVariant,
    ) {
        Row(modifier = Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            options.forEachIndexed { index, label ->
                val selected = index == selectedIndex
                val bg by animateColorAsState(
                    targetValue = if (selected) colors.primary else Color.Transparent,
                    label = "pillTabBg",
                )
                val fg by animateColorAsState(
                    targetValue = if (selected) colors.onPrimary else colors.onSurfaceVariant,
                    label = "pillTabFg",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(RoundedCornerShape(50))
                        .background(bg)
                        .selectable(
                            selected = selected,
                            onClick = { onSelect(index) },
                            role = Role.Tab,
                        )
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            label,
                            style = if (options.size >= 5) {
                                MaterialTheme.typography.labelMedium
                            } else {
                                MaterialTheme.typography.labelLarge
                            },
                            color = fg,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val badge = badges.getOrNull(index) ?: 0
                        if (badge > 0) {
                            Spacer(Modifier.width(4.dp))
                            Box(
                                Modifier.size(19.dp)
                                    .background(MaterialTheme.colorScheme.tertiary, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    if (badge > 99) "99+" else badge.toString(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onTertiary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Live audio waveform: bar heights follow mic level while recording.
 * Idle renders a static frame (no infinite animation/battery drain); while
 * active the phase is read in the draw phase so it doesn't recompose per frame.
 */
@Composable
fun Waveform(
    level: Float,
    recording: Boolean,
    modifier: Modifier = Modifier,
    barCount: Int = 31,
    height: Dp = 36.dp,
) {
    val barColor by animateColorAsState(
        targetValue = if (recording) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
        label = "waveColor",
    )
    val levelState = rememberUpdatedState(level)
    val phaseState: State<Float> = if (recording) {
        val transition = rememberInfiniteTransition(label = "wave")
        transition.animateFloat(
            initialValue = 0f, targetValue = (2f * Math.PI).toFloat(),
            animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart),
            label = "phase",
        )
    } else {
        remember { mutableFloatStateOf(0f) }
    }
    Canvas(
        modifier = modifier
            .height(height)
            .clearAndSetSemantics {
                contentDescription = if (recording) "Audio waveform active" else "Audio waveform idle"
            },
    ) {
        val count = barCount.coerceAtLeast(1)
        val gap = 3.dp.toPx()
        val maxBarWidth = 3.5.dp.toPx()
        val barWidth = ((size.width - gap * (count - 1)) / count)
            .coerceIn(1.dp.toPx(), maxBarWidth)
        val totalWidth = barWidth * count + gap * (count - 1)
        val startX = ((size.width - totalWidth) / 2f).coerceAtLeast(0f)
        val maxBarHeight = size.height * 0.94f
        val minBarHeight = (maxBarHeight * 0.12f).coerceAtLeast(1.dp.toPx())
        val lvl = levelState.value.coerceIn(0f, 1f)
        val phase = phaseState.value
        val barAlpha = if (recording) 0.95f else 0.55f
        repeat(count) { i ->
            val wave = 0.45f + 0.55f * abs(sin(phase + i * 0.65f))
            val centerBoost = 1f - abs(i - count / 2) / (count * 0.7f)
            val h = (minBarHeight + (maxBarHeight - minBarHeight) * lvl * wave *
                centerBoost.coerceIn(0.35f, 1f)).coerceIn(minBarHeight, maxBarHeight)
            val x = startX + i * (barWidth + gap)
            drawRoundRect(
                color = barColor.copy(alpha = barAlpha),
                topLeft = Offset(x, (size.height - h) / 2f),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
            )
        }
    }
}

/** One grouped-settings row: medallion icon, title, optional subtitle, trailing content. */
@Composable
fun SettingsRow(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    toggleChecked: Boolean? = null,
    onToggle: ((Boolean) -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(
                when {
                    toggleChecked != null && onToggle != null -> Modifier
                        .toggleable(value = toggleChecked, role = Role.Switch, onValueChange = onToggle)
                        .semantics(mergeDescendants = true) {}
                    onClick != null -> Modifier
                        .clickable(role = Role.Button, onClick = onClick)
                        .semantics(mergeDescendants = true) {}
                    else -> Modifier
                }
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconMedallion(icon, iconSize = 20.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (trailing != null) trailing()
        else if (onClick != null) {
            Icon(
                Icons.Filled.ChevronRight, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(76.dp)
                .background(
                    Brush.radialGradient(
                        listOf(
                            MaterialTheme.colorScheme.primaryContainer,
                            MaterialTheme.colorScheme.surfaceVariant,
                        )
                    ),
                    CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(36.dp),
                tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(16.dp))
            androidx.compose.material3.Button(onClick = onAction) { Text(actionLabel) }
        }
    }
}

/** Pulsing rings shown behind the record button while recording. */
@Composable
fun PulseRings(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "pulse")
    val scale1 by transition.animateFloat(
        initialValue = 1f, targetValue = 1.45f,
        animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart),
        label = "ring1",
    )
    val scale2 by transition.animateFloat(
        initialValue = 1f, targetValue = 1.45f,
        animationSpec = infiniteRepeatable(
            tween(1800, easing = LinearEasing, delayMillis = 600), RepeatMode.Restart
        ),
        label = "ring2",
    )
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(104.dp).scale(scale2)
                .background(MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f), CircleShape),
        )
        Box(
            Modifier.size(104.dp).scale(scale1)
                .background(MaterialTheme.colorScheme.tertiary.copy(alpha = 0.24f), CircleShape),
        )
    }
}

/** Small pill labelling an AI-participant contribution kind. */
@Composable
fun KindPill(kind: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val (container, content, label) = when (kind) {
        "BOOKMARK" -> Triple(colors.primaryContainer, colors.onPrimaryContainer, "Bookmark")
        "QUESTION" -> Triple(colors.primaryContainer, colors.onPrimaryContainer, "Question")
        "SUGGESTION" -> Triple(colors.surfaceVariant, colors.onSurfaceVariant, "Suggestion")
        "ACTION" -> Triple(colors.tertiaryContainer, colors.onTertiaryContainer, "Action")
        else -> Triple(colors.secondaryContainer, colors.onSecondaryContainer, "Point")
    }
    Surface(modifier = modifier, shape = RoundedCornerShape(50), color = container, contentColor = content) {
        Text(
            label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}


/** True for URLs that are safe to hand to the system browser. */
internal fun isWebUrl(url: String): Boolean {
    val scheme = runCatching { android.net.Uri.parse(url).scheme?.lowercase() }.getOrNull()
    return scheme == "http" || scheme == "https"
}

private fun openWebUrl(uriHandler: UriHandler, url: String) {
    if (isWebUrl(url)) runCatching { uriHandler.openUri(url) }
}

/**
 * Numbered source rows under a Galadriel answer. Each row opens the source URL
 * in the browser and its number matches the [1], [2]... citations in the answer.
 */
@Composable
fun SearchSourcesList(
    sources: List<SearchSource>,
    modifier: Modifier = Modifier,
) {
    if (sources.isEmpty()) return
    val uriHandler = LocalUriHandler.current
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier.padding(start = 4.dp, top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        sources.forEachIndexed { index, source ->
            val host = runCatching { android.net.Uri.parse(source.url).host }.getOrNull()
                ?.removePrefix("www.")
                ?.takeIf { it.isNotBlank() }
                ?: source.url
            val label = source.title.trim().ifBlank { host }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 36.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(role = Role.Button) { openWebUrl(uriHandler, source.url) }
                    .semantics { contentDescription = "Source ${index + 1}: $label" }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "[${index + 1}]",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
                Spacer(Modifier.width(6.dp))
                Icon(
                    Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    "$label \u00b7 $host",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** Answer text where [1], [2]... citations are underlined links to matching sources. */
@Composable
fun ClickableAnswerText(
    answer: String,
    sources: List<SearchSource>,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
) {
    val linkColor = MaterialTheme.colorScheme.primary
    val annotated: AnnotatedString = remember(answer, sources, linkColor) {
        buildAnnotatedString {
            append(answer)
            if (sources.isNotEmpty()) {
                CITATION_REGEX.findAll(answer).forEach { match ->
                    val index = match.groupValues[1].toIntOrNull()?.minus(1) ?: return@forEach
                    val source = sources.getOrNull(index) ?: return@forEach
                    if (!isWebUrl(source.url)) return@forEach
                    addLink(LinkAnnotation.Url(source.url), match.range.first, match.range.last + 1)
                    addStyle(
                        SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline),
                        match.range.first,
                        match.range.last + 1,
                    )
                }
            }
        }
    }
    Text(
        annotated,
        style = MaterialTheme.typography.bodyLarge,
        color = color,
        modifier = modifier,
    )
}

private val CITATION_REGEX = Regex("\\[(\\d+)]")
