package org.koitharu.kotatsu.parsers

import org.koitharu.kotatsu.parsers.core.MangaParserWrapper
import org.koitharu.kotatsu.parsers.model.MangaParserSource

internal fun MangaParserSource.newRawParser(context: MangaLoaderContext): MangaParser = when (name) {
	"DESUME" -> org.koitharu.kotatsu.parsers.site.ru.DesuMeParser(context)
	"MANGABUFF" -> org.koitharu.kotatsu.parsers.site.ru.MangaBuff(context)
	"MANGALIB" -> org.koitharu.kotatsu.parsers.site.ru.rulib.MangaLibParser(context)
	"MINTMANGA" -> org.koitharu.kotatsu.parsers.site.ru.grouple.MintMangaParser(context)
	"READMANGA_RU" -> org.koitharu.kotatsu.parsers.site.ru.grouple.ReadmangaParser(context)
	"REMANGA" -> org.koitharu.kotatsu.parsers.site.ru.RemangaParser(context)
	"SEIMANGA" -> org.koitharu.kotatsu.parsers.site.ru.grouple.SeiMangaParser(context)
	"SELFMANGA" -> org.koitharu.kotatsu.parsers.site.ru.grouple.SelfMangaParser(context)
	"SENKURO" -> org.koitharu.kotatsu.parsers.site.ru.SenkuroParser(context)
	"TOMILOLIB" -> org.koitharu.kotatsu.parsers.site.ru.TomiloLib(context)
	"USAGI" -> org.koitharu.kotatsu.parsers.site.ru.grouple.UsagiParser(context)
	"WAMANGA" -> org.koitharu.kotatsu.parsers.site.ru.WaMangaParser(context)
	else -> throw IllegalArgumentException("No parser for $name")
}

internal fun MangaParserSource.newParser(context: MangaLoaderContext): MangaParser = MangaParserWrapper(newRawParser(context))
