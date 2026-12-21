package com.rainw.saltui.data

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 互联调试日志：写入应用私有文件，便于排查同步/传输问题 */
object InterconnectDebug {
    private const val FILE_NAME = "interconnect_debug.log"
    private const val MAX_BYTES = 512L * 1024L
    private val lock = Any()
    private val format = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    fun log(context: Context, message: String) {
        runCatching {
            synchronized(lock) {
                val file = File(context.applicationContext.filesDir, FILE_NAME)
                if (file.length() > MAX_BYTES) {
                    file.writeText("")
                }
                file.appendText("${format.format(Date())} $message\n")
            }
        }
    }
}
