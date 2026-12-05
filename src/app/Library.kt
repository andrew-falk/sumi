package sumi

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import org.json.JSONArray
import org.json.JSONObject
import org.koitharu.kotatsu.parsers.model.*
import java.awt.Desktop
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** Источник глав, о которых известно только то, что лежит на диске. */
object LocalSource : MangaSource { override val name = "LOCAL" }

class LocalChapter(val chapter: MangaChapter, val name: String, val format: Format)

/** Скачанный тайтл: папка, сведения о нём и главы, которые действительно есть на диске. */
class Shelf(val dir: File, val manga: Manga, val chapters: List<LocalChapter>, val bytes: Long, val updated: Long) {
    val names: Map<Long, String> get() = chapters.associate { it.chapter.id to it.name }
    val online: Boolean get() = manga.source != LocalSource
}

/**
 * Библиотека живёт в самих папках загрузок: в папке тайтла лежат скрытые .sumi.json и .cover.
 * Поэтому она переживает перенос папки на другой диск или компьютер.
 */
object Library {
    const val META = ".sumi.json"
    const val COVER = ".cover"
    private val lock = Mutex()

    var coverBytes: suspend (Manga) -> ByteArray? = { m ->
        listOfNotNull(m.largeCoverUrl, m.coverUrl).filter { it.startsWith("http") }
            .firstNotNullOfOrNull { runCatching { Sources.bytes(it, m.source) }.getOrNull() }
    }
    var trash: (File) -> Boolean = { f ->
        if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.MOVE_TO_TRASH)) throw IOException("Корзина недоступна")
        Desktop.getDesktop().moveToTrash(f)
    }

    /** Отмечает главу скачанной. Вызывается после каждой готовой главы. */
    suspend fun record(d: Download, c: ChapterState) = lock.withLock {
        withContext(Dispatchers.IO) {
            val meta = File(d.dir, META)
            val json = runCatching { JSONObject(meta.readText()) }.getOrElse { JSONObject() }
            val m = d.manga
            json.put("version", 1).put("id", m.id).put("title", m.title).put("source", m.source.name).put("url", m.url).put("publicUrl", m.publicUrl)
                .put("description", m.description ?: json.optString("description")).put("state", m.state?.name ?: json.optString("state"))
                .put("cover", m.largeCoverUrl ?: m.coverUrl ?: json.optString("cover")).put("updated", System.currentTimeMillis())
            val list = json.optJSONArray("chapters") ?: JSONArray()
            val kept = (0 until list.length()).map { list.getJSONObject(it) }.filter { it.optLong("id") != c.chapter.id && it.optString("name") != c.name }
            json.put("chapters", JSONArray(kept + chapterJson(c.chapter, c.name, d.format)))
            write(meta, json.toString(1).toByteArray())
            val cover = File(d.dir, COVER)
            if (!cover.exists()) coverBytes(m)?.let { write(cover, it) }
        }
    }

    suspend fun scan(roots: Collection<File>): List<Shelf> = withContext(Dispatchers.IO) {
        roots.filter { it.isDirectory }.map { it.canonicalFile }.distinct()
            .flatMap { root -> root.listFiles().orEmpty().filter { it.isDirectory && !it.isHidden && !it.name.startsWith(".") } }
            .mapNotNull { dir -> runCatching { shelf(dir) }.getOrNull() }
            .sortedByDescending { it.updated }
    }

    /** Переносит главы в корзину. Если глав не осталось, туда же уходит вся папка тайтла. */
    suspend fun forget(shelf: Shelf, chapters: Collection<LocalChapter>) = lock.withLock {
        withContext(Dispatchers.IO) {
            for (c in chapters) {
                val item = File(shelf.dir, c.name + c.format.extension)
                if (item.exists() && !trash(item)) throw IOException("Не удалось убрать «${c.name}» в корзину")
            }
            if (items(shelf.dir).isEmpty()) {
                if (!trash(shelf.dir)) throw IOException("Не удалось убрать папку в корзину")
                return@withContext
            }
            val meta = File(shelf.dir, META)
            if (!meta.exists()) return@withContext
            val json = JSONObject(meta.readText())
            val gone = chapters.mapTo(HashSet()) { it.name }
            val list = json.optJSONArray("chapters") ?: JSONArray()
            json.put("chapters", JSONArray((0 until list.length()).map { list.getJSONObject(it) }.filter { it.optString("name") !in gone }))
            write(meta, json.toString(1).toByteArray())
        }
    }

    private suspend fun shelf(dir: File): Shelf? {
        val items = items(dir)
        if (items.isEmpty()) return null
        val meta = File(dir, META).takeIf { it.isFile }?.let { runCatching { JSONObject(it.readText()) }.getOrNull() }
        val source = meta?.optString("source")?.let { Sources.parsers.findSource(it) } ?: LocalSource
        val known = HashMap<String, MangaChapter>()
        meta?.optJSONArray("chapters")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { known[it.getString("name")] = chapterOf(it, source) } }
        val chapters = items.map { (name, format) -> LocalChapter(known[name] ?: guess(dir, name), name, format) }
            .sortedWith(compareBy({ it.chapter.volume }, { it.chapter.number }, { it.name }))
        val cover = File(dir, COVER).takeIf { it.isFile && it.length() > 0 } ?: makeCover(dir, chapters)
        val manga = Manga(
            id = meta?.optLong("id")?.takeIf { it != 0L } ?: stable(dir.name), title = meta?.optString("title")?.ifBlank { null } ?: dir.name,
            altTitles = emptySet(), url = meta?.optString("url").orEmpty(), publicUrl = meta?.optString("publicUrl").orEmpty(), rating = 0f, contentRating = null,
            coverUrl = cover?.toURI()?.toString(), tags = emptySet(), state = meta?.optString("state")?.let { s -> MangaState.entries.firstOrNull { it.name == s } },
            authors = emptySet(), description = meta?.optString("description")?.ifBlank { null }, chapters = chapters.map { it.chapter },
            source = if (meta?.optString("url").isNullOrEmpty()) LocalSource else source,
        )
        val bytes = dir.walk().filter { it.isFile }.sumOf { it.length() }
        return Shelf(dir, manga, chapters, bytes, meta?.optLong("updated")?.takeIf { it > 0 } ?: dir.lastModified())
    }

    /** Главы на диске: папки с картинками, CBZ и PDF. */
    fun items(dir: File): Map<String, Format> = dir.listFiles().orEmpty().filter { !it.name.startsWith(".") }.mapNotNull { f ->
        when {
            f.isDirectory && f.listFiles().orEmpty().any { it.isFile && it.extension.lowercase() in pictures } -> f.name to Format.FOLDER
            f.isFile && f.extension.equals("cbz", true) -> f.nameWithoutExtension to Format.CBZ
            f.isFile && f.extension.equals("pdf", true) -> f.nameWithoutExtension to Format.PDF
            else -> null
        }
    }.toMap()

    private val pictures = setOf("jpg", "jpeg", "png", "webp", "gif", "avif")
    private val number = Regex("""(\d+(?:[.,]\d+)?)(?!.*\d)""")
    private val volume = Regex("""(?i)(?:Том|Vol\.?|Volume)\s*(\d+)""")

    private fun guess(dir: File, name: String) = MangaChapter(
        id = stable(dir.name + "/" + name), title = null, number = number.find(name.replace(volume, ""))?.value?.replace(',', '.')?.toFloatOrNull() ?: 0f,
        volume = volume.find(name)?.groupValues?.get(1)?.toIntOrNull() ?: 0, url = name, scanlator = null, uploadDate = 0, branch = null, source = LocalSource,
    )

    private fun chapterJson(c: MangaChapter, name: String, format: Format) = JSONObject().put("id", c.id).put("name", name).put("format", format.name)
        .put("number", c.number.toDouble()).put("volume", c.volume).put("title", c.title ?: "").put("url", c.url).put("branch", c.branch ?: "")
        .put("scanlator", c.scanlator ?: "").put("date", c.uploadDate)

    private fun chapterOf(j: JSONObject, source: MangaSource) = MangaChapter(
        j.getLong("id"), j.optString("title").ifBlank { null }, j.optDouble("number", 0.0).toFloat(), j.optInt("volume"), j.optString("url"),
        j.optString("scanlator").ifBlank { null }, j.optLong("date"), j.optString("branch").ifBlank { null }, source,
    )

    /** Для глав, скачанных до библиотеки, обложкой становится первая страница. */
    private suspend fun makeCover(dir: File, chapters: List<LocalChapter>): File? = runCatching {
        val first = chapters.first()
        val data = readable(first.chapter.copy(source = LocalSource), dir, first.name).first().load()
        val small = Image.makeFromEncoded(data).use { src ->
            val w = minOf(620, src.width); val h = minOf((w * 1.45f).toInt(), src.height * w / src.width)
            Surface.makeRasterN32Premul(w, h).use { s ->
                // Длинную страницу манхвы обрезаем сверху до пропорций обложки
                s.canvas.drawImageRect(src, Rect.makeWH(src.width.toFloat(), h * src.width / w.toFloat()), Rect.makeWH(w.toFloat(), h.toFloat()), SamplingMode.MITCHELL, null, true)
                s.makeImageSnapshot().use { it.encodeToData(EncodedImageFormat.JPEG, 88)!!.bytes }
            }
        }
        File(dir, COVER).also { write(it, small) }
    }.getOrNull()

    private fun stable(key: String): Long = key.fold(1125899906842597L) { h, c -> 31 * h + c.code } or (1L shl 62)

    /** Запись через временный файл. Скрытый файл Windows не даёт перезаписать, поэтому атрибут снимается и ставится заново. */
    private fun write(target: File, data: ByteArray) {
        val temp = File(target.parentFile, target.name + ".tmp").apply { writeBytes(data) }
        if (target.exists()) hide(target, false)
        Files.move(temp.toPath(), target.toPath(), REPLACE_EXISTING)
        hide(target, true)
    }

    private fun hide(f: File, on: Boolean) { runCatching { Files.setAttribute(f.toPath(), "dos:hidden", on) } }
}
