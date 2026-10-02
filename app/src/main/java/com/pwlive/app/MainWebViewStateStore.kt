package com.pwlive.app

import android.content.Context
import android.os.Bundle
import android.os.Parcel
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.util.LinkedHashMap
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Keeps WebView's comparatively large navigation snapshot out of Activity's
 * saved-state Bundle, which Android sends through Binder when an Activity stops.
 */
internal object MainWebViewStateStore {
    private const val TAG = "MainWebViewStateStore"
    private const val FILE_PREFIX = "main_webview_state_"
    private const val MAX_SNAPSHOT_BYTES = 8 * 1024 * 1024
    private const val MAX_IN_MEMORY_SNAPSHOTS = 3
    private const val SNAPSHOT_MAX_AGE_MS = 7L * 24L * 60L * 60L * 1000L

    private val lock = Any()
    private val inMemorySnapshots = LinkedHashMap<String, Bundle>()
    private val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "MainWebViewStateStore").apply { isDaemon = true }
    }

    fun newToken(): String = UUID.randomUUID().toString()

    fun save(context: Context, token: String, state: Bundle) {
        if (!isValidToken(token)) return

        val appContext = context.applicationContext
        val snapshot = Bundle(state)
        synchronized(lock) {
            inMemorySnapshots[token] = snapshot
            while (inMemorySnapshots.size > MAX_IN_MEMORY_SNAPSHOTS) {
                val oldestToken = inMemorySnapshots.keys.firstOrNull() ?: break
                inMemorySnapshots.remove(oldestToken)
            }
        }

        ioExecutor.execute {
            val bytes = try {
                val parcel = Parcel.obtain()
                try {
                    parcel.writeBundle(snapshot)
                    parcel.marshall()
                } finally {
                    parcel.recycle()
                }
            } catch (error: Exception) {
                Log.w(TAG, "Could not serialize WebView state", error)
                null
            }

            val file = snapshotFile(appContext, token)
            if (bytes == null || bytes.isEmpty() || bytes.size > MAX_SNAPSHOT_BYTES) {
                AtomicFile(file).delete()
                synchronized(lock) { inMemorySnapshots.remove(token) }
                return@execute
            }

            val atomicFile = AtomicFile(file)
            var output: java.io.FileOutputStream? = null
            try {
                output = atomicFile.startWrite()
                output.write(bytes)
                output.fd.sync()
                atomicFile.finishWrite(output)
            } catch (error: Exception) {
                output?.let(atomicFile::failWrite)
                atomicFile.delete()
                Log.w(TAG, "Could not persist WebView state", error)
                return@execute
            }

            pruneOldSnapshots(appContext)
        }
    }

    fun restore(context: Context, token: String): Bundle? {
        if (!isValidToken(token)) return null

        synchronized(lock) {
            inMemorySnapshots[token]?.let { return Bundle(it) }
        }

        val file = snapshotFile(context.applicationContext, token)
        if (!file.isFile || file.length() <= 0L || file.length() > MAX_SNAPSHOT_BYTES) {
            return null
        }

        return try {
            val atomicFile = AtomicFile(file)
            val bytes = atomicFile.openRead().use { it.readBytes() }
            if (bytes.isEmpty() || bytes.size > MAX_SNAPSHOT_BYTES) return null

            val parcel = Parcel.obtain()
            try {
                parcel.unmarshall(bytes, 0, bytes.size)
                parcel.setDataPosition(0)
                parcel.readBundle(MainWebViewStateStore::class.java.classLoader)
            } finally {
                parcel.recycle()
            }
        } catch (error: Exception) {
            Log.w(TAG, "Could not restore WebView state; the saved URL can be used instead", error)
            null
        }
    }

    private fun snapshotFile(context: Context, token: String): File =
        File(context.noBackupFilesDir, "$FILE_PREFIX$token")

    private fun isValidToken(token: String): Boolean =
        runCatching { UUID.fromString(token).toString() == token }.getOrDefault(false)

    private fun pruneOldSnapshots(context: Context) {
        val cutoff = System.currentTimeMillis() - SNAPSHOT_MAX_AGE_MS
        context.noBackupFilesDir.listFiles()
            ?.asSequence()
            ?.filter { it.name.startsWith(FILE_PREFIX) && it.lastModified() < cutoff }
            ?.forEach { it.delete() }
    }
}