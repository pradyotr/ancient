package com.pradyot.ancient.viewer

import android.content.Context
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.pradyot.ancient.data.appScope
import kotlinx.coroutines.launch

/**
 * Hero portraits and ability/item icons as bitmaps for the map canvas. Loaded once through Coil
 * (so they share its disk cache) and kept in memory. Main thread only.
 */
object ImageCache {
    private val images = HashMap<String, ImageBitmap>()
    /** URLs being downloaded, or that failed (so they aren't retried every frame). */
    private val requested = HashSet<String>()

    /** The image if it has loaded; otherwise starts loading it and returns null. */
    fun get(context: Context, url: String?): ImageBitmap? {
        if (url == null) return null
        images[url]?.let { return it }
        if (requested.add(url)) {
            appScope.launch {
                val req = ImageRequest.Builder(context).data(url).allowHardware(false).build()
                val r = context.imageLoader.execute(req)
                if (r is SuccessResult) images[url] = r.drawable.toBitmap().asImageBitmap()
            }
        }
        return null
    }

    fun spellURL(name: String): String {
        val base = "https://cdn.cloudflare.steamstatic.com/apps/dota2/images/dota_react/"
        return if (name.startsWith("item_")) base + "items/" + name.removePrefix("item_") + ".png"
        else "${base}abilities/$name.png"
    }
}
