package sumi

import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter

private val forbidden = Regex("""[<>:"/\\|?*\p{Cntrl}]""")
private val spaces = Regex("""\s+""")
private val reserved = Regex("""(?i)(con|prn|aux|nul|com\d|lpt\d)(\..*)?""")

/** Имя, которое Windows примет для файла или папки. */
fun safeName(text: String): String {
    val clean = text.replace(forbidden, " ").replace(spaces, " ").trim().take(90).trim(' ', '.')
    return when {
        clean.isEmpty() -> "Без названия"
        reserved.matches(clean) -> "_$clean"
        else -> clean
    }
}

/** Имена глав, по которым папки встают в порядке чтения. Считаются по всему списку, чтобы не зависеть от выбора. */
fun chapterNames(chapters: List<MangaChapter>): Map<Long, String> {
    fun base(c: MangaChapter): String {
        val (whole, part) = c.number.toBigDecimal().stripTrailingZeros().toPlainString().split('.').let { it[0] to it.getOrNull(1) }
        return "Глава " + whole.padStart(3, '0') + (part?.let { ".$it" } ?: "")
    }
    val volumes = chapters.groupBy(::base).mapValues { (_, same) -> same.map { it.volume }.distinct().size > 1 }
    val used = HashMap<String, Int>()
    return chapters.associate { c ->
        val name = base(c).let { if (volumes.getValue(it) && c.volume > 0) "Том ${c.volume} $it" else it }
        val n = used.merge(name, 1, Int::plus)!!
        c.id to if (n == 1) name else "$name ($n)"
    }
}

/** Вариант перевода. Если ни одна команда не перевела всё, первым идёт сборный: каждая глава по одному разу. */
class Translation(val title: String, val chapters: List<MangaChapter>, private val separate: Boolean) {
    fun folder(manga: Manga): String =
        if (separate) safeName(manga.title).take(60).trim() + " [" + safeName(title).take(28).trim() + "]" else safeName(manga.title)
}

fun translations(chapters: List<MangaChapter>): List<Translation> {
    val teams = chapters.groupBy { it.branch }.toList().sortedByDescending { it.second.size }
    if (teams.size < 2) return teams.map { Translation(it.first ?: "", it.second, false) }
    val main = teams.first().second
    val byVolume = main.distinctBy { it.number }.size < main.size
    val seen = HashSet<Any>()
    val all = teams.flatMap { it.second }.filter { seen.add(if (byVolume) it.volume to it.number else it.number) || it in main }
    val separate = teams.map { Translation(it.first ?: "Без переводчика", it.second, true) }
    if (all.size == main.size) return separate
    return listOf(Translation("Все вместе", if (byVolume) all.sortedWith(compareBy({ it.volume }, { it.number })) else all.sortedBy { it.number }, false)) + separate
}
