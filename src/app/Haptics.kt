package sumi

import com.sun.jna.Function
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer

/**
 * Лёгкий отклик трекпада на Mac, как у системных переключателей.
 * Палец на трекпаде нужен, иначе ничего не слышно и не чувствуется. На других системах не делает ничего.
 */
object Haptics {
    /** Показывать ли выключатель в настройках: отклик есть только на Mac. */
    val available = System.getProperty("os.name").orEmpty().startsWith("Mac")

    /** Выключается в настройках. */
    @Volatile var enabled = true

    /** Привязка к Cocoa готова. Нужна для проверки в тестах. */
    val ready get() = cocoa != null

    private class Cocoa(val performer: Pointer, val select: Pointer, val send: Function)

    private val cocoa: Cocoa? by lazy {
        if (!available) null else runCatching {
            NativeLibrary.getInstance("/System/Library/Frameworks/AppKit.framework/AppKit")
            val objc = NativeLibrary.getInstance("objc")
            val find = objc.getFunction("objc_getClass")
            val name = objc.getFunction("sel_registerName")
            val send = objc.getFunction("objc_msgSend")
            fun sel(s: String) = name.invokePointer(arrayOf(s))
            val manager = find.invokePointer(arrayOf("NSHapticFeedbackManager"))
            val performer = send.invokePointer(arrayOf(manager, sel("defaultPerformer")))
            send.invokePointer(arrayOf(performer, sel("retain")))
            Cocoa(performer, sel("performFeedbackPattern:performanceTime:"), send)
        }.getOrNull()
    }

    private var lastAt = 0L

    private fun play(pattern: Long, gapMs: Long) {
        if (!enabled) return
        val c = cocoa ?: return
        val now = System.nanoTime()
        // Быстрая прокрутка не должна превращаться в жужжание
        if (now - lastAt < gapMs * 1_000_000) return
        lastAt = now
        // pattern: 1 — выравнивание, 2 — смена уровня; время 1 — сразу
        runCatching { c.send.invokeVoid(arrayOf(c.performer, c.select, pattern, 1L)) }
    }

    /** Еле заметный щелчок: обложка встала на место, глава выбрана, страница перевёрнута. */
    fun tick() = play(1, 55)

    /** Чуть плотнее: переключатель щёлкнул. */
    fun bump() = play(2, 120)
}
