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

/** Turns a gallery picture into a profile photo or a match photo (and back). */
object PhotoUtils {
    private const val FULL_SIZE = 1080
    private const val THUMB_SIZE = 160

    /**
     * The whole picture for the full-screen view, and a small square for the round icons. Call off
     * the main thread. Null when it isn't a picture.
     */
    fun prepareProfilePhoto(context: Context, uri: Uri): PlayerProfileHub.PhotoChange.Replace? {
        val full = load(context, uri, FULL_SIZE) ?: return null
        val side = minOf(full.width, full.height)
        val square = Bitmap.createBitmap(full, (full.width - side) / 2, (full.height - side) / 2, side, side)
        // Firestore takes at most 1 MB per document; a very detailed picture is compressed harder.
        val text = listOf(82, 65, 45).firstNotNullOfOrNull { q -> encode(full, q).takeIf { it.length < 900_000 } } ?: return null
        return PlayerProfileHub.PhotoChange.Replace(
            fullBase64 = text,
            thumbnailBase64 = encode(Bitmap.createScaledBitmap(square, THUMB_SIZE, THUMB_SIZE, true), 75)
        )
    }

    /**
     * Reads a picture upright, its longer side at most [maxSide]. Only the pixels are used, so the
     * place and time a phone hides in its photos never go along.
     */
    fun load(context: Context, uri: Uri, maxSide: Int): Bitmap? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        // Phone photos are 12 MP and more: decode at a fraction of that to save memory.
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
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
        val scale = minOf(1f, maxSide.toFloat() / maxOf(decoded.width, decoded.height))
        return Bitmap.createBitmap(
            decoded, 0, 0, decoded.width, decoded.height,
            Matrix().apply { postScale(scale, scale); postRotate(rotation) }, true
        )
    }

    fun jpeg(bitmap: Bitmap, quality: Int): ByteArray =
        ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()

    fun decode(base64: String): Bitmap? = runCatching {
        val bytes = Base64.decode(base64, Base64.NO_WRAP)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }.getOrNull()

    private fun encode(bitmap: Bitmap, quality: Int): String = Base64.encodeToString(jpeg(bitmap, quality), Base64.NO_WRAP)
}
