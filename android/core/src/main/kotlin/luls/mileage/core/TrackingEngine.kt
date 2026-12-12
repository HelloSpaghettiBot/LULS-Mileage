package luls.mileage.core

import java.util.UUID
import kotlin.math.*

enum class Phase { IDLE, POSSIBLE_DRIVE, ACTIVE_DRIVE, TEMPORARY_STOP, POSSIBLE_END, FINALIZE, PAUSED, RECOVERY, DEGRADED }
enum class Motion { UNKNOWN, VEHICLE, WALKING, CYCLING, STILL }

data class Fix(
    val id: String = UUID.randomUUID().toString(), val utcMs: Long, val elapsedMs: Long,
    val lat: Double, val lon: Double, val accuracy: Double, val speed: Double? = null,
    val bearing: Double? = null, val altitude: Double? = null
) {
    fun valid() = lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0 &&
        accuracy.isFinite() && accuracy >= 0 && (speed == null || speed.isFinite() && speed >= 0)
}

data class TrackerConfig(
    val confirmationPoints: Int = 3, val confirmationMs: Long = 10_000,
    val startDisplacementM: Double = 80.0, val movementSpeed: Double = 4.5,
    val temporaryStopMs: Long = 30_000, val possibleEndMs: Long = 300_000,
    val finalizeMs: Long = 600_000, val walkingEndMs: Long = 120_000,
    val gapMs: Long = 60_000, val maxAccuracyM: Double = 50.0, val maxSpeedMps: Double = 75.0
)

/** Entire snapshot is written in the SAME transaction as each observation. */
data class Snapshot(
    val phase: Phase = Phase.IDLE, val sessionId: String? = null, val manual: Boolean = false,
    val startedUtcMs: Long? = null, val lastObservedElapsedMs: Long? = null,
    val anchor: Fix? = null, val buffer: List<Fix> = emptyList(), val movingCount: Int = 0,
    val distanceM: Double = 0.0, val gapCount: Int = 0, val stopSinceMs: Long? = null,
    val lastMotionMs: Long? = null, val motion: Motion = Motion.UNKNOWN, val boot: Int = 0
)
data class Outcome(val state: Snapshot, val accepted: Boolean = false, val addedM: Double = 0.0,
    val flags: Set<String> = emptySet(), val finished: Snapshot? = null, val started: Boolean = false)

object Geo {
    const val EARTH_RADIUS_M = 6_371_008.8
    fun meters(a: Fix, b: Fix): Double {
        val p1 = Math.toRadians(a.lat); val p2 = Math.toRadians(b.lat)
        val dp = p2 - p1; val dl = Math.toRadians(b.lon - a.lon)
        val h = sin(dp / 2).pow(2) + cos(p1) * cos(p2) * sin(dl / 2).pow(2)
        return 2 * EARTH_RADIUS_M * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }
}

class TrackingEngine(val config: TrackerConfig = TrackerConfig()) {
    private val recording = setOf(Phase.ACTIVE_DRIVE, Phase.TEMPORARY_STOP, Phase.POSSIBLE_END)
    fun motion(s: Snapshot, motion: Motion, elapsedMs: Long): Snapshot =
        s.copy(motion = motion, lastMotionMs = elapsedMs)

    fun start(s: Snapshot, utcMs: Long, boot: Int): Snapshot {
        require(s.sessionId == null) { "Finish or recover the existing session first" }
        return Snapshot(phase = Phase.ACTIVE_DRIVE, sessionId = UUID.randomUUID().toString(), manual = true,
            startedUtcMs = utcMs, boot = boot)
    }
    fun finish(s: Snapshot): Outcome {
        val next = Snapshot(phase = if (s.phase == Phase.PAUSED) Phase.PAUSED else Phase.IDLE, boot = s.boot)
        return if (s.sessionId == null) Outcome(next) else
            Outcome(next, finished = s.copy(phase = Phase.FINALIZE), flags = setOf("user_stop"))
    }

    /** A restart never bridges an unobserved interval, even if the gap is short. */
    fun recover(s: Snapshot, boot: Int): Snapshot = s.copy(
        phase = if (s.sessionId != null) Phase.RECOVERY else s.phase,
        anchor = null, lastObservedElapsedMs = null, buffer = emptyList(), movingCount = 0,
        gapCount = s.gapCount + if (s.sessionId != null) 1 else 0, stopSinceMs = null,
        motion = Motion.UNKNOWN, lastMotionMs = null, boot = boot)

    fun pause(s: Snapshot) = s.copy(phase = Phase.PAUSED, anchor = null, buffer = emptyList(), stopSinceMs = null)
    fun resume(s: Snapshot) = s.copy(phase = if (s.sessionId != null) Phase.RECOVERY else Phase.IDLE,
        anchor = null, lastObservedElapsedMs = null, gapCount = s.gapCount + if (s.sessionId != null) 1 else 0)

