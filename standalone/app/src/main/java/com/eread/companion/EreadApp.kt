package com.eread.companion

import android.app.Application
import android.content.pm.ApplicationInfo
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class EreadApp : Application() {
    override fun onCreate() {
        super.onCreate()
        runCatching { File(filesDir, "capture_last.png").delete() }
        // 正式包不保留调试用的 OCR 文本
        if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) == 0) {
            runCatching { File(filesDir, "last_ocr.txt").delete() }
        }
        runCatching { BookState.migrate(this) }
        // 截屏人名只在当前会话有效；新进程启动时清掉上次遗留的候选
        runCatching { Store(this).clearAllOcrNames() }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val f = File(filesDir, "crash.log")
                val head = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
                f.appendText("\n===== " + head + " =====\n" + Log.getStackTraceString(error))
            }
            previous?.uncaughtException(thread, error)
        }
    }
}
