package com.rainw.mizu.desktop.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Chat
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.dp

/** 桌面版用到的图标集合，与手机端 Glyph 保持同一套视觉 */
enum class Glyph {
    Search, Play, Pause, More, Note, Lyrics, Chevron, Down,
    SkipPrev, SkipNext, Repeat, RepeatOne, Shuffle, ListBullet, Wave,
    Back, Close, MoreVert, Plus, Sort, Checklist, Delete, PlaylistAdd, Remove, Check,
    Refresh, LibraryAdd, Info, History, Heart, HeartBorder, Edit, LibraryMusic, Settings,
    Timer, TimerOutline, Translate, Broadcast, Comment, Person, Wifi, Link, Chart, Devices, Download,
    ExitFullscreen
}

private fun Glyph.vector(): ImageVector = when (this) {
    Glyph.Search -> Icons.Rounded.Search
    Glyph.Play -> Icons.Rounded.PlayArrow
    Glyph.Pause -> Icons.Rounded.Pause
    Glyph.More -> Icons.Rounded.MoreHoriz
    Glyph.Note -> Icons.Rounded.MusicNote
    Glyph.Lyrics -> Icons.Rounded.Lyrics
    Glyph.Chevron -> Icons.Rounded.KeyboardArrowRight
    Glyph.Down -> Icons.Rounded.KeyboardArrowDown
    Glyph.SkipPrev -> Icons.Rounded.SkipPrevious
    Glyph.SkipNext -> Icons.Rounded.SkipNext
    Glyph.Repeat -> Icons.Rounded.Repeat
    Glyph.RepeatOne -> Icons.Rounded.RepeatOne
    Glyph.Shuffle -> Icons.Rounded.Shuffle
    Glyph.ListBullet -> Icons.Rounded.QueueMusic
    Glyph.Wave -> Icons.Rounded.GraphicEq
    Glyph.Back -> Icons.AutoMirrored.Rounded.ArrowBack
    Glyph.Close -> Icons.Rounded.Close
    Glyph.MoreVert -> Icons.Rounded.MoreVert
    Glyph.Plus -> Icons.Rounded.Add
    Glyph.Sort -> Icons.Rounded.Sort
    Glyph.Checklist -> Icons.Rounded.Checklist
    Glyph.Delete -> Icons.Rounded.Delete
    Glyph.PlaylistAdd -> Icons.Rounded.PlaylistAdd
    Glyph.Remove -> Icons.Rounded.Remove
    Glyph.Check -> Icons.Rounded.Check
    Glyph.Refresh -> Icons.Rounded.Refresh
    Glyph.LibraryAdd -> Icons.Rounded.LibraryAdd
    Glyph.Info -> Icons.Outlined.Info
    Glyph.History -> Icons.Rounded.History
    Glyph.Heart -> Icons.Rounded.Favorite
    Glyph.HeartBorder -> Icons.Rounded.FavoriteBorder
    Glyph.Edit -> Icons.Rounded.Edit
    Glyph.LibraryMusic -> Icons.Outlined.LibraryMusic
    Glyph.Settings -> Icons.Outlined.Settings
    Glyph.Timer -> Icons.Rounded.Timer
    Glyph.TimerOutline -> Icons.Outlined.Timer
    Glyph.Translate -> Icons.Rounded.Translate
    Glyph.Broadcast -> Icons.Rounded.Cast
    Glyph.Comment -> Icons.Outlined.Chat
    Glyph.Person -> Icons.Rounded.Person
    Glyph.Wifi -> Icons.Rounded.Wifi
    Glyph.Link -> Icons.Rounded.Link
    Glyph.Chart -> Icons.Rounded.BarChart
    Glyph.Devices -> Icons.Rounded.Devices
    Glyph.Download -> Icons.Rounded.Download
    Glyph.ExitFullscreen -> Icons.Rounded.FullscreenExit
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
