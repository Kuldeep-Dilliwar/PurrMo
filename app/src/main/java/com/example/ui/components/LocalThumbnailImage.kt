package com.example.ui.components

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private object LocalThumbnailCache {
    private val cache = object : LruCache<String, ImageBitmap>(48) {}

    fun get(key: String): ImageBitmap? = synchronized(cache) { cache.get(key) }

    fun put(key: String, bitmap: ImageBitmap) {
        synchronized(cache) { cache.put(key, bitmap) }
    }
}

/**
 * Zero-dependency asynchronous local file thumbnail loader with bounded decoding and an in-memory
 * LRU cache. Replaces Coil/OkHttp for local PurrMo clip thumbnails to save ~1.5 MB of APK size.
 */
@Composable
fun LocalThumbnailImage(
    filePath: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    maxDimensionPx: Int = 480,
) {
    val imageBitmap = produceState<ImageBitmap?>(
        initialValue = LocalThumbnailCache.get(filePath),
        key1 = filePath,
    ) {
        if (value != null || filePath.isBlank()) return@produceState
        val decoded = withContext(Dispatchers.IO) {
            decodeBoundedLocalBitmap(filePath, maxDimensionPx)
        }
        if (decoded != null) {
            LocalThumbnailCache.put(filePath, decoded)
            value = decoded
        }
    }.value

    if (imageBitmap != null) {
        Image(
            bitmap = imageBitmap,
            contentDescription = contentDescription,
            contentScale = contentScale,
            modifier = modifier,
        )
    } else {
        Box(modifier = modifier)
    }
}

private fun decodeBoundedLocalBitmap(filePath: String, maxDimensionPx: Int): ImageBitmap? {
    return runCatching {
        val file = File(filePath)
        if (!file.exists()) return null

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(filePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while (
            bounds.outWidth / sampleSize > maxDimensionPx ||
            bounds.outHeight / sampleSize > maxDimensionPx
        ) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        BitmapFactory.decodeFile(filePath, decodeOpts)?.asImageBitmap()
    }.getOrNull()
}
