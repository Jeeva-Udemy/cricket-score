package com.example.cricketscorer.backup

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.Base64
import com.example.cricketscorer.sync.PlayerProfileHub
import java.io.ByteArrayOutputStream

/** Turns a gallery picture into a small square profile photo (and back). */
object PhotoUtils {
    private const val FULL_SIZE = 480
    private const val THUMB_SIZE = 96

    /** Reads, rotates upright, crops to the centre square and shrinks. Call off the main thread. */
    fun prepareProfilePhoto(context: Context, uri: Uri): PlayerProfileHub.PhotoChange.Replace? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        // Phone photos are 12 MP and more: decode at a fraction of that to save memory.
        var sample = 1
        while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= FULL_SIZE) sample *= 2
        val decoded = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null

        val rotation = resolver.openInputStream(uri)?.use {
            when (runCatching { ExifInterface(it) }.getOrNull()
                ?.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f

        val side = minOf(decoded.width, decoded.height)
        val square = Bitmap.createBitmap(
            decoded, (decoded.width - side) / 2, (decoded.height - side) / 2, side, side,
            Matrix().apply { postRotate(rotation) }, true
        )
        return PlayerProfileHub.PhotoChange.Replace(
            fullBase64 = encode(Bitmap.createScaledBitmap(square, FULL_SIZE, FULL_SIZE, true), 80),
            thumbnailBase64 = encode(Bitmap.createScaledBitmap(square, THUMB_SIZE, THUMB_SIZE, true), 70)
        )
    }

    fun decode(base64: String): Bitmap? = runCatching {
        val bytes = Base64.decode(base64, Base64.NO_WRAP)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }.getOrNull()

    private fun encode(bitmap: Bitmap, quality: Int): String {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }
}
