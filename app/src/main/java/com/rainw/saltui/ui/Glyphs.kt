package com.rainw.saltui.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.dp

enum class Glyph {
    Menu, Search, Play, Pause, More, Note, Chevron,
    SkipPrev, SkipNext, Repeat, Timer, Wave, ListBullet, Broadcast, Down, Translate,
    Back, Close, MoreVert, Plus, Shuffle, Sort, Checklist, Delete, PlaylistAdd, Remove, Check,
    RepeatOne, Download, LibraryAdd
}

private fun Glyph.vector(): ImageVector = when (this) {
    Glyph.Menu -> Icons.Rounded.Menu
    Glyph.Search -> Icons.Rounded.Search
    Glyph.Play -> Icons.Rounded.PlayArrow
    Glyph.Pause -> Icons.Rounded.Pause
    Glyph.More -> Icons.Rounded.MoreHoriz
    Glyph.Note -> Icons.Rounded.MusicNote
    Glyph.Chevron -> Icons.Rounded.KeyboardArrowRight
    Glyph.Down -> Icons.Rounded.KeyboardArrowDown
    Glyph.SkipPrev -> Icons.Rounded.SkipPrevious
    Glyph.SkipNext -> Icons.Rounded.SkipNext
    Glyph.Repeat -> Icons.Rounded.Repeat
    Glyph.Timer -> Icons.Rounded.Timer
    Glyph.Wave -> Icons.Rounded.GraphicEq
    Glyph.ListBullet -> Icons.Rounded.QueueMusic
    Glyph.Broadcast -> Icons.Rounded.Cast
    Glyph.Translate -> Icons.Rounded.Translate
    Glyph.Back -> Icons.AutoMirrored.Rounded.ArrowBack
    Glyph.Close -> Icons.Rounded.Close
    Glyph.MoreVert -> Icons.Rounded.MoreVert
    Glyph.Plus -> Icons.Rounded.Add
    Glyph.Shuffle -> Icons.Rounded.Shuffle
    Glyph.Sort -> Icons.Rounded.Sort
    Glyph.Checklist -> Icons.Rounded.Checklist
    Glyph.Delete -> Icons.Rounded.Delete
    Glyph.PlaylistAdd -> Icons.Rounded.PlaylistAdd
    Glyph.Remove -> Icons.Rounded.Remove
    Glyph.Check -> Icons.Rounded.Check
    Glyph.RepeatOne -> Icons.Rounded.RepeatOne
    Glyph.Download -> Icons.Rounded.FileDownload
    Glyph.LibraryAdd -> Icons.Rounded.LibraryAdd
}

@Composable
fun GlyphIcon(
    glyph: Glyph,
    color: Color,
    modifier: Modifier = Modifier
) {
    Image(
        painter = rememberVectorPainter(glyph.vector()),
        contentDescription = null,
        colorFilter = ColorFilter.tint(color),
        modifier = modifier.size(22.dp)
    )
}
