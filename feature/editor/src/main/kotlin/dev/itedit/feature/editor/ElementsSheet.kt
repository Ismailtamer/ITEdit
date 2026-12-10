package dev.itedit.feature.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.itedit.core.project.Elements
import dev.itedit.core.project.TitleShape

/** Elements picker (P3-06c): emoji, stickers, shapes and callouts; each lands at the playhead on a text lane. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ElementsSheet(onPick: (Elements.Element) -> Unit, onDismiss: () -> Unit) {
    var category by rememberSaveable { mutableStateOf(Elements.Category.EMOJI) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Elements", style = MaterialTheme.typography.titleMedium)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (c in Elements.Category.entries) FilterChip(selected = c == category, onClick = { category = c }, label = { Text(c.label) })
            }
            LazyVerticalGrid(GridCells.Adaptive(64.dp), Modifier.height(300.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(Elements.of(category), key = { it.name }) { e ->
                    Box(
                        Modifier.size(64.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF2A3040))
                            .clickable { onPick(e); onDismiss() },
                        contentAlignment = Alignment.Center,
                    ) { ElementThumb(e) }
                }
            }
        }
    }
}

@Composable
private fun ElementThumb(e: Elements.Element) {
    val s = e.style
    val block = s.blocks.firstOrNull()
    when {
        block != null && s.text.isBlank() -> {
            val c = Color(block.color)
            when (block.shape) {
                TitleShape.BAR -> Box(Modifier.size(48.dp, if (block.sizeFraction > 0.03f) 14.dp else 6.dp).clip(RoundedCornerShape(50)).background(c))
                TitleShape.CIRCLE -> Box(Modifier.size(if (block.sizeFraction > 0.1f) 40.dp else 16.dp).clip(CircleShape).background(c))
                else -> Box(Modifier.size(40.dp).clip(RoundedCornerShape(6.dp)).background(c))
            }
        }
        s.boxColor != null -> Text(
            s.shownText, color = Color(s.color), fontWeight = FontWeight.Bold, fontSize = 10.sp, maxLines = 1,
            modifier = Modifier.clip(RoundedCornerShape(50)).background(Color(s.boxColor!!)).padding(horizontal = 6.dp, vertical = 3.dp),
        )
        else -> Text(s.text, fontSize = 30.sp)
    }
}
