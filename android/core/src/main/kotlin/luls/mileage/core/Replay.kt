package luls.mileage.core

import java.io.File

/** Synthetic fixture playback. This does not measure real-device accuracy. */
fun main(args: Array<String>) {
    require(args.isNotEmpty()) { "Pass a fixture CSV with elapsed_ms,utc_ms,lat,lon,accuracy_m,speed_mps" }
    val engine = TrackingEngine()
    var state = Snapshot()
    for (line in File(args[0]).readLines().drop(1).filter { it.isNotBlank() }) {
        val row = line.split(',')
        val fix = Fix(utcMs = row[1].toLong(), elapsedMs = row[0].toLong(), lat = row[2].toDouble(),
            lon = row[3].toDouble(), accuracy = row[4].toDouble(), speed = row[5].toDouble())
        val before = state.phase; val result = engine.observe(state, fix); state = result.state
        if (before != state.phase) println("${fix.elapsedMs},${before.name},${state.phase.name},${result.flags.joinToString("|")}")
    }
    println("Measured meters=${state.distanceM}; gaps=${state.gapCount}; state=${state.phase}")
}
