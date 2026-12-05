// Список источников. В оригинале этот файл создаёт KSP, здесь он сокращён до русских сайтов.
package org.koitharu.kotatsu.parsers.model

import org.koitharu.kotatsu.parsers.DirectParsersAccess

@DirectParsersAccess
public class MangaParserSource private constructor(
	name: String, title: String, locale: String, contentType: ContentType, isBroken: Boolean,
) : ParserMangaSource(name, title, locale, contentType, isBroken) {
	public companion object {
		public val entries: List<MangaParserSource> = listOf(
			MangaParserSource("DESUME", "Desu", "ru", ContentType.MANGA, false),
			MangaParserSource("MANGABUFF", "MangaBuff", "ru", ContentType.MANGA, false),
			MangaParserSource("MANGALIB", "MangaLib", "ru", ContentType.MANGA, false),
			MangaParserSource("MINTMANGA", "MintManga", "ru", ContentType.MANGA, false),
			MangaParserSource("READMANGA_RU", "ReadManga", "ru", ContentType.MANGA, false),
			MangaParserSource("REMANGA", "Реманга", "ru", ContentType.MANGA, false),
			MangaParserSource("SEIMANGA", "SeiManga", "ru", ContentType.MANGA, false),
			MangaParserSource("SELFMANGA", "SelfManga", "ru", ContentType.OTHER, false),
			MangaParserSource("SENKURO", "Senkuro", "ru", ContentType.MANGA, false),
			MangaParserSource("TOMILOLIB", "TomiloLib", "ru", ContentType.MANGA, false),
			MangaParserSource("USAGI", "Usagi", "ru", ContentType.MANGA, false),
			MangaParserSource("WAMANGA", "WaManga", "ru", ContentType.MANGA, false),
		)
		private val byName = entries.associateBy { it.name }
		public fun find(name: String): MangaParserSource? = byName[name]
		public fun valueOf(name: String): MangaParserSource = requireNotNull(byName[name]) { "No source $name" }

		public val DESUME: MangaParserSource get() = valueOf("DESUME")
		public val MANGABUFF: MangaParserSource get() = valueOf("MANGABUFF")
		public val MANGALIB: MangaParserSource get() = valueOf("MANGALIB")
		public val MINTMANGA: MangaParserSource get() = valueOf("MINTMANGA")
		public val READMANGA_RU: MangaParserSource get() = valueOf("READMANGA_RU")
		public val REMANGA: MangaParserSource get() = valueOf("REMANGA")
		public val SEIMANGA: MangaParserSource get() = valueOf("SEIMANGA")
		public val SELFMANGA: MangaParserSource get() = valueOf("SELFMANGA")
		public val SENKURO: MangaParserSource get() = valueOf("SENKURO")
		public val TOMILOLIB: MangaParserSource get() = valueOf("TOMILOLIB")
		public val USAGI: MangaParserSource get() = valueOf("USAGI")
		public val WAMANGA: MangaParserSource get() = valueOf("WAMANGA")
	}
}
