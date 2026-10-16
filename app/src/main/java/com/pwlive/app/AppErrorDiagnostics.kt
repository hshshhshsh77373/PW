package com.pwlive.app

import android.app.Application
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.lang.ref.WeakReference
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

data class AppErrorRecord(
    val id: String,
    val timestampMs: Long,
    val category: String,
    val title: String,
    val message: String,
    val details: String,
    val source: String
) {
    fun copyText(): String = buildString {
        appendLine(title)
        appendLine("Time: $timestampMs")
        appendLine("Type: $category")
        if (source.isNotBlank()) appendLine("Source: $source")
        if (message.isNotBlank()) {
            appendLine()
            appendLine(message)
        }
        if (details.isNotBlank()) {
            appendLine()
            append(details)
        }
    }
}

/**
 * Private, on-device error history. One file per event keeps ANR traces and
 * crash stacks out of SharedPreferences and allows a fatal handler to flush
 * an entry synchronously before Android terminates the process.
 */
object AppErrorDiagnostics {
    private const val DIRECTORY_NAME = "error-history"
    private const val LAST_EXIT_IMPORT_PREFS = "pw_error_exit_import"
    private const val LAST_EXIT_TIMESTAMP_KEY = "last_imported_exit_timestamp"
    private const val MAX_EXIT_TRACE_BYTES = 2 * 1024 * 1024
    private const val MAX_DETAILS_CHARS = 2 * 1024 * 1024

    private val lock = Any()
    private val listeners = CopyOnWriteArrayList<WeakReference<() -> Unit>>()

    fun isWebConsoleCategory(category: String): Boolean = category.startsWith("WEB_")

    fun addListener(listener: () -> Unit) {
        listeners.forEach { reference ->
            val current = reference.get()
            if (current == null || current === listener) listeners.remove(reference)
        }
        listeners.add(WeakReference(listener))
    }

    fun removeListener(listener: () -> Unit) {
        listeners.forEach { reference ->
            val current = reference.get()
            if (current == null || current === listener) listeners.remove(reference)
        }
    }

    fun record(
        context: android.content.Context,
        category: String,
        title: String,
        message: String,
        details: String = "",
        source: String = "",
        timestampMs: Long = System.currentTimeMillis(),
        forceSync: Boolean = false
    ): AppErrorRecord {
        val savedDetails = if (details.length > MAX_DETAILS_CHARS) {
            details.take(MAX_DETAILS_CHARS) + "\n[Diagnostic details truncated at the 2 MiB limit]"
        } else {
            details
        }
        val record = AppErrorRecord(
            id = UUID.randomUUID().toString(),
            timestampMs = timestampMs,
            category = category.take(80),
            title = title.take(240),
            message = message.take(16_000),
            details = savedDetails,
            source = source.take(4_000)
        )
        synchronized(lock) {
            val directory = recordsDirectory(context)
            if (!directory.exists() && !directory.mkdirs()) {
                throw IllegalStateException("Could not create the private error history directory")
            }
            val previousDuplicates = directory
                .listFiles { file -> file.isFile && file.name.endsWith(".json") }
                .orEmpty()
                .filter { file ->
                    runCatching { JSONObject(file.readText(StandardCharsets.UTF_8)).toRecord() }
                        .getOrNull()
                        ?.let { it.id != record.id && it.category == record.category && it.message == record.message }
                        ?: false
                }
            val target = File(directory, "${record.id}.json")
            val temporary = File(directory, ".${record.id}.tmp")
            val bytes = record.toJson().toString().toByteArray(StandardCharsets.UTF_8)
            FileOutputStream(temporary).use { output ->
                output.write(bytes)
                if (forceSync) output.fd.sync()
            }
            if (!temporary.renameTo(target)) {
                temporary.copyTo(target, overwrite = true)
                temporary.delete()
            }
            previousDuplicates.forEach { it.delete() }
        }
        notifyListeners()
        return record
    }

