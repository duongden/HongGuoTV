// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.content.Context
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale

/**
 * 轻量诊断日志 + 崩溃捕获（仅用于真机排查，不影响正常逻辑）。
 *
 * - [log] 把关键事件（评论点击、切剧、画面层绑定等）同时写进 logcat 和内存环形缓冲；
 * - 未捕获异常发生时，把「最近事件 + 完整堆栈」同步写到 filesDir 下的报告文件，
 *   然后交回系统默认 handler，保持原本的崩溃行为不变；
 * - 下次启动由 ComposeActivity 读取并弹出报告，免去连 adb 抓 logcat。
 */
object CrashReporter {
    private const val TAG = "HJDiag"
    private const val FILE_NAME = "hj_crash_report.txt"
    private const val MAX_EVENTS = 250

    private val events = Collections.synchronizedList(ArrayList<String>())
    private val installLock = Any()
    private var installed = false

    /** 越早安装越好：在 ViewModel / JS runtime 创建之前。幂等。 */
    fun install(context: Context) {
        if (installed) return
        synchronized(installLock) {
            if (installed) return
            installed = true
            val app = context.applicationContext
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            val dir = app.filesDir
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                runCatching { persist(dir, thread, throwable) }
                if (previous != null) {
                    previous.uncaughtException(thread, throwable)
                } else {
                    Log.e(TAG, "Uncaught exception on ${thread.name}", throwable)
                    android.os.Process.killProcess(android.os.Process.myPid())
                    kotlin.system.exitProcess(10)
                }
            }
            Log.i(TAG, "CrashReporter installed")
        }
    }

    /** 关键事件落环形缓冲，崩溃时随堆栈一起落盘。 */
    fun log(tag: String, message: String) {
        val line = "${now()} [$tag] $message"
        runCatching { Log.d(TAG, line) }
        synchronized(events) {
            events.add(line)
            while (events.size > MAX_EVENTS) events.removeAt(0)
        }
    }

    private fun persist(dir: File, thread: Thread, throwable: Throwable) {
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val snapshot = synchronized(events) { events.toList() }
        val text = buildString {
            append("===== 崩溃时间: ${now()} =====\n")
            append("线程: ${thread.name}\n")
            append("===== 最近事件 (${snapshot.size}) =====\n")
            snapshot.forEach { append(it).append('\n') }
            append("\n===== 崩溃堆栈 =====\n")
            append(sw.toString())
        }
        File(dir, FILE_NAME).writeText(text)
    }

    /** 读取并删除上次崩溃报告；没有则返回 null。 */
    fun consumeReport(context: Context): String? {
        val file = File(context.filesDir, FILE_NAME)
        if (!file.exists()) return null
        val text = runCatching { file.readText() }.getOrNull()
        runCatching { file.delete() }
        return text?.takeIf { it.isNotBlank() }
    }

    private fun now(): String =
        SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.getDefault()).format(Date())
}
