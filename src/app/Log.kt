package sumi

import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Журнал ошибок в %APPDATA%\Sumi\sumi.log, чтобы по нему можно было понять, что и где упало. */
object Log {
    val file: File = File(System.getenv("APPDATA") ?: System.getProperty("user.home"), "Sumi/sumi.log")
    private val time = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    @Synchronized
    fun write(what: String, e: Throwable? = null) = runCatching {
        file.parentFile.mkdirs()
        if (file.length() > 512 * 1024) file.writeText(file.readLines().takeLast(400).joinToString("\n", postfix = "\n"))
        val cause = e?.let { generateSequence(it) { c -> c.cause }.take(5).joinToString(" <- ") { c -> "${c::class.simpleName}: ${c.message?.take(200)}" } }
        file.appendText("${LocalDateTime.now().format(time)}  $what${cause?.let { " | $it" }.orEmpty()}\n")
    }
}
