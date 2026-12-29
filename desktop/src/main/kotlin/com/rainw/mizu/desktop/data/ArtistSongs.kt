package com.rainw.mizu.desktop.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 歌手页在线取歌的一页结果 */
data class ArtistOnlinePage(
    val songs: List<Song>,
    val isEnd: Boolean
)

/**
 * 歌手维度的取歌：把「A / B」这类多人署名拆开，再按歌手筛本地和网络歌曲。
 * 网络侧用网易云搜索按歌手名搜索，再要求署名里能精确对上这个名字。
 */
object ArtistSongs {

    // 常见的多人分隔符：斜杠、逗号、顿号、&、分号、加号、feat. / ft. / with / 单独的 x
    private val SEPARATOR = Regex(
        """\s*(?:/|,|，|、|&|;|；|\+|×|\bfeat\.?|\bft\.?|\bwith\b|\bx\b)\s*""",
        RegexOption.IGNORE_CASE
    )

    /** 拆分多人歌手名，去掉空白与重复项 */
    fun split(raw: String): List<String> =
        raw.split(SEPARATOR)
            .map { it.trim() }
            .filter { it.isNotBlank() && it != "未知艺术家" }
            .distinctBy { it.lowercase() }

    /** 这首歌的署名里是否有这位歌手（忽略大小写，按拆分后的名字精确比较） */
    fun contains(artistText: String, name: String): Boolean {
        if (artistText.equals(name, ignoreCase = true)) return true
        return split(artistText).any { it.equals(name, ignoreCase = true) }
    }

    /** 本地媒体库里这位歌手参与的歌曲 */
    fun localSongs(name: String, songs: List<Song>): List<Song> =
        songs.filter { contains(it.artist, name) }

    /** 网络音源里这位歌手参与的歌曲：搜索后只保留署名精确对上的条目 */
    suspend fun onlineSongs(name: String, offset: Int = 0, limit: Int = 30): ArtistOnlinePage =
        withContext(Dispatchers.IO) {
            val result = NeteaseOnline.search(name, limit = limit, offset = offset)
            ArtistOnlinePage(
                songs = result.filter { contains(it.artist, name) }.map { it.toSong() },
                isEnd = result.size < limit
            )
        }
}
