package sumi

import org.apache.pdfbox.io.IOUtils
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory
import org.jetbrains.skia.Color
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Surface
import java.io.File
import java.io.IOException
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

enum class Format(val title: String, val extension: String) { FOLDER("Папка", ""), CBZ("CBZ", ".cbz"), PDF("PDF", ".pdf") }

/** Расширение по содержимому: адресам картинок на сайтах верить нельзя. */
fun pictureType(data: ByteArray): String {
    fun at(i: Int, s: String) = data.size >= i + s.length && s.indices.all { data[i + it] == s[it].code.toByte() }
    return when {
        data.size > 3 && data[0] == 0xFF.toByte() && data[1] == 0xD8.toByte() -> "jpg"
        at(1, "PNG") -> "png"
        at(0, "RIFF") && at(8, "WEBP") -> "webp"
        at(0, "GIF8") -> "gif"
        at(4, "ftypavi") -> "avif"
        else -> throw IOException("Сайт прислал не картинку")
    }
}

private fun <T> decode(file: File, use: (Image) -> T): T {
    if (file.extension == "avif") throw IOException("Сайт отдал картинки в формате AVIF, в PDF их вставить нельзя. Скачайте главу папкой или в CBZ")
    val image = runCatching { Image.makeFromEncoded(file.readBytes()) }.getOrElse { throw IOException("Страница ${file.nameWithoutExtension} повреждена") }
    return image.use(use)
}

fun toPng(file: File): File {
    val png = File(file.parentFile, file.nameWithoutExtension + ".png")
    png.writeBytes(decode(file) { it.encodeToData(EncodedImageFormat.PNG)!!.bytes })
    file.delete()
    return png
}

fun writeCbz(pages: List<File>, target: File) = ZipOutputStream(target.outputStream().buffered()).use { zip ->
    for (page in pages) {
        // Картинки уже сжаты, поэтому складываются как есть
        val data = page.readBytes()
        zip.putNextEntry(ZipEntry(page.name).apply {
            method = ZipEntry.STORED; size = data.size.toLong(); crc = CRC32().apply { update(data) }.value
        })
        zip.write(data)
        zip.closeEntry()
    }
}

private const val PDF_LIMIT = 14400f

fun writePdf(pages: List<File>, target: File) {
    val sizes = pages.map { f -> decode(f) { it.width to it.height } }
    val tallest = sizes.maxOf { (w, h) -> h.toFloat() / w }
    // Одна ширина на весь файл, чтобы лента не прыгала; очень длинные страницы должны влезть в предел PDF
    val width = minOf(595f, PDF_LIMIT / tallest)
    PDDocument(IOUtils.createTempFileOnlyStreamCache()).use { pdf ->
        pages.forEachIndexed { i, file ->
            val height = minOf(PDF_LIMIT, width * sizes[i].second / sizes[i].first)
            val page = PDPage(PDRectangle(width, height)).also(pdf::addPage)
            val jpeg = if (file.extension == "jpg") file.readBytes() else flatJpeg(file)
            val image = runCatching { JPEGFactory.createFromByteArray(pdf, jpeg) }
                .getOrElse { JPEGFactory.createFromByteArray(pdf, flatJpeg(file)) }
            PDPageContentStream(pdf, page).use { it.drawImage(image, 0f, 0f, width, height) }
        }
        pdf.save(target)
    }
}

private fun flatJpeg(file: File): ByteArray = decode(file) { image ->
    Surface.makeRasterN32Premul(image.width, image.height).use { s ->
        s.canvas.clear(Color.WHITE)
        s.canvas.drawImage(image, 0f, 0f)
        s.makeImageSnapshot().use { it.encodeToData(EncodedImageFormat.JPEG, 95)!!.bytes }
    }
}
