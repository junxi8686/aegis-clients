// ── SHARED (phase 3 / S3-b) ─────────────────────────────────────────────────
// Moved here from android/app/src/main/java/com/aegis/chat/ui/LoadingUi.kt
// verbatim — 286 lines, 8 top-level declarations, not one body line changed.
//
// It was not a leaf in the S3-a graph: it needed `skeletonBreathing()` (then still
// in the app's `ui/anim/Motion.kt`) and `Avatar()` (then still in
// `ui/Components.kt`). Both live in shared since S3-a (`ui/anim/Motion.kt`,
// `ui/kit/Primitives.kt`), so the file is now a pure move; its two imports
// (`com.aegis.chat.ui.anim.skeletonBreathing`, `com.aegis.chat.i18n.LocalStrings`)
// are unchanged and resolve from here.
//
// Package unchanged (`com.aegis.chat.ui`) → the 20 references in 9 screen files
// (ChatScreens, AuthScreens, RoomFilesScreen, Dialogs, ServerLifecycleScreen,
// MiscScreens, HighlightsScreen, HomeScreens, ProfileTab) need no import edit.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aegis.chat.i18n.LocalStrings
import com.aegis.chat.ui.anim.skeletonBreathing

// ---------------------------------------------------------------------------
// Material 3 (Expressive) loading surfaces shared by the screens.
//
// Production uses the animated arc / shimmer; screenshot tests can pass
// `animated = false` so Robolectric always reaches idle (no infinite frames).
// ---------------------------------------------------------------------------

/**
 * MD3-style loading indicator: a rounded 270° arc that rotates on a tonal
 * track. Visually heavier than the old thin `CircularProgressIndicator`, and it
 * can be frozen ([animated] = false) for deterministic screenshots.
 */
@Composable
fun Md3LoadingIndicator(
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    animated: Boolean = true,
) {
    val angle = if (animated) {
        val transition = rememberInfiniteTransition(label = "md3Loading")
        val rotation by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(1100, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "md3LoadingRotation",
        )
        rotation
    } else {
        0f
    }
    Canvas(modifier = modifier.size(size)) {
        val strokeWidth = this.size.minDimension * 0.11f
        val inset = strokeWidth / 2f
        val arcSize = Size(this.size.width - strokeWidth, this.size.height - strokeWidth)
        drawArc(
            color = trackColor,
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
        )
        rotate(degrees = angle, pivot = center) {
            drawArc(
                color = color,
                startAngle = 20f,
                sweepAngle = 270f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
            )
        }
    }
}

/** Centered loading block with an optional label (whole-page loading states). */
@Composable
fun FullScreenLoading(
    label: String? = null,
    modifier: Modifier = Modifier,
    animated: Boolean = true,
) {
    val s = LocalStrings.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Md3LoadingIndicator(size = 42.dp, animated = animated)
        Text(
            label ?: s.commonLoading,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Shape/line skeleton with a tonal base that breathes: alpha 0.4 ↔ 0.9, 1.2 s per
 * cycle. This is the app's only infinite animation and it only exists while
 * loading (design-guidelines §3); with system animations off it renders a static
 * block at alpha 0.65 instead of burning frames.
 */
@Composable
fun SkeletonBlock(
    modifier: Modifier = Modifier,
    corner: Dp = 12.dp,
    base: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(corner))
            .background(base)
            .skeletonBreathing(),
    )
}

/** One skeleton list row: avatar circle + two text lines. */
@Composable
fun SkeletonListRow(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SkeletonBlock(modifier = Modifier.size(48.dp), corner = 16.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SkeletonBlock(
                modifier = Modifier
                    .fillMaxWidth(0.45f)
                    .height(14.dp),
                corner = 7.dp,
            )
            SkeletonBlock(
                modifier = Modifier
                    .fillMaxWidth(0.8f)
                    .height(11.dp),
                corner = 6.dp,
            )
        }
        Spacer(Modifier.width(24.dp))
    }
}

/** Skeleton rows used while a conversation/member list loads. */
@Composable
fun SkeletonList(
    rows: Int = 5,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        repeat(rows) { SkeletonListRow() }
    }
}

/** Skeleton chat bubbles used while history loads. */
@Composable
fun MessageSkeletonList(
    count: Int = 4,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        repeat(count) { index ->
            val mine = index % 2 == 1
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
            ) {
                SkeletonBlock(
                    modifier = Modifier
                        .fillMaxWidth(if (mine) 0.55f else 0.68f)
                        .height(if (mine) 44.dp else 56.dp),
                    corner = 18.dp,
                )
            }
        }
    }
}

/** Card-shaped skeleton for the posts feed. */
@Composable
fun SkeletonPostCards(
    count: Int = 2,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        repeat(count) { index ->
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SkeletonBlock(modifier = Modifier.size(36.dp), corner = 18.dp)
                        Spacer(Modifier.size(10.dp))
                        SkeletonBlock(
                            modifier = Modifier
                                .fillMaxWidth(0.35f)
                                .height(12.dp),
                            corner = 6.dp,
                        )
                    }
                    SkeletonBlock(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(13.dp),
                        corner = 6.dp,
                    )
                    if (index == 0) {
                        SkeletonBlock(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(120.dp),
                            corner = 14.dp,
                        )
                    }
                }
            }
        }
    }
}

/** Rounded avatar that prefers a real picture and falls back to the initial. */
@Composable
fun ImageOrInitialAvatar(
    image: androidx.compose.ui.graphics.ImageBitmap?,
    text: String,
    color: Color,
    size: Dp = 48.dp,
    corner: Dp = 16.dp,
) {
    if (image != null) {
        androidx.compose.foundation.Image(
            bitmap = image,
            contentDescription = null,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(corner)),
        )
    } else {
        Avatar(text = text, color = color, size = size, corner = corner)
    }
}
