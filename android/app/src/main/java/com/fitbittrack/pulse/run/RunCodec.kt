package com.fitbittrack.pulse.run

/**
 * Events as short lines of text: "F,1000,12.9,77.6,5,,3.1". One letter, the session time, then the values;
 * an empty value is "not known". Clock ticks are not kept. A line that cannot be read is left out, so one
 * damaged line never loses a whole run.
 */
object RunCodec {

    fun encode(events: List<RunEvent>): String = buildString {
        for (e in events) {
            val line = line(e) ?: continue
            append(line).append('\n')
        }
    }

    fun decode(data: String): List<RunEvent> = data.split('\n').mapNotNull(::read)

    private fun line(e: RunEvent): String? {
        fun of(code: Char, vararg v: Any?) = "$code,${e.t}" + v.joinToString("") { ",${it ?: ""}" }
        return when (e) {
            is RunEvent.Fix -> of('F', e.lat, e.lon, e.accuracy, e.altitude, e.speed)
            is RunEvent.Steps -> of('S', e.counter)
            is RunEvent.Heart -> of('H', e.bpm)
            is RunEvent.Altitude -> of('A', e.meters)
            is RunEvent.Speed -> of('V', e.metersPerSecond)
            is RunEvent.Incline -> of('I', e.percent)
            is RunEvent.Pause -> of('P')
            is RunEvent.Resume -> of('R')
            is RunEvent.SensorsLost -> of('L')
            is RunEvent.Finish -> of('X')
            is RunEvent.Tick -> null
        }
    }

    private fun read(line: String): RunEvent? {
        val p = line.split(',')
        val t = p.getOrNull(1)?.toLongOrNull() ?: return null
        fun d(i: Int) = p.getOrNull(i)?.toDoubleOrNull()?.takeIf { it.isFinite() }
        return when (p[0]) {
            "F" -> RunEvent.Fix(t, d(2) ?: return null, d(3) ?: return null, d(4)?.toFloat() ?: return null, d(5), d(6)?.toFloat())
            "S" -> RunEvent.Steps(t, p.getOrNull(2)?.toLongOrNull() ?: return null)
            "H" -> RunEvent.Heart(t, p.getOrNull(2)?.toIntOrNull())
            "A" -> RunEvent.Altitude(t, d(2) ?: return null)
            "V" -> RunEvent.Speed(t, d(2))
            "I" -> RunEvent.Incline(t, d(2) ?: return null)
            "P" -> RunEvent.Pause(t)
            "R" -> RunEvent.Resume(t)
            "L" -> RunEvent.SensorsLost(t)
            "X" -> RunEvent.Finish(t)
            else -> null
        }
    }
}
