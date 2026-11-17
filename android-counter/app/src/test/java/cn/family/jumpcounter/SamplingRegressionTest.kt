package cn.family.jumpcounter

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos

/** Sampling regressions, not a substitute for real labelled jump-rope footage. */
class SamplingRegressionTest {
    private fun countAt(fps: Int, hz: Double): Int {
        val counter = JumpCounter()
        val durationMs = 30 * 1000.0 / hz
        for (i in 0..(durationMs * fps / 1000).toInt()) {
            val t = (i * 1000.0 / fps).toLong()
            val y = .6 - .025 * (1 - cos(2 * PI * hz * t / 1000))
            counter.update(t, y, .22, true)
        }
        return counter.count
    }

    @Test fun lowFrameRateMustNotRequireAnotherFrameAfterConfirmedLanding() {
        val count = countAt(10, 3.0)
        println("30 synthetic cycles, 3 jumps/s, 10 results/s: $count counted")
        assertTrue("A completed sampled landing was lost: $count / 30", count in 29..30)
    }

    @Test fun reportSamplingMatrix() {
        for (fps in listOf(10, 12, 15, 20, 30)) {
            for (hz in listOf(2.0, 3.0, 4.0)) {
                val count = countAt(fps, hz)
                println("fps=$fps hz=$hz expected=30 counted=$count")
                if (fps / hz >= 3) assertTrue("fps=$fps hz=$hz: $count / 30", count in 29..30)
            }
        }
    }

    @Test fun confirmedLandingCountsOnThatSample() {
        val counter = JumpCounter()
        counter.update(0, .60, .22, true)
        counter.update(50, .56, .22, true)
        counter.update(100, .55, .22, true)
        assertTrue("Do not wait for another frame after a confirmed return",
            counter.update(150, .60, .22, true))
    }
}
