package sumi

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.koitharu.kotatsu.parsers.model.*
import java.io.File
import java.nio.file.Files

/** По одной главе в PDF и папкой с каждого сайта. */
fun main(args: Array<String>) = runBlocking {
    val root = Files.createTempDirectory("sumi-smoke").toFile()
    val loader = Downloader(CoroutineScope(SupervisorJob() + Dispatchers.Default))
    for (site in sites.filter { args.isEmpty() || it.id in args }) try {
        val parser = Sources.parser(site.source)
        val order = SortOrder.POPULARITY.takeIf { it in parser.availableSortOrders } ?: parser.availableSortOrders.first()
        val found = parser.getList(0, order, MangaListFilter(query = "поднятие уровня"))
        var text = "ни одна глава не открылась"
        for (m in found.take(5)) {
            val d = runCatching { parser.getDetails(m) }.getOrNull() ?: continue
            val c = d.chapters?.lastOrNull() ?: continue
            val before = loader.downloads.value.size
            for (f in listOf(Format.PDF, Format.FOLDER)) loader.enqueue(d, listOf(c), chapterNames(listOf(c)), File(root, site.id), f, true)
            val done = withTimeout(180_000) { loader.downloads.first { l -> l.size == before + 2 && l.all { it.finished } } }.drop(before)
            val types = File(root, site.id).walk().filter { it.isFile }.groupingBy { it.extension }.eachCount()
            text = "${m.title}: " + done.joinToString { x -> x.chapters.single().let { "${x.format} ${it.status} ${it.total} стр. ${it.error ?: ""}" } } + " $types"
            if (done.all { it.failed == 0 }) break
        }
        println("${site.title}: $text")
    } catch (e: Exception) { println("${site.title}: ${explain(e)} ($e)".take(250)) }
    root.deleteRecursively()
    System.exit(0)
}
