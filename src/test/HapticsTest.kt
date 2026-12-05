package sumi

import kotlin.test.Test
import kotlin.test.assertTrue

class HapticsTest {
    @Test fun `cocoa binding resolves on mac and is silent elsewhere`() {
        if (Haptics.available) assertTrue(Haptics.ready, "NSHapticFeedbackManager не нашёлся")
        // Ни на какой системе вызов не должен падать
        Haptics.tick()
        Haptics.bump()
    }
}
