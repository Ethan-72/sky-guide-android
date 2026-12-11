package com.ethan72.skyguide

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 头像加载器。
 *
 * Supabase Storage 的 avatars 桶是公开桶，avatar_url 可直接 HTTP GET，所以不需要
 * 带 token，也不需要引入 Glide / Coil：内存 LRU 缓存 + 后台线程下载 + 主线程回填即可。
 */
object AvatarLoader {

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val executor = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())

    /** 按字节数计容量，Bitmap 默认 ARGB_8888，8MB 大约能放十几张头像。 */
    private val cache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private val loading = HashSet<String>()

    /**
     * 把 [url] 对应的图片加载进 [imageView]。
     * 复用 View 时用 tag 比对，避免异步回来串图；加载成功回调 [onLoaded]，
     * 失败或 url 为空则什么都不做，由调用方保留占位样式。
     */
    fun load(imageView: ImageView, url: String?, onLoaded: (() -> Unit)? = null) {
        val key = url?.trim().orEmpty()
        imageView.tag = key
        if (key.isEmpty()) return

        val cached = cache.get(key)
        if (cached != null) {
            imageView.setImageBitmap(cached)
            onLoaded?.invoke()
            return
        }

        synchronized(loading) {
            if (!loading.add(key)) return
        }

        executor.execute {
            val bitmap = runCatching {
                client.newCall(Request.Builder().url(key).build()).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    val bytes = response.body?.bytes() ?: return@use null
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }
            }.getOrNull()

            synchronized(loading) { loading.remove(key) }
            if (bitmap == null) return@execute
            cache.put(key, bitmap)
            main.post {
                if (imageView.tag == key) {
                    imageView.setImageBitmap(bitmap)
                    onLoaded?.invoke()
                }
            }
        }
    }

    /** 退出登录时清掉缓存，避免换账号后看到上一个人的头像。 */
    fun clear() {
        cache.evictAll()
        synchronized(loading) { loading.clear() }
    }
}
