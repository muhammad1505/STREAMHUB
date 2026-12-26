package com.streamhub.app

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

private object ThumbnailCache {
    private val cache = object : LruCache<String, ImageBitmap>(6 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            (value.width * value.height * 4 / 1024).coerceAtLeast(1)
    }

    fun get(url: String): ImageBitmap? = cache.get(url)

    fun load(url: String): ImageBitmap? {
        cache.get(url)?.let { return it }
        return try {
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 10_000
                setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36",
                )
                setRequestProperty("Accept", "image/*,*/*;q=0.8")
            }
            try {
                if (connection.responseCode !in 200..299) return null
                connection.inputStream.use { stream -> BitmapFactory.decodeStream(stream) }?.let { bitmap ->
                    val image = bitmap.asImageBitmap()
                    cache.put(url, image)
                    image
                }
            } finally {
                connection.disconnect()
            }
        } catch (_: Exception) {
            null
        }
    }
}

internal suspend fun loadRemoteImage(url: String): ImageBitmap? =
    withContext(Dispatchers.IO) { ThumbnailCache.load(url) }

@Composable
internal fun RemoteThumbnail(
    url: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
) {
    var image by remember(url) { mutableStateOf(ThumbnailCache.get(url)) }
    LaunchedEffect(url) {
        if (image == null) {
            image = withContext(Dispatchers.IO) { ThumbnailCache.load(url) }
        }
    }
    Box(
        modifier = modifier.background(ColorSurfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        val loaded = image
        if (loaded != null) {
            Image(
                bitmap = loaded,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                painter = painterResource(R.drawable.ic_thumbnail_placeholder),
                contentDescription = null,
                tint = ColorMuted,
                modifier = Modifier.size(36.dp),
            )
        }
    }
}
