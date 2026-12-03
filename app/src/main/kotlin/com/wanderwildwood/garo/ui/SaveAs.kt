package com.wanderwildwood.garo.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.result.contract.ActivityResultContract

/**
 * The "save as" screen for one file (Files' own when it is installed, else Android's), whose type
 * and suggested name are given when it is opened. A picture is written only where the reader chooses here; this app never writes a file
 * into a shared folder on its own.
 */
class SaveAs : ActivityResultContract<SaveAs.Ask, Uri?>() {
    /** [startIn]: the folder Android's own save screen opens in, when one is known. */
    class Ask(val name: String, val mime: String, val startIn: Uri? = null)

    override fun createIntent(context: Context, input: Ask): Intent =
        FilesPicker.aim(
            context,
            Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(input.mime)
                .putExtra(Intent.EXTRA_TITLE, input.name)
                .apply { input.startIn?.let { putExtra(DocumentsContract.EXTRA_INITIAL_URI, it) } },
            writable = true,
        )

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        if (resultCode == android.app.Activity.RESULT_OK) intent?.data else null

    companion object {
        /** "Beach.jpg" becomes "Beach edited.jpg"; a PNG stays a PNG, anything else is saved as JPEG. */
        fun editedName(original: String?, png: Boolean): String {
            val stem = original.orEmpty().substringBeforeLast('.').ifBlank { "Picture" }
            return "$stem edited.${if (png) "png" else "jpg"}"
        }

        /** The ending a received picture's type is saved under; unknown types are kept as JPEG. */
        fun extensionFor(mime: String): String = when (mime) {
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            "image/bmp" -> "bmp"
            "image/heif", "image/heic" -> "heic"
            else -> "jpg"
        }

        /**
         * The folder a picture in the index sits in, as Android's save screen names folders, so an
         * edited copy is offered a place beside its original. Only for the phone's own storage.
         */
        fun folderOf(context: Context, picture: Uri): Uri? = runCatching {
            if (picture.authority != android.provider.MediaStore.AUTHORITY) return null
            context.contentResolver.query(
                picture,
                arrayOf(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.provider.MediaStore.MediaColumns.VOLUME_NAME),
                null, null, null,
            )?.use { c ->
                if (!c.moveToFirst()) return null
                val path = c.getString(0)?.trimEnd('/') ?: return null
                if (c.getString(1) != android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY) return null
                DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:$path")
            }
        }.getOrNull()

        /** A name that cannot hold a path separator. */
        fun safeName(name: String): String = name.replace('/', '_').ifBlank { "picture" }
    }
}
