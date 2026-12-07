package com.example.voice.vision

import org.junit.Assert.*
import org.junit.Test

class LiveVisionTest {
    @Test fun staticFramesUseLastAcceptedSampleAsBaseline() {
        val filter = FrameChangeFilter()
        val sample = IntArray(1024)
        assertTrue(filter.changed(sample, 4))
        filter.accepted(sample)
        sample[10] = 0xffffff
        assertFalse(filter.changed(sample, 4))
        for (i in 11..14) sample[i] = 0xffffff
        assertTrue(filter.changed(sample, 4))
        filter.accepted(sample)
        assertFalse(filter.changed(sample, 4))
        filter.reset()
        assertTrue(filter.changed(sample, 4))
    }
    @Test fun importantWarningWinsAndCooldownSurvivesChangingFrames() {
        val policy = ObservationPolicy()
        val error = requireNotNull(policy.event("Completed\nApp not installed"))
        assertEquals("app not installed", error)
        assertTrue(policy.eligible(error, 100, 30000))
        policy.announced(error, 100)
        assertFalse(policy.eligible(error, 60000, 30000))
        assertNull(policy.event("Continue"))
        assertFalse(policy.eligible(null, 200, 30000))
        assertFalse(policy.eligible(error, 250, 30000))
        assertTrue(policy.eligible(error, 30100, 30000))
    }
    @Test fun stoppedConsentCannotPublishAfterNextStart() {
        val lease = requireNotNull(LiveVision.begin())
        assertNull(LiveVision.begin())
        assertFalse(LiveVision.publish(lease, byteArrayOf(1)) { true })
        assertTrue(LiveVision.transition(lease, SharePhase.ACTIVE))
        assertTrue(LiveVision.publish(lease, byteArrayOf(1)) { true })
        assertTrue(LiveVision.transition(lease, SharePhase.PAUSED))
        assertNull(LiveVision.requestDetail())
        LiveVision.transition(lease, SharePhase.STOPPED)
        val next = requireNotNull(LiveVision.begin())
        assertFalse(LiveVision.publish(lease, byteArrayOf(1)) { true })
        assertFalse(LiveVision.transition(lease, SharePhase.ACTIVE))
        LiveVision.transition(next, SharePhase.STOPPED)
    }
}
