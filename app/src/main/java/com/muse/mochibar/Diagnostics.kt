package com.muse.mochibar

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Exit diagnostics for the "returns to launcher after animation" bug.
 *
 * v1/v2/v3.1 all exited to the launcher around 59/64 -> flash/Saved on
 * the user's Xiaomi 15, with no crash dialog. No finish()/moveTaskToBack
 * exists in the code, so v3.2 ships as a diagnosable build:
 *  - every animation/lifecycle step is written synchronously (commit)
 *    with a timestamp, so the last surviving step pinpoints where the
 *    process died even on a native abort / SIGKILL;
 *  - a session marker distinguishes a clean exit (onDestroy ran) from
 *    an abnormal one;
 *  - on next launch, ApplicationExitInfo (API 30+) is read for the
 *    system-recorded reason (CRASH / CRASH_NATIVE / LOW_MEMORY /
 *    SIGNALED / USER_REQUESTED / ...) and shown in a dialog the user
 *    can screenshot, together with the last steps and any Java stack.
 */
object Diagnostics {
    private const val PREFS = "diag"
    private const val KEY_STEPS = "steps"
    private const val KEY_CLEAN = "session_clean"
    private const val KEY_SESSION_START = "session_start"

    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun stamp(): String =
        SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date())

    /** Synchronous step log; only called on transitions, never per frame. */
    fun step(ctx: Context, name: String) {
        try {
            val p = prefs(ctx)
            val prev = p.getString(KEY_STEPS, "") ?: ""
            val lines = (prev + "\n" + stamp() + "  " + name)
                .split("\n").filter { it.isNotBlank() }.takeLast(24)
            p.edit().putString(KEY_STEPS, lines.joinToString("\n")).commit()
        } catch (t: Throwable) { /* diagnostics must never crash the app */ }
    }

    fun steps(ctx: Context): String = prefs(ctx).getString(KEY_STEPS, "") ?: ""

    /** Call at process start: returns true if previous session died abnormally. */
    fun beginSession(ctx: Context): Boolean {
        val p = prefs(ctx)
        val hadPrevious = p.contains(KEY_SESSION_START)
        val wasClean = p.getBoolean(KEY_CLEAN, true)
        p.edit()
            .putBoolean(KEY_CLEAN, false)
            .putLong(KEY_SESSION_START, System.currentTimeMillis())
            .commit()
        return hadPrevious && !wasClean
    }

    /** Call from onDestroy: a normal exit (back / swipe-away) reaches here. */
    fun markCleanExit(ctx: Context) {
        try {
            prefs(ctx).edit().putBoolean(KEY_CLEAN, true).commit()
        } catch (t: Throwable) { /* ignore */ }
    }

    fun clear(ctx: Context) {
        try {
            prefs(ctx).edit().remove(KEY_STEPS).commit()
            ctx.getSharedPreferences("crash", Context.MODE_PRIVATE)
                .edit().remove("last").remove("at").commit()
        } catch (t: Throwable) { /* ignore */ }
    }

    /** System-recorded exit reason of the most recent previous process. */
    fun lastExitInfo(ctx: Context): String {
        if (Build.VERSION.SDK_INT < 30) return "ApplicationExitInfo 需要 Android 11+"
        return try {
            val am = ctx.getSystemService(ActivityManager::class.java)
            val list = am.getHistoricalProcessExitReasons(ctx.packageName, 0, 3)
            if (list.isEmpty()) return "系统无退出记录"
            list.joinToString("\n") { info ->
                val when_ = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)
                    .format(Date(info.timestamp))
                "$when_  ${reasonName(info.reason)} status=${info.status}" +
                    (info.description?.let { "  $it" } ?: "") +
                    "  pss=${info.pss / 1024}MB rss=${info.rss / 1024}MB"
            }
        } catch (t: Throwable) {
            "读取退出原因失败: ${t.message}"
        }
    }

    private fun reasonName(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_UNKNOWN -> "UNKNOWN"
        ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF(主动退出)"
        ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED(被信号杀死)"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY(内存不足被杀)"
        ApplicationExitInfo.REASON_CRASH -> "CRASH(Java崩溃)"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE(原生崩溃)"
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INIT_FAILURE"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "PERMISSION_CHANGE"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED(用户划掉)"
        ApplicationExitInfo.REASON_USER_STOPPED -> "USER_STOPPED"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "DEPENDENCY_DIED"
        ApplicationExitInfo.REASON_OTHER -> "OTHER"
        ApplicationExitInfo.REASON_FREEZER -> "FREEZER(冻结)"
        else -> "REASON_$reason"
    }

    /**
     * System-saved crash trace of the most recent abnormal exit
     * (ApplicationExitInfo.traceInputStream, API 30+). This is the
     * stack the system captured even when our own handler could not
     * persist one (v3.2 flash crash left none), so the next crash —
     * if any — is directly readable from the dialog screenshot.
     */
    fun systemTrace(ctx: Context): String? {
        if (Build.VERSION.SDK_INT < 30) return null
        return try {
            val am = ctx.getSystemService(ActivityManager::class.java)
            val list = am.getHistoricalProcessExitReasons(ctx.packageName, 0, 3)
            for (info in list) {
                if (info.reason == ApplicationExitInfo.REASON_CRASH ||
                    info.reason == ApplicationExitInfo.REASON_CRASH_NATIVE ||
                    info.reason == ApplicationExitInfo.REASON_ANR) {
                    val stream = info.traceInputStream ?: continue
                    val text = stream.bufferedReader().use { it.readText() }
                    if (text.isNotBlank()) return text.take(3000)
                }
            }
            null
        } catch (t: Throwable) {
            null
        }
    }

    /** Full report shown in the launch dialog for screenshotting. */
    fun report(ctx: Context): String {
        val crash = CrashGuard.last(ctx)
        val sysTrace = systemTrace(ctx)
        return buildString {
            append("上次退出原因（系统记录）:\n")
            append(lastExitInfo(ctx))
            append("\n\n最后步骤日志:\n")
            append(steps(ctx).ifBlank { "(无)" })
            if (!crash.isNullOrBlank()) {
                append("\n\nJava 崩溃堆栈:\n")
                append(crash.take(2500))
            }
            if (!sysTrace.isNullOrBlank()) {
                append("\n\n系统保存的崩溃堆栈:\n")
                append(sysTrace)
            }
        }
    }
}
