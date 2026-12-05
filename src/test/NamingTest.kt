package sumi

import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaParserSource
import kotlin.test.Test
import kotlin.test.assertEquals

fun chapter(id: Long, number: Float, volume: Int = 0, title: String? = null, branch: String? = null) =
    MangaChapter(id, title, number, volume, "/$id", null, 0, branch, MangaParserSource.DESUME)

class NamingTest {
    @Test fun `windows forbidden characters are removed`() {
        assertEquals("Re Zero Жизнь с нуля", safeName("Re: Zero / Жизнь с нуля?"))
        assertEquals("Конец", safeName("Конец..."))
        assertEquals("_CON", safeName("CON"))
        assertEquals("Без названия", safeName("???"))
        assertEquals(90, safeName("я".repeat(300)).length)
    }

    @Test fun `numbers sort correctly in folders`() {
        val names = chapterNames(listOf(chapter(1, 1f), chapter(2, 10.5f), chapter(3, 120f), chapter(4, 1207f)))
        assertEquals(listOf("Глава 001", "Глава 010.5", "Глава 120", "Глава 1207"), names.values.toList())
    }

    @Test fun `translations split between teams are joined without repeats`() {
        val list = listOf(chapter(1, 1f, branch = "А"), chapter(2, 2f, branch = "А"), chapter(3, 2f, branch = "Б"), chapter(4, 3f, branch = "Б"), chapter(5, 1f, branch = "А").copy(number = 1.5f))
        val found = translations(list)
        assertEquals(listOf("Все вместе", "А", "Б"), found.map { it.title })
        assertEquals(listOf(1L, 5L, 2L, 4L), found[0].chapters.map { it.id })
        assertEquals(listOf("А", "Б"), translations(list.filter { it.id != 4L }).map { it.title })
    }

    @Test fun `repeated numbers get a volume and then a counter`() {
        val names = chapterNames(listOf(chapter(1, 1f, 1), chapter(2, 1f, 2), chapter(3, 2f, 2), chapter(4, 5f), chapter(5, 5f)))
        assertEquals("Том 1 Глава 001", names[1])
        assertEquals("Том 2 Глава 001", names[2])
        assertEquals("Глава 002", names[3])
        assertEquals(listOf("Глава 005", "Глава 005 (2)"), listOf(names[4], names[5]))
    }
}
