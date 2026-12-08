package io.github.auconputer.app

import android.app.Application
import android.graphics.Bitmap
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import io.github.auconputer.app.data.SharedHttpPool
import java.io.File

/**
 * 客户端专属 Application：
 * - 复用 SharedHttpPool 全局连接池，不再单独维护第二套线程池与连接池
 * - Coil 内存缓存收紧至堆内存 6%、磁盘缓存 64 MB，配合 RGB_565 显著压低驻留内存
 */
class ClientApplication : Application(), ImageLoaderFactory {
    override fun newImageLoader(): ImageLoader {
        val okHttp = SharedHttpPool.newClient(connectSec = 8, readSec = 20, writeSec = 20)
        return ImageLoader.Builder(this)
            .okHttpClient(okHttp)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .allowRgb565(true)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.06)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "coil_thumb_cache"))
                    .maxSizeBytes(64L * 1024L * 1024L)
                    .build()
            }
            .respectCacheHeaders(false)
            .crossfade(false)
            .build()
    }
}
