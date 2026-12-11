package com.rainw.saltui.data

import android.content.Context

/**
 * 记录最后播放的歌曲与进度，进程被杀后重新打开可恢复（暂停状态）。
 */
object PlaybackStore {

    private const val PREF = "playback"
    private const val KEY_SONG = "song_key"
    private const val KEY_POSITION = "position"

    private fun prefs(context: Context) = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun save(context: Context, songKey: String?, positionMs: Long) {
        prefs(context).edit()
            .putString(KEY_SONG, songKey)
            .putLong(KEY_POSITION, positionMs)
            .apply()
    }

    fun songKey(context: Context): String? = prefs(context).getString(KEY_SONG, null)

    fun position(context: Context): Long = prefs(context).getLong(KEY_POSITION, 0L)
}
