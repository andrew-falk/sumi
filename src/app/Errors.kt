package sumi

import org.json.JSONException
import org.koitharu.kotatsu.parsers.exception.AuthRequiredException
import org.koitharu.kotatsu.parsers.exception.ContentUnavailableException
import org.koitharu.kotatsu.parsers.exception.NotFoundException
import org.koitharu.kotatsu.parsers.exception.ParseException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.file.FileSystemException

/** Ошибка словами, по которым понятно, что делать. */
fun explain(e: Throwable): String = when (e) {
    is AuthRequiredException -> "Глава открывается только после входа на сайт"
    is ContentUnavailableException -> e.message ?: "Глава недоступна"
    is NotFoundException -> "На сайте этого больше нет"
    is SiteProtectedException -> e.message!!
    is HttpStatusException -> if (e.code == 429) "Сайт просит подождать. Повторите через пару минут" else e.message!!
    is org.jsoup.HttpStatusException ->
        if (e.statusCode == 429) "Сайт просит подождать. Повторите через пару минут" else "Сайт ответил ошибкой ${e.statusCode}"
    is UnknownHostException, is ConnectException -> "Нет связи с сайтом. Проверьте интернет или VPN"
    is SocketTimeoutException -> "Сайт слишком долго не отвечает"
    is FileSystemException, is java.io.FileNotFoundException -> "Не удалось записать файл. Проверьте папку и место на диске"
    is JSONException, is ParseException, is IllegalStateException -> "Сайт не отдал данные. Возможно, глава платная или удалена"
    else -> e.message?.takeIf { it.isNotBlank() } ?: "Неизвестная ошибка"
}
