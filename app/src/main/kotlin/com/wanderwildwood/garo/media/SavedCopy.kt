package com.wanderwildwood.garo.media

import android.content.ContentUris
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.io.File
import kotlin.coroutines.resume
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The index's id for an edited picture just written through a "save as" screen. That screen
 * hands back its own kind of address (Android's documents, or Files' own), not the index's, so
 * the viewer could not tell which picture it was and stayed on the original: the edit looked
 * lost (Gallery review #28, #29).
 */
object SavedCopy {

    /** Null when the index does not have it, even after waiting a little for it to be read in. */
    suspend fun find(context: Context, saved: Uri, since: Long): Long? {
        lookUp(context, saved, since)?.let { return it }
        // Files' own save screen writes the file directly, and nothing tells the index: until it is
        // read in, no app shows the copy at all. Its documents are named by their path, so ask.
        scanned(context, saved)?.let { return it }
        repeat(TRIES) {
            delay(WAIT_MS)
            lookUp(context, saved, since)?.let { return it }
        }
        return null
    }

    /** Has the index read in a file named by its path on the phone; its new id, or null. */
    private suspend fun scanned(context: Context, saved: Uri): Long? {
        val path = runCatching { DocumentsContract.getDocumentId(saved) }.getOrNull()
            ?.takeIf { it.startsWith("/storage/") && File(it).isFile } ?: return null
        val uri = withTimeoutOrNull(SCAN_MS) {
            suspendCancellableCoroutine<Uri?> { done ->
                MediaScannerConnection.scanFile(context, arrayOf(path), null) { _, uri -> if (done.isActive) done.resume(uri) }
            }
        } ?: return null
        return runCatching { ContentUris.parseId(uri) }.getOrNull()
    }

    private fun lookUp(context: Context, saved: Uri, since: Long): Long? {
        if (saved.authority == MediaStore.AUTHORITY) return runCatching { ContentUris.parseId(saved) }.getOrNull()
        // Android's own save screen: the index knows its documents.
        runCatching { MediaStore.getMediaUri(context, saved) }.getOrNull()
            ?.let { uri -> runCatching { ContentUris.parseId(uri) }.getOrNull()?.let { return it } }
        // Any other (Files' own): the newest picture of that name, written since the editor opened.
        val name = runCatching {
            context.contentResolver.query(saved, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull() ?: return null
        return runCatching {
            context.contentResolver.query(
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL),
                arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.DATE_MODIFIED} >= ?",
                arrayOf(name, ((since / 1000) - SLACK_S).toString()),
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC",
            )?.use { if (it.moveToFirst()) it.getLong(0) else null }
        }.getOrNull()
    }

    private const val TRIES = 8
    private const val WAIT_MS = 250L
    private const val SLACK_S = 5
    private const val SCAN_MS = 5_000L
}
