package sumi

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.koitharu.kotatsu.parsers.MangaLoaderContext
import org.koitharu.kotatsu.parsers.MangaParser
import org.koitharu.kotatsu.parsers.ParsersBundle
import org.koitharu.kotatsu.parsers.bitmap.Bitmap
import org.koitharu.kotatsu.parsers.bitmap.Rect
import org.koitharu.kotatsu.parsers.config.ConfigKey
import org.koitharu.kotatsu.parsers.config.MangaSourceConfig
import org.koitharu.kotatsu.parsers.core.ParsersBundleImpl
import org.koitharu.kotatsu.parsers.model.MangaPage
import org.koitharu.kotatsu.parsers.model.MangaSource
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import org.koitharu.kotatsu.parsers.network.CloudFlareHelper
import org.koitharu.kotatsu.parsers.network.UserAgents
import org.koitharu.kotatsu.parsers.util.await
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO

/** Сайт просит пройти проверку в браузере. Обходить её программа не пытается. */
class SiteProtectedException(host: String) : IOException("Сайт $host требует проверку в браузере")

class HttpStatusException(val code: Int, host: String) : IOException("Сайт $host ответил ошибкой $code")

/** Пауза между запросами к одному адресу, мс. */
enum class Pace(val gap: Long) { API(250), PAGE(70), COVER(0) }

/** Связывает парсеры Kotatsu с сетью этого компьютера. */
object Sources : MangaLoaderContext() {

    private val instances = ConcurrentHashMap<String, MangaParser>()

    override val parsers: ParsersBundle get() = ParsersBundleImpl

    override val cookieJar: CookieJar = MemoryCookies()

    override val httpClient: OkHttpClient = OkHttpClient.Builder()
        .cookieJar(cookieJar)
        .addInterceptor(::sourceHeaders)
        .addInterceptor(::politePace)
        .addInterceptor(::detectProtection)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    fun parser(source: MangaSource): MangaParser = instances.getOrPut(source.name) {
        newParserInstance(source as ParserMangaSource)
    }

    /** Скачивает картинку страницы с теми же заголовками, что и сам парсер. */
    suspend fun pageBytes(page: MangaPage): ByteArray {
        val url = parser(page.source).getPageUrl(page)
        return bytes(url, page.source, Pace.PAGE)
    }

    suspend fun bytes(url: String, source: MangaSource, pace: Pace = Pace.COVER): ByteArray {
        val request = Request.Builder().url(url).tag(MangaSource::class.java, source).tag(Pace::class.java, pace).build()
        return httpClient.newCall(request).await().use {
            if (!it.isSuccessful) throw HttpStatusException(it.code, it.request.url.host)
            it.body.bytes()
        }
    }

    private fun sourceHeaders(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val parser = request.tag(MangaSource::class.java)?.let(::parser) ?: return chain.proceed(request)
        val next = if (request.header("Referer") == null) {
            request.newBuilder().header("Referer", "https://${parser.domain}/").build()
        } else {
            request
        }
        return parser.intercept(object : Interceptor.Chain by chain {
            override fun request(): Request = next
        })
    }

    private val nextAllowed = ConcurrentHashMap<String, Long>()

    /** Не частит с запросами, а на просьбу сайта подождать действительно ждёт. */
    private fun politePace(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val host = request.url.host
        val gap = (request.tag(Pace::class.java) ?: Pace.API).gap
        var tries = 0
        while (true) {
            val now = System.currentTimeMillis()
            var start = now
            nextAllowed.compute(host) { _, at -> start = maxOf(now, at ?: 0); start + gap }
            while (System.currentTimeMillis() < start) {
                if (chain.call().isCanceled()) throw IOException("Отменено")
                Thread.sleep(minOf(200L, maxOf(1L, start - System.currentTimeMillis())))
            }
            val response = chain.proceed(request)
            if (response.code != 429 || ++tries > 4) return response
            val wait = (response.header("Retry-After")?.toLongOrNull() ?: (8L * tries)).coerceIn(2, 90)
            response.close()
            nextAllowed.merge(host, System.currentTimeMillis() + wait * 1000, ::maxOf)
        }
    }

    private fun detectProtection(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        if (CloudFlareHelper.checkResponseForProtection(response) != CloudFlareHelper.PROTECTION_NOT_DETECTED) {
            response.close()
            throw SiteProtectedException(response.request.url.host)
        }
        return response
    }

    // Браузера внутри программы нет, поэтому входа в аккаунт и скриптов страниц тоже нет.
    @Deprecated("Provide a base url")
    override suspend fun evaluateJs(script: String): String? = null
    override suspend fun evaluateJs(baseUrl: String, script: String, timeout: Long): String? = null

    override fun getConfig(source: MangaSource): MangaSourceConfig = object : MangaSourceConfig {
        // Основной сервер MangaLib отдаёт AVIF, который мало где открывается, а сервер скачивания — JPEG
        @Suppress("UNCHECKED_CAST")
        override fun <T> get(key: ConfigKey<T>): T =
            if (key is ConfigKey.PreferredImageServer && "download" in key.presetValues) "download" as T else key.defaultValue
    }

    override fun getDefaultUserAgent(): String = UserAgents.FIREFOX_DESKTOP

    override fun redrawImageResponse(response: Response, redraw: (Bitmap) -> Bitmap): Response {
        val type = response.body.contentType()
        val source = response.body.byteStream().use(ImageIO::read) ?: throw IOException("Не удалось прочитать картинку")
        val out = ByteArrayOutputStream()
        ImageIO.write((redraw(AwtBitmap(source)) as AwtBitmap).image, "png", out)
        return response.newBuilder().body(out.toByteArray().toResponseBody(type)).build()
    }

    override fun createBitmap(width: Int, height: Int): Bitmap =
        AwtBitmap(BufferedImage(width, height, BufferedImage.TYPE_INT_RGB))
}

private class AwtBitmap(val image: BufferedImage) : Bitmap {
    override val width get() = image.width
    override val height get() = image.height
    override fun drawBitmap(sourceBitmap: Bitmap, src: Rect, dst: Rect) {
        val g = image.createGraphics()
        val part = (sourceBitmap as AwtBitmap).image.getSubimage(src.left, src.top, src.width, src.height)
        g.drawImage(part, dst.left, dst.top, dst.width, dst.height, null)
        g.dispose()
    }
}

private class MemoryCookies : CookieJar {
    private val all = ConcurrentHashMap<String, Cookie>()
    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        return all.values.filter { it.expiresAt >= now && it.matches(url) }
    }
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        cookies.forEach { all["${it.domain}|${it.path}|${it.name}"] = it }
    }
}
