package com.rainw.saltui.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.max

/**
 * 本地歌曲与网络歌曲的匹配：
 * 规则偏保守——歌名（去掉 feat. 段落）要完全一致、歌手至少有一个精确对上，
 * 两边都有时长时还要求时长接近，宁可匹配失败也不乱配。
 * 平台按 网易云 → QQ → 酷我 → 酷狗 的顺序尝试，先命中的平台优先。
 */
object OnlineMatcher {

    private val SOURCES = listOf("wy", "tx", "kw", "kg")

    private val SPACE = Regex("\\s+")
    private val BRACKET_FEAT = Regex(
        "[（(\\[【]\\s*(feat\\.?|ft\\.?|featuring|with)\\b[^）)\\]】]*[）)\\]】]"
    )
    private val BARE_FEAT = Regex("\\s+(feat\\.?|ft\\.?|featuring)\\b.*$")

    /** 批量匹配并保存成功的结果，返回匹配失败的歌曲（保持传入顺序） */
    suspend fun matchAll(
        context: Context,
        songs: List<Song>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): List<Song> = coroutineScope {
        val targets = songs.filter { it.onlineId == null }
        if (targets.isEmpty()) return@coroutineScope emptyList()
        val total = targets.size
        val done = AtomicInteger(0)
        // 音源 JS 引擎有 3 个工作线程，这里限制同时在跑的请求数，避免一次压入过多任务
        val gate = Semaphore(6)
        val hits = targets.map { song ->
            async(Dispatchers.IO) {
                gate.withPermit {
                    val hit = runCatching { matchOne(song) }.getOrNull()
                    val now = done.incrementAndGet()
                    withContext(Dispatchers.Main) { onProgress(now, total) }
                    hit
                }
            }
        }.awaitAll()
        val failed = ArrayList<Song>()
        hits.forEachIndexed { index, hit ->
            val song = targets[index]
            if (hit != null) {
                OnlineMatchStore.put(context, song.key, hit)
            } else {
                failed += song
            }
        }
        failed
    }

    /** 匹配单首歌；找不到可信结果返回 null */
    suspend fun matchOne(song: Song): OnlineSong? = withContext(Dispatchers.IO) {
        if (song.onlineId != null) return@withContext null
        val title = song.title.trim()
        val artist = song.artist.trim()
        if (title.isBlank() || title == "未知曲目") return@withContext null
        if (artist.isBlank() || artist == "未知艺术家") return@withContext null

        val firstArtist = ArtistSongs.split(artist).firstOrNull() ?: artist
        val keyword = "$title $firstArtist".trim()
        for (source in SOURCES) {
            val page = runCatching {
                OnlineMusic.searchPlatform(source, keyword, 1)
            }.getOrNull() ?: continue
            val best = page.songs
                .asSequence()
                .filter { it.source == source || it.id.startsWith("$source|") }
                .mapNotNull { candidate -> score(song, candidate)?.let { candidate to it } }
                .maxByOrNull { it.second }
                ?.first
            if (best != null) return@withContext best
        }
        null
    }

    /** 返回匹配得分；不满足保守规则时返回 null */
    private fun score(local: Song, online: OnlineSong): Int? {
        val localTitle = normalizedTitle(local.title)
        val onlineTitle = normalizedTitle(online.title)
        if (localTitle.isBlank() || onlineTitle.isBlank()) return null
        if (localTitle != onlineTitle) return null

        val localArtists = artistSet(local.artist)
        val onlineArtists = artistSet(online.artist)
        if (localArtists.isEmpty() || onlineArtists.isEmpty()) return null
        if (localArtists.intersect(onlineArtists).isEmpty()) return null

        // 两边都有时长时必须接近，避免同名但不同版本 / 不同翻唱
        if (local.durationMs > 0L && online.durationSec > 0) {
            val diff = abs(local.durationMs - online.durationSec * 1000L)
            val tolerance = max(3000L, (local.durationMs * 0.03).toLong())
            if (diff > tolerance) return null
        }

        var score = 10
        if (normalize(local.title) == normalize(online.title)) score += 2
        score += if (localArtists == onlineArtists) 5 else 3
        val localAlbum = normalize(local.album)
        if (localAlbum.isNotEmpty() && localAlbum == normalize(online.album)) score += 2
        if (local.durationMs > 0L && online.durationSec > 0) {
            val diff = abs(local.durationMs - online.durationSec * 1000L)
            if (diff <= 1500L) score += 2
        }
        return score
    }

    private fun normalize(raw: String): String =
        Normalizer.normalize(raw.trim(), Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
            .replace(SPACE, "")

    /** 歌名归一化：去掉 feat. 段落（括号内外），其余保持原样 */
    private fun normalizedTitle(raw: String): String {
        var text = Normalizer.normalize(raw.trim(), Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
        text = BRACKET_FEAT.replace(text, " ")
        text = BARE_FEAT.replace(text, " ")
        return text.replace(SPACE, "")
    }

    private fun artistSet(raw: String): Set<String> =
        ArtistSongs.split(raw)
            .map { normalize(it) }
            .filter { it.isNotBlank() && it != "未知艺术家" && it != "unknown" }
            .toSet()
}
