package com.wk2.climate.bus

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartDetectorTest {

    /** The service connected a minute after boot: the unit just cold-booted. */
    private fun fresh() = StartDetector(uptimeAtConnectMs = 60_000)

    /** The service connected an hour into uptime: a restart mid-drive. */
    private fun late() = StartDetector(uptimeAtConnectMs = 3_600_000)

    @Test
    fun `off then on is a start`() {
        val d = late()
        assertFalse(d.onAcc(0))
        assertTrue(d.onAcc(1))
    }

    @Test
    fun `a fuel stop 1-0-1 fires again`() {
        val d = late()
        d.onAcc(0)
        assertTrue(d.onAcc(1))
        assertFalse(d.onAcc(0))
        assertTrue(d.onAcc(1))
    }

    @Test
    fun `first report on after a fresh boot is a start`() {
        assertTrue(fresh().onAcc(1))
    }

    @Test
    fun `first report on after a long uptime is not`() {
        assertFalse(late().onAcc(1))
    }

    @Test
    fun `boot window edge`() {
        assertTrue(StartDetector(uptimeAtConnectMs = 179_999).onAcc(1))
        assertFalse(StartDetector(uptimeAtConnectMs = 180_000).onAcc(1))
    }

    @Test
    fun `repeated on is not a second start`() {
        val d = fresh()
        d.onAcc(1)
        assertFalse(d.onAcc(1))
    }
}
