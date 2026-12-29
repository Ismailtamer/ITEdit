package dev.itedit.feature.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import org.junit.Rule
import org.junit.Test
import androidx.compose.ui.unit.dp
import dev.itedit.core.project.LibraryItem
import java.time.ZoneId

/**
 * Paparazzi screenshot tests for Home (the screen whose bottom bar once filled the whole phone). Reference images live in
 * src/test/snapshots; a layout change shows up as a pixel diff in the CI report.
 */
private const val NOW = 1_800_000_000_000L
private val ITEMS = listOf(
    LibraryItem("1", "Beach trip", "", "", NOW - 3_600_000, NOW - 86_400_000, 95_000_000),
    LibraryItem("2", "رحلة إلى الصحراء مع العائلة والأصدقاء", "", "", NOW - 7_200_000, NOW - 86_400_000, 62_000_000),
    LibraryItem("3", "A very long project name that has to wrap onto a second line and then be cut off", "", "Work", NOW - 5 * 86_400_000L, NOW - 9 * 86_400_000L, 301_000_000),
    LibraryItem("4", "Untitled", "", "", NOW - 40 * 86_400_000L, NOW - 41 * 86_400_000L, 0),
)

@Composable
private fun HomeFrame(dark: Boolean, grid: Boolean) {
    ITEditPreviewTheme(dark) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            HomeScaffold(tab = 0, onTab = {}, onNewProject = {}) {
                LazyVerticalGrid(
                    columns = if (grid) GridCells.Fixed(2) else GridCells.Fixed(1),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(ITEMS, key = { it.id }) { item ->
                        ProjectCard(
                            cover = { m -> Box(m.clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceVariant), Alignment.Center) { Icon(TrackIcons.Movie, null) } },
                            item = item, grid = grid, now = NOW, zone = ZoneId.of("UTC"),
                            isSelected = item.id == "2", selecting = false,
                            onClick = {}, onLongClick = {}, onMore = {},
                        )
                    }
                }
            }
        }
    }
}

class HomeScreenshots {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_5)

    @Test fun homeGridDark() = paparazzi.snapshot { HomeFrame(dark = true, grid = true) }
    @Test fun homeGridLight() = paparazzi.snapshot { HomeFrame(dark = false, grid = true) }
    @Test fun homeListLight() = paparazzi.snapshot { HomeFrame(dark = false, grid = false) }
    @Test fun homeListDarkArabic() = paparazzi.snapshot {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { HomeFrame(dark = true, grid = false) }
    }
}