    fun load(context: android.content.Context): List<AppErrorRecord> = synchronized(lock) {
        val parsedRecords = recordsDirectory(context)
            .listFiles { file -> file.isFile && file.name.endsWith(".json") }
            .orEmpty()
            .mapNotNull { file ->
                runCatching {
                    file to JSONObject(file.readText(StandardCharsets.UTF_8)).toRecord()
                }.getOrNull()
            }
            .sortedWith(
                compareByDescending<Pair<File, AppErrorRecord>> { it.second.timestampMs }
                    .thenByDescending { it.first.lastModified() }
            )
        val seenMessages = HashSet<Pair<String, String>>()
        parsedRecords.mapNotNull { (file, record) ->
            if (seenMessages.add(record.category to record.message)) {
                record
            } else {
                file.delete()
                null
            }
        }
    }

    fun delete(context: android.content.Context, id: String): Boolean {
        val deleted = synchronized(lock) {
            val safeId = id.takeIf { it.matches(Regex("[0-9a-fA-F-]{36}")) } ?: return false
            val file = File(recordsDirectory(context), "$safeId.json")
            !file.exists() || file.delete()
        }
        if (deleted) notifyListeners()
        return deleted
    }

    fun clear(context: android.content.Context, webConsoleOnly: Boolean? = null): Boolean {
        val success = synchronized(lock) {
            val directory = recordsDirectory(context)
            val files = directory.listFiles().orEmpty().filter { file ->
                if (!file.isFile || webConsoleOnly == null) {
                    true
                } else {
                    runCatching {
                        val record = JSONObject(file.readText(StandardCharsets.UTF_8)).toRecord()
                        isWebConsoleCategory(record.category) == webConsoleOnly
                    }.getOrDefault(false)
                }
            }
            files.all { !it.isFile || it.delete() }
        }
        if (success) notifyListeners()
        return success
    }

    private fun recordsDirectory(context: android.content.Context): File =
        File(context.applicationContext.noBackupFilesDir, DIRECTORY_NAME)

    private fun AppErrorRecord.toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("timestampMs", timestampMs)
        put("category", category)
        put("title", title)
        put("message", message)
        put("details", details)
        put("source", source)
    }

    private fun JSONObject.toRecord() = AppErrorRecord(
        id = getString("id"),
        timestampMs = getLong("timestampMs"),
        category = optString("category"),
        title = optString("title"),
        message = optString("message"),
        details = optString("details"),
        source = optString("source")
    )

    private fun notifyListeners() {
        listeners.forEach { reference ->
            val listener = reference.get()
            if (listener == null) {
                listeners.remove(reference)
            } else {
                runCatching { listener() }
            }
        }
    }

    /**
     * Imports OS-maintained exit records on Android 11+, including ANR traces
     * and native crash traces that cannot be read from the live app process.
     */
    fun importHistoricalProcessExits(application: Application) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return

        val preferences = application.getSharedPreferences(
            LAST_EXIT_IMPORT_PREFS,
            android.content.Context.MODE_PRIVATE
        )
        val lastImportedTimestamp = preferences.getLong(LAST_EXIT_TIMESTAMP_KEY, 0L)
        val activityManager = application.getSystemService(ActivityManager::class.java) ?: return
        val exits: List<ApplicationExitInfo> = runCatching {
            activityManager.getHistoricalProcessExitReasons(application.packageName, 0, 32)
        }.getOrDefault(emptyList())

        var latestTimestamp = lastImportedTimestamp
        exits.asSequence()
            .filter { it.timestamp > lastImportedTimestamp }
            .sortedBy { it.timestamp }
            .forEach { exit ->
                latestTimestamp = maxOf(latestTimestamp, exit.timestamp)
                val categoryAndTitle = exitCategory(exit.reason) ?: return@forEach
                val trace = readExitTrace(exit)
                val details = buildString {
                    append("Android process exit record")
                    append("\nReason code: ${exit.reason}")
                    append("\nProcess: ${exit.processName ?: application.packageName}")
                    append("\nExit status: ${exit.status}")
                    exit.description?.takeIf { it.isNotBlank() }?.let {
                        append("\nDescription: ")
                        append(it)
                    }
                    if (trace.isNotBlank()) {
                        append("\n\nSystem trace:\n")
                        append(trace)
                    }
                }
                val source = exit.processName ?: application.packageName
                val duplicateAlreadyRecorded = load(application).any {
                    it.category == categoryAndTitle.first &&
                        kotlin.math.abs(it.timestampMs - exit.timestamp) < 15_000L
                }
                if (!duplicateAlreadyRecorded) {
                    runCatching {
                        record(
                            context = application,
                            category = categoryAndTitle.first,
                            title = categoryAndTitle.second,
                            message = exit.description?.takeIf { it.isNotBlank() }
                                ?: "Android recorded an unexpected process exit.",
                            details = details,
                            source = source,
                            timestampMs = exit.timestamp,
                            forceSync = true
                        )
                    }
                }
            }

        if (latestTimestamp > lastImportedTimestamp) {
            preferences.edit()
                .putLong(LAST_EXIT_TIMESTAMP_KEY, latestTimestamp)
                .commit()
        }
    }

    private fun exitCategory(reason: Int): Pair<String, String>? = when (reason) {
        ApplicationExitInfo.REASON_ANR -> "ANR" to "Application not responding"
        ApplicationExitInfo.REASON_CRASH -> "FATAL_CRASH" to "Uncaught Java crash"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "NATIVE_CRASH" to "Native process crash"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY" to "Process stopped for low memory"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE ->
            "STARTUP_FAILURE" to "Application startup failure"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE ->
            "RESOURCE_EXIT" to "Process stopped for excessive resource use"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED ->
            "DEPENDENCY_EXIT" to "Required process stopped unexpectedly"
        ApplicationExitInfo.REASON_OTHER -> "PROCESS_EXIT" to "Unexpected process exit"
        else -> null
    }

    private fun readExitTrace(exit: ApplicationExitInfo): String {
        return runCatching {
            val input = exit.traceInputStream ?: return@runCatching ""
            input.use {
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8 * 1024)
                var total = 0
                while (total < MAX_EXIT_TRACE_BYTES) {
                    val count = it.read(
                        buffer,
                        0,
                        minOf(buffer.size, MAX_EXIT_TRACE_BYTES - total)
                    )
                    if (count <= 0) break
                    output.write(buffer, 0, count)
                    total += count
                }
                output.toString("UTF-8")
            }
        }.getOrDefault("")
    }
}

class PwApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        installUncaughtExceptionHandler()
        AppErrorDiagnostics.importHistoricalProcessExits(this)
        startAnrWatchdog()
    }

    private fun installUncaughtExceptionHandler() {
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val details = java.io.StringWriter().also { writer ->
                    throwable.printStackTrace(java.io.PrintWriter(writer))
                }.toString()
                AppErrorDiagnostics.record(
                    context = this,
                    category = "FATAL_CRASH",
                    title = "Uncaught Java crash",
                    message = throwable.message ?: throwable.javaClass.name,
                    details = details,
                    source = "Thread: ${thread.name}",
                    forceSync = true
                )
            }

            if (previousHandler != null) {
                previousHandler.uncaughtException(thread, throwable)
            } else {
                Process.killProcess(Process.myPid())
                kotlin.system.exitProcess(10)
            }
        }
    }

    private fun startAnrWatchdog() {
        val mainHandler = Handler(Looper.getMainLooper())
        Thread({
            var alreadyReported = false
            while (!Thread.currentThread().isInterrupted) {
                try {
                    val heartbeat = CountDownLatch(1)
                    mainHandler.post { heartbeat.countDown() }
                    val responsive = heartbeat.await(5, TimeUnit.SECONDS)
                    if (!responsive && !alreadyReported) {
                        val mainThread = Looper.getMainLooper().thread
                        val mainStack = mainThread.stackTrace.joinToString("\n") {
                            "    at $it"
                        }
                        runCatching {
                            AppErrorDiagnostics.record(
                                context = this,
                                category = "ANR",
                                title = "Main thread stopped responding",
                                message = "The main-thread heartbeat did not complete within 5 seconds.",
                                details = buildString {
                                    append("Watchdog snapshot (not the full Android system trace)")
                                    append("\nMain thread state: ${mainThread.state}")
                                    append("\n\nMain thread stack:\n")
                                    append(mainStack.ifBlank { "No stack frames were available." })
                                },
                                source = "${packageName} · main thread",
                                forceSync = true
                            )
                        }
                        alreadyReported = true
                    } else if (responsive) {
                        alreadyReported = false
                    }
                    Thread.sleep(1_000L)
                } catch (_: InterruptedException) {
                    return@Thread
                }
            }
        }, "PW-ANR-Watchdog").apply {
            isDaemon = true
            start()
        }
    }
}
