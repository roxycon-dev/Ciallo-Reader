package me.trishiraj.shadowglow

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlowRecordingKeyTest {
    @Test fun aStaticFrameReusesItsRecordingButMotionOrPaintChangesNeverDo() {
        val key = GlowRecordingKey()
        assertFalse(key.matches(1, 0x11223344, 2f, moved = false, available = true))
        key.recorded(1, 0x11223344, 2f)
        assertTrue(key.matches(1, 0x11223344, 2f, moved = false, available = true))
        // Trail positions can change while integer bounds stay the same.
        assertFalse(key.matches(2, 0x11223344, 2f, moved = false, available = true))
        assertFalse(key.matches(1, 0x11223345, 2f, moved = false, available = true))
        assertFalse(key.matches(1, 0x11223344, 0f, moved = false, available = true))
        assertFalse(key.matches(1, 0x11223344, 2f, moved = true, available = true))
        assertFalse(key.matches(1, 0x11223344, 2f, moved = false, available = false))
    }
}
