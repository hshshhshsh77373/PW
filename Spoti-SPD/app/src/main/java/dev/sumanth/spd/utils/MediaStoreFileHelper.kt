package dev.sumanth.spd.utils

import android.content.ContentUris
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.annotation.RequiresApi

/**
 * Resolves MediaStore URIs for raw file paths and creates the "Allow this app to modify this
 * file?" write-permission request (Android 11+), mirroring PixelPlayer's approach so SPD can
 * write real tags/cover art to files without requiring MANAGE_EXTERNAL_STORAGE.
 */
object MediaStoreFileHelper {

    /**
     * Returns the MediaStore content URI that indexes [filePath], or null if the file is not
     * (yet) indexed by MediaStore.
     */
    fun getMediaStoreUriForPath(context: Context, filePath: String): Uri? {
        val projection = arrayOf(MediaStore.Audio.Media._ID)
        val selection = "${MediaStore.Audio.Media.DATA} = ?"
        val selectionArgs = arrayOf(filePath)
        return context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID))
                ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
            } else {
                null
            }
        }
    }

    /**
     * Creates an IntentSender that, when launched, shows the system "Allow this app to modify
     * this audio file?" dialog for [filePath]. Returns null on Android < 11, if the file is not
     * indexed by MediaStore, or if the request could not be created.
     */
    @RequiresApi(Build.VERSION_CODES.R)
    fun createWriteRequestForPath(context: Context, filePath: String): IntentSender? {
        val uri = getMediaStoreUriForPath(context, filePath) ?: return null
        return try {
            MediaStore.createWriteRequest(context.contentResolver, listOf(uri)).intentSender
        } catch (e: Exception) {
            null
        }
    }
}
