package dev.itedit.feature.editor

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.itedit.core.project.LibraryItem
import dev.itedit.core.project.ProjectLibrary
import java.time.ZoneId

/** Cinema Reel Home pieces. Motion is skipped when the phone's animations are off (Remove animations). */
@Composable
private fun rememberAnimationsOn(): Boolean {
    val context = LocalContext.current
    return remember {
        android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    }
}

/** "Continue editing": the most recently edited project as a large cover with a slow drift. Tap opens it. */
@Composable
internal fun ContinueHero(vm: EditorViewModel, item: LibraryItem, now: Long, zone: ZoneId, onClick: () -> Unit) {
    val version by vm.coverVersion.collectAsState()
    val picture by produceState<ImageBitmap?>(null, item.id, item.editedAtMs, version) { value = vm.cover(item) }
    val animated = rememberAnimationsOn()
    val drift = if (animated) {
        val t by rememberInfiniteTransition(label = "drift").animateFloat(
            0f, 1f, infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Reverse), label = "drift",
        )
        t
    } else 0f
    val locale = LocalConfiguration.current.locales[0]
    val meta = ProjectLibrary.dateLabel(item.editedAtMs, now, zone, locale)
    Column(Modifier.fillMaxWidth()) {
        Text(
            "CONTINUE EDITING", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
        )
        Box(Modifier.fillMaxWidth().height(280.dp).clip(RoundedCornerShape(26.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable(onClick = onClick)) {
            picture?.let {
                Image(
                    it, null, Modifier.fillMaxSize().graphicsLayer {
                        val s = 1.08f + 0.08f * drift
                        scaleX = s; scaleY = s; translationX = (drift - 0.5f) * 0.05f * size.width
                    },
                    contentScale = ContentScale.Crop,
                )
            }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 1f to Color(0xE60A0807))))
            Row(Modifier.align(Alignment.BottomStart).padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        item.name, style = MaterialTheme.typography.headlineSmall.copy(textDirection = TextDirection.Content),
                        color = Color(0xFFF5EBDD), maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${ProjectLibrary.durationBadge(item.durationUs)} · $meta", style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFD9CDBB),
                    )
                }
                Box(Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                    Icon(HomeIcons.Play, "Open ${item.name}", tint = MaterialTheme.colorScheme.onPrimary)
                }
            }
        }
    }
}

/** Cards dim and shrink a little as they scroll off the top, so the list feels layered. No-op without animations. */
@Composable
internal fun Modifier.recede(state: LazyGridState, key: Any): Modifier {
    if (!rememberAnimationsOn()) return this
    return graphicsLayer {
        val info = state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } ?: return@graphicsLayer
        val t = (-info.offset.y.toFloat() / info.size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
        val s = 1f - 0.07f * t
        scaleX = s; scaleY = s; alpha = 1f - 0.3f * t
        transformOrigin = TransformOrigin(0.5f, 1f)
    }
}
