package luls.mileage.core

import org.junit.Assert.*
import org.junit.Test

class TrackingEngineTest {
    private val engine = TrackingEngine()
    private fun fix(t: Long, eastM: Double, speed: Double = 10.0, accuracy: Double = 5.0) = Fix(
        utcMs = 1_700_000_000_000 + t, elapsedMs = t, lat = 0.0,
        lon = Math.toDegrees(eastM / Geo.EARTH_RADIUS_M), accuracy = accuracy, speed = speed)
    private fun manual() = engine.start(Snapshot(), 1_700_000_000_000, 1)
    @Test fun geodesicReferenceEquator() {
        assertEquals(111195.0802, Geo.meters(fix(0, 0.0), fix(1000, 111195.0802)), 0.001)
    }
    @Test fun confirmsWithMultiplePointsAndRecoversStart() {
        var s = Snapshot()
        for (i in 0..4) s = engine.observe(s, fix(i * 5000L, i * 50.0)).state
        assertEquals(Phase.ACTIVE_DRIVE, s.phase); assertEquals(200.0, s.distanceM, 0.001)
        assertEquals(1_700_000_000_000, s.startedUtcMs)
    }
    @Test fun isolatedFastReadingDoesNotStart() {
        val s = engine.observe(Snapshot(), fix(0, 0.0, 30.0)).state
        assertNull(s.sessionId)
    }
    @Test fun excludesCyclingAndWalking() {
        for (motion in listOf(Motion.CYCLING, Motion.WALKING)) {
            var s = engine.motion(Snapshot(), motion, 0)
            for (i in 0..10) s = engine.observe(s, fix(i * 5000L, i * 50.0)).state
            assertNull(s.sessionId)
        }
    }
    @Test fun trafficLightKeepsSession() {
        var s = engine.observe(manual().copy(manual = false), fix(0, 0.0)).state
        s = engine.observe(s, fix(5000, 50.0, 0.0)).state
        s = engine.tick(s, 65_000).state
        assertEquals(Phase.TEMPORARY_STOP, s.phase)
        val id = s.sessionId; s = engine.observe(s, fix(70_000, 100.0)).state
        assertEquals(id, s.sessionId); assertEquals(Phase.ACTIVE_DRIVE, s.phase)
    }
    @Test fun stationaryFinalizesAndPreservesShortTrip() {
        var s = engine.observe(manual().copy(manual = false), fix(0, 0.0, 0.0)).state
        s = engine.observe(s, fix(5000, 30.0, 0.0)).state
        for (i in 1..19) s = engine.observe(s, fix(5000 + i * 30_000L, 30.0, 0.0)).state
        val out = engine.observe(s, fix(605_000, 30.0, 0.0))
        assertNotNull(out.finished); assertNull(out.state.sessionId)
        assertEquals(30.0, out.finished!!.distanceM, 0.001)
    }
    @Test fun manualDoesNotAutoEnd() {
        val s = engine.observe(manual(), fix(0, 0.0, 0.0)).state
        assertNull(engine.tick(s, 900_000).finished)
    }
    @Test fun excludesGapsFromMileage() {
        var s = engine.observe(manual(), fix(0, 0.0)).state
        val out = engine.observe(s, fix(120_000, 1200.0)); s = out.state
        assertEquals(0.0, s.distanceM, 0.0); assertEquals(1, s.gapCount)
        assertTrue("coverage_gap" in out.flags)
        assertEquals(50.0, engine.observe(s, fix(125_000, 1250.0)).state.distanceM, 0.001)
    }
    @Test fun outOfOrderAndDuplicatesDoNotAlterDistance() {
        val s = engine.observe(manual(), fix(5000, 0.0)).state
        assertEquals(s, engine.observe(s, fix(1000, 100.0)).state)
        assertEquals(s, engine.observe(s, fix(5000, 100.0)).state)
    }
    @Test fun impossibleJumpDoesNotPoisonAnchor() {
        val s = engine.observe(manual(), fix(0, 0.0)).state
        val out = engine.observe(s, fix(5000, 5000.0))
        assertTrue("impossible_jump" in out.flags)
        assertEquals(50.0, engine.observe(out.state, fix(10_000, 50.0)).state.distanceM, 0.001)
    }
    @Test fun poorAccuracyDoesNotPoisonAnchor() {
        var s = engine.observe(manual(), fix(0, 0.0)).state
        s = engine.observe(s, fix(5000, 500.0, accuracy = 200.0)).state
        assertEquals(50.0, engine.observe(s, fix(10_000, 50.0)).state.distanceM, 0.001)
    }
    @Test fun slowMovementAccumulatesInsteadOfBeingDiscarded() {
        var s = engine.observe(manual(), fix(0, 0.0, 0.5)).state
        for (i in 1..20) s = engine.observe(s, fix(i * 5000L, i * 2.5, 0.5)).state
        assertEquals(50.0, s.distanceM, 0.001)
    }
    @Test fun recoveryAndPauseNeverBridgeUnobservedDistance() {
        var s = engine.observe(manual(), fix(5000, 0.0)).state
        s = engine.recover(s, 2)
        s = engine.observe(s, fix(100, 10000.0)).state
        assertEquals(0.0, s.distanceM, 0.0)
        s = engine.resume(engine.pause(s))
        s = engine.observe(s, fix(500, 20000.0)).state
        assertEquals(0.0, s.distanceM, 0.0); assertEquals(2, s.gapCount)
    }
    @Test fun clockChangesUseElapsedTime() {
        var s = engine.observe(manual(), fix(5000, 0.0)).state
        s = engine.observe(s, fix(10_000, 50.0).copy(utcMs = 0)).state
        assertEquals(50.0, s.distanceM, 0.001)
    }
    @Test fun invalidFixesRejected() {
        assertTrue("invalid" in engine.observe(Snapshot(), fix(0, 0.0).copy(lat = Double.NaN)).flags)
    }
    @Test fun lossOfGpsIsNotStationaryEvidence() {
        var s = engine.observe(manual().copy(manual = false), fix(0, 0.0, 0.0)).state
        val out = engine.tick(s, 610_000)
        assertNull(out.finished); assertEquals(Phase.DEGRADED, out.state.phase)
        s = engine.observe(out.state, fix(615_000, 10_000.0, 0.0)).state
        assertNotNull(s.sessionId); assertEquals(0.0, s.distanceM, 0.0)
    }
    @Test fun reportRoundingGolden() {
        assertEquals(725, Reporting.reimbursementMinor("16093.44", "0.725"))
        assertEquals(1, Reporting.reimbursementMinor("1609.344", "0.005"))
    }
    @Test fun spreadsheetInjectionEscaped() {
        assertEquals("\"'=SUM(A1)\"", Reporting.csvCell("=SUM(A1)"))
        assertEquals("\"a\"\"b\"", Reporting.csvCell("a\"b"))
    }
    @Test fun finishingWhilePausedNeverResumesCollection() {
        val paused = engine.pause(engine.observe(manual(), fix(0, 0.0)).state)
        val finished = engine.finish(paused)
        assertNotNull(finished.finished)
        assertNull(finished.state.sessionId)
        assertEquals(Phase.PAUSED, finished.state.phase)
        assertEquals(Phase.PAUSED, engine.finish(Snapshot(phase = Phase.PAUSED)).state.phase)
        assertTrue("paused" in engine.observe(finished.state, fix(5000, 100.0)).flags)
    }

}