    fun tick(s: Snapshot, elapsedMs: Long): Outcome {
        if (s.manual || s.phase !in recording) return Outcome(s)
        if (s.anchor?.let { elapsedMs - it.elapsedMs > config.gapMs } == true)
            return Outcome(s.copy(phase = Phase.DEGRADED, stopSinceMs = null), flags = setOf("missing_coverage"))
        if (s.stopSinceMs == null) return Outcome(s)
        val stopped = elapsedMs - s.stopSinceMs
        val freshWalking = s.motion == Motion.WALKING && s.lastMotionMs?.let { elapsedMs - it in 0..120_000 } == true
        if (stopped >= config.finalizeMs || stopped >= config.walkingEndMs && freshWalking)
            return Outcome(Snapshot(boot = s.boot), finished = s.copy(phase = Phase.FINALIZE), flags = setOf("stationary_end"))
        return Outcome(s.copy(phase = when {
            stopped >= config.possibleEndMs -> Phase.POSSIBLE_END
            stopped >= config.temporaryStopMs -> Phase.TEMPORARY_STOP
            else -> s.phase
        }))
    }

    fun observe(original: Snapshot, p: Fix): Outcome {
        if (original.phase == Phase.PAUSED) return Outcome(original, flags = setOf("paused"))
        if (!p.valid()) return Outcome(original, flags = setOf("invalid"))
        if (original.lastObservedElapsedMs?.let { p.elapsedMs <= it } == true)
            return Outcome(original, flags = setOf("out_of_order"))
        var s = original.copy(lastObservedElapsedMs = p.elapsedMs)
        if (p.accuracy > config.maxAccuracyM) return Outcome(s, flags = setOf("poor_accuracy"))
        val previous = s.anchor
        val dt = previous?.let { p.elapsedMs - it.elapsedMs }
        val distance = previous?.let { Geo.meters(it, p) } ?: 0.0
        if (dt != null && dt <= config.gapMs && distance / (dt / 1000.0) > config.maxSpeedMps)
            return Outcome(s, flags = setOf("impossible_jump"))
        val gap = dt != null && dt > config.gapMs
        val drift = previous != null && distance < max(3.0, min(previous.accuracy, p.accuracy) * 0.6)
        // Retain the anchor during drift so slow credible displacement can accumulate.
        val acceptedDistance = if (gap || drift) 0.0 else distance
        val measuredSpeed = if (dt != null && dt > 0 && !gap) distance / (dt / 1000.0) else 0.0
        val speed = p.speed ?: measuredSpeed
        val motionFresh = s.lastMotionMs?.let { p.elapsedMs - it in 0..120_000 } == true
        val excluded = motionFresh && s.motion in setOf(Motion.WALKING, Motion.CYCLING)
        val moving = !excluded && speed >= config.movementSpeed && !drift
        val flags = mutableSetOf<String>()
        if (gap) flags += "coverage_gap"
        if (drift) flags += "drift"
        if (s.phase == Phase.RECOVERY || s.phase == Phase.DEGRADED) {
            s = s.copy(phase = if (s.sessionId != null) Phase.ACTIVE_DRIVE else Phase.IDLE, stopSinceMs = null)
            flags += "recovered_without_bridge"
        }
        if (s.sessionId != null) {
            s = s.copy(distanceM = s.distanceM + acceptedDistance,
                gapCount = s.gapCount + if (gap) 1 else 0,
                anchor = if (drift) previous?.copy(utcMs = p.utcMs, elapsedMs = p.elapsedMs) else p,
                stopSinceMs = if (speed > 1.4 && !drift) null else s.stopSinceMs ?: p.elapsedMs,
                phase = if (speed > 1.4 && !drift) Phase.ACTIVE_DRIVE else s.phase)
            val timer = tick(s, p.elapsedMs)
            return timer.copy(accepted = !drift, addedM = acceptedDistance, flags = flags + timer.flags)
        }
        if (excluded) return Outcome(Snapshot(boot = s.boot, motion = s.motion, lastMotionMs = s.lastMotionMs,
            lastObservedElapsedMs = p.elapsedMs, anchor = p), flags = flags + "non_vehicle")
        val buffer = (s.buffer + p).filter { p.elapsedMs - it.elapsedMs <= 180_000 }.takeLast(24)
        val movingCount = if (moving) s.movingCount + 1 else 0
        if (!moving && s.phase == Phase.POSSIBLE_DRIVE) return Outcome(s.copy(phase = Phase.IDLE,
            buffer = listOf(p), anchor = p, movingCount = 0), accepted = true, flags = flags)
        s = s.copy(buffer = buffer, anchor = if (drift) previous else p, movingCount = movingCount,
            phase = if (moving) Phase.POSSIBLE_DRIVE else Phase.IDLE)
        val first = buffer.first()
        if (movingCount >= config.confirmationPoints && p.elapsedMs - first.elapsedMs >= config.confirmationMs &&
            Geo.meters(first, p) >= config.startDisplacementM) {
            // Reprocess buffered pairs with exactly the same quality rules as active observations.
            var replay = Snapshot(phase = Phase.ACTIVE_DRIVE, sessionId = UUID.randomUUID().toString(),
                startedUtcMs = first.utcMs, boot = s.boot)
            for (point in buffer) replay = observe(replay, point).state
            return Outcome(replay.copy(motion = s.motion, lastMotionMs = s.lastMotionMs), accepted = true,
                flags = flags, started = true)
        }
        return Outcome(s, accepted = !drift, flags = flags)
    }
}
