package top.e404.training

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class CountdownChipTest {
    @Test fun `总秒数跨分钟递减且最后不足一秒仍显示一秒`() = runBlocking {
        val deadline = 60_001L
        var now = 0L
        val labels = mutableListOf(countdownChipText(deadline - now))
        awaitChipCountdown(deadline, { now }, { now += it }) { tick -> labels += countdownChipText(deadline - tick) }
        assertEquals((61 downTo 1).map { "${it}秒" }, labels)
        assertEquals(deadline, now)
        assertEquals("0秒", countdownChipText(deadline - now))
    }

    @Test fun `唤醒晚时直接显示当前剩余秒数而不补发旧通知`() = runBlocking {
        var now = 0L
        val frames = mutableListOf<Pair<Long, String>>()
        awaitChipCountdown(5_250, { now }, { now += it + if (now == 0L) 2_300 else 0 }) { tick ->
            frames += tick to countdownChipText(5_250 - tick)
        }
        assertEquals(listOf(2550L to "3秒", 3250L to "2秒", 4250L to "1秒"), frames)
        assertEquals(5250L, now)
    }
}
