package com.bmshud.app.diagnostics

import android.content.Context
import android.os.Process
import kotlin.system.exitProcess

data class AppCrashRecord(
    val timestamp: Long,
    val threadName: String,
    val exceptionType: String,
    val message: String,
    val appStack: List<String>,
)

/**
 * 在本地保存上一次未捕获的 Java/Kotlin 异常，供用户复制匿名诊断时反馈。
 * 记录器不会吞掉崩溃，写入完成后仍交给 Android 原有异常处理器退出进程。
 */
class CrashRecorder(context: Context) {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    @Volatile
    private var installed = false

    fun install() {
        synchronized(this) {
            if (installed) return
            val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                runCatching {
                    save(
                        buildAppCrashRecord(
                            throwable = throwable,
                            timestamp = System.currentTimeMillis(),
                            threadName = thread.name,
                        ),
                    )
                }
                if (previousHandler != null) {
                    previousHandler.uncaughtException(thread, throwable)
                } else {
                    Process.killProcess(Process.myPid())
                    exitProcess(10)
                }
            }
            installed = true
        }
    }

    fun read(): AppCrashRecord? = runCatching {
        val values = preferences.all
        val timestamp = (values[KEY_TIMESTAMP] as? Number)?.toLong()?.takeIf { it > 0 }
            ?: return@runCatching null
        AppCrashRecord(
            timestamp = timestamp,
            threadName = values[KEY_THREAD] as? String ?: "--",
            exceptionType = values[KEY_EXCEPTION_TYPE] as? String ?: "未知异常",
            message = values[KEY_MESSAGE] as? String ?: "",
            appStack = (values[KEY_APP_STACK] as? String)
                .orEmpty()
                .lineSequence()
                .filter(String::isNotBlank)
                .take(MAX_STACK_LINES)
                .toList(),
        )
    }.getOrNull()

    fun clear() {
        preferences.edit().clear().apply()
    }

    private fun save(record: AppCrashRecord) {
        // 崩溃进程可能马上退出，必须同步提交，不能使用 apply()。
        preferences.edit()
            .putLong(KEY_TIMESTAMP, record.timestamp)
            .putString(KEY_THREAD, record.threadName)
            .putString(KEY_EXCEPTION_TYPE, record.exceptionType)
            .putString(KEY_MESSAGE, record.message)
            .putString(KEY_APP_STACK, record.appStack.joinToString("\n"))
            .commit()
    }

    private companion object {
        const val PREFERENCES_NAME = "bms_hud_last_crash"
        const val KEY_TIMESTAMP = "timestamp"
        const val KEY_THREAD = "thread"
        const val KEY_EXCEPTION_TYPE = "exception_type"
        const val KEY_MESSAGE = "message"
        const val KEY_APP_STACK = "app_stack"
        const val MAX_STACK_LINES = 30
    }
}

internal fun buildAppCrashRecord(
    throwable: Throwable,
    timestamp: Long,
    threadName: String,
): AppCrashRecord {
    val chain = mutableListOf<Throwable>()
    var current: Throwable? = throwable
    while (current != null && chain.size < 4 && chain.none { it === current }) {
        chain += current
        current = current.cause
    }

    val exceptionType = chain.joinToString(" <- ") { it.javaClass.name }
    val message = chain.asSequence()
        .mapNotNull(Throwable::message)
        .map(::sanitizeCrashText)
        .firstOrNull(String::isNotBlank)
        .orEmpty()

    val diagnosticStack = buildList {
        chain.forEachIndexed { index, cause ->
            if (index > 0) add("Caused by: ${cause.javaClass.name}")
            cause.stackTrace.asSequence()
                // 正式包类名会被 R8 混淆，不能再通过包名前缀可靠判断应用栈。
                // 调用栈只含类名、方法和行号，不含设备、轨迹或业务数据。
                .take(12)
                .map(::formatStackFrame)
                .forEach(::add)
        }
    }.take(30)

    return AppCrashRecord(
        timestamp = timestamp,
        threadName = sanitizeCrashText(threadName).ifBlank { "--" },
        exceptionType = exceptionType,
        message = message,
        appStack = diagnosticStack,
    )
}

private fun formatStackFrame(frame: StackTraceElement): String {
    val source = when {
        frame.isNativeMethod -> "Native Method"
        frame.fileName == null -> "Unknown Source"
        frame.lineNumber > 0 -> "${frame.fileName}:${frame.lineNumber}"
        else -> frame.fileName
    }
    return "at ${frame.className}.${frame.methodName}($source)"
}

private fun sanitizeCrashText(value: String): String = value
    .replace(Regex("(?:[0-9A-F]{2}:){5}[0-9A-F]{2}", RegexOption.IGNORE_CASE), "[设备地址]")
    .replace(Regex("(?i)(?:[A-Z]:\\\\|/data/|/storage/)[^\\s]+"), "[路径]")
    .replace('\n', ' ')
    .replace('\r', ' ')
    .trim()
    .take(300)
