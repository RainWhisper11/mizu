package com.rainw.saltui.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Chat
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Deselect
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Leaderboard
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Share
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

enum class Glyph {
    Menu, Search, Play, Pause, More, Note, Lyrics, Chevron,
    SkipPrev, SkipNext, Repeat, Timer, Wave, ListBullet, Broadcast, Down, Translate,
    Back, Close, MoreVert, Plus, Shuffle, Sort, Checklist, Delete, PlaylistAdd, Remove, Check,
    RepeatOne, Download, LibraryAdd, Share, Refresh, Link, Info, InfoCircle, History,
    Heart, HeartBorder, Edit, Copy, SelectAll, Deselect, Comment, Wifi, Chart,
    TimerOutline, LibraryMusic, Settings, Devices, Scan, AddCircleOutline, Person
}

private fun Glyph.vector(): ImageVector = when (this) {
    Glyph.Menu -> Icons.Rounded.Menu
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
    Glyph.Share -> Icons.Rounded.Share
    Glyph.Refresh -> Icons.Rounded.Refresh
    Glyph.Link -> Icons.Rounded.Link
    Glyph.Info -> Icons.Outlined.Info
    Glyph.InfoCircle -> Icons.Rounded.Info
    Glyph.History -> Icons.Rounded.History
    Glyph.Heart -> Icons.Rounded.Favorite
    Glyph.HeartBorder -> Icons.Rounded.FavoriteBorder
    Glyph.Edit -> Icons.Rounded.Edit
    Glyph.Copy -> Icons.Rounded.ContentCopy
    Glyph.SelectAll -> Icons.Rounded.SelectAll
    Glyph.Deselect -> Icons.Rounded.Deselect
    Glyph.Comment -> Icons.Outlined.Chat
    Glyph.Wifi -> Icons.Rounded.Wifi
    Glyph.Chart -> Icons.Rounded.Leaderboard
    Glyph.TimerOutline -> Icons.Outlined.Timer
    Glyph.LibraryMusic -> Icons.Outlined.LibraryMusic
    Glyph.Settings -> Icons.Outlined.Settings
    Glyph.Devices -> Icons.Outlined.Devices
    Glyph.Scan -> Icons.Rounded.QrCodeScanner
    Glyph.AddCircleOutline -> Icons.Rounded.AddCircleOutline
    Glyph.Person -> Icons.Rounded.Person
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
