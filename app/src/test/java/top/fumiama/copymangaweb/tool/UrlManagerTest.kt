package top.fumiama.copymangaweb.tool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlManagerTest {
    private fun ok(ms: Long) = UrlManager.ProbeMetrics(ms, 0, true)
    private val fail = UrlManager.ProbeMetrics(Long.MAX_VALUE, 0, false)

    @Test
    fun keepsCurrentSourceWhileItWorksEvenIfSlower() {
        assertNull(UrlManager.pickFailover("a", mapOf("a" to ok(2000), "b" to ok(100))))
    }

    @Test
    fun switchesToFastestWhenCurrentIsDead() {
        assertEquals("c", UrlManager.pickFailover("a", mapOf("a" to fail, "b" to ok(300), "c" to ok(100))))
    }

    @Test
    fun staysPutWhenEverythingIsDown() {
        assertNull(UrlManager.pickFailover("a", mapOf("a" to fail, "b" to fail)))
    }

    @Test
    fun everyCandidateHasDescriptor() {
        assertEquals(UrlManager.candidates, UrlManager.getSourceDescriptors().map { it.url })
        assertTrue(UrlManager.allowedPrefixes.contains("https://copy5000.com"))
    }
}
