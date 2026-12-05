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

/** Нет связи с сайтом. Ошибку могли обернуть, поэтому смотрим всю цепочку причин. */
fun isNetwork(e: Throwable) = generateSequence(e) { it.cause }.take(8).any {
    it is UnknownHostException || it is ConnectException || it is SocketTimeoutException || it is java.net.NoRouteToHostException
}

/** Ошибка словами, по которым понятно, что делать. */
fun explain(e: Throwable): String = if (e !is UnknownHostException && e !is ConnectException && e !is SocketTimeoutException && isNetwork(e)) "Нет связи с сайтом. Проверьте интернет или VPN" else when (e) {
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
