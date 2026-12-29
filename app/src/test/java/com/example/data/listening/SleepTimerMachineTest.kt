package com.example.data.listening

import org.junit.Assert.*
import org.junit.Test

class SleepTimerMachineTest {
    @Test fun freezesAcrossPausesAndCanOnlyExpireOnce() {
        var now = 0L
        val timer = SleepTimerMachine { now }
        timer.start(1)
        timer.onPlay()
        now = 10_000
        timer.onPause()
        now = 30_000
        assertEquals(50_000, timer.remaining())
        timer.onPlay()
        now = 45_000
        timer.onPause()
        now = 75_000
        assertEquals(35_000, timer.remaining())
        timer.onPlay()
        now = 110_000
        assertTrue(timer.tick())
        assertEquals(SleepMode.Off, timer.state.mode)
        assertFalse(timer.tick())
    }

    @Test fun fadeIsMonotonicAndExtensionCancelsIt() {
        var now = 0L
        val timer = SleepTimerMachine { now }
        timer.onPlay()
        timer.start(1)
        now = 50_000
        assertEquals(1f, timer.fadeVolume(), .001f)
        assertTrue(timer.tick().not())
        assertTrue(timer.state.fading)
        now = 55_000
        assertEquals(.7071f, timer.fadeVolume(), .001f)
        now = 60_000
        assertEquals(0f, timer.fadeVolume(), .001f)
        timer.extend(300_000)
        assertEquals(1f, timer.fadeVolume(), .001f)
        assertFalse(timer.state.fading)
    }

    @Test fun chapterTimerSetsASingleUseContinuation() {
        val timer = SleepTimerMachine { 0L }
        assertFalse(timer.onChapterEnd())
        timer.start(-1)
        assertTrue(timer.onChapterEnd())
        assertEquals(SleepMode.Off, timer.state.mode)
        timer.start(15)
        assertTrue(timer.consumeNextChapter())
        assertFalse(timer.consumeNextChapter())
    }
}
