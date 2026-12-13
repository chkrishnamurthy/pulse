package com.fitbittrack.pulse.run

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Length
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.time.Instant
import java.time.ZoneId

/**
 * Runs and walks in Health Connect. Off until the user switches it on. Writes the session, its route and
 * its distance; never steps or heart rate, which the phone and the band write themselves.
 * Changes and deletes only Pulse's own records.
 */
class RunHealth(private val context: Context) {

    fun available(): Boolean = HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE

    private fun client() = HealthConnectClient.getOrCreate(context)

    private suspend fun granted(): Set<String> = client().permissionController.getGrantedPermissions()

    /** The session itself may be written. Route and distance are extras the user can refuse. */
    suspend fun canWrite(): Boolean = quiet(false) { available() && WRITE in granted() }

    /** Writes a saved session, if switched on and allowed. The same one again replaces the first. */
    suspend fun write(run: RunEntity): Boolean = quiet(false) {
        if (run.state != RunRowState.Saved || run.elapsedMs < 1_000) return@quiet false
        if (!RunGraph.prefs(context).settings.first().healthConnect || !available()) return@quiet false
        val granted = granted()
        if (WRITE !in granted) return@quiet false
        val route = if (ROUTE in granted && run.kind != RunKind.Treadmill) {
            val engine = RunGraph.repository(context).engine(run)
            routeOf(run, engine.route.flatten())
        } else null
        client().insertRecords(records(run, route, distance = DISTANCE in granted))
        // An edit can take the distance away; an old record would otherwise stay.
        if (DISTANCE in granted && (run.meters ?: 0.0) <= 0) client().deleteRecords(DistanceRecord::class, emptyList(), listOf(distanceId(run.id)))
        true
    }

    suspend fun remove(runId: String) {
        quiet(Unit) {
            if (!available()) return@quiet
            val granted = granted()
            if (WRITE in granted) client().deleteRecords(ExerciseSessionRecord::class, emptyList(), listOf(sessionId(runId)))
            if (DISTANCE in granted) client().deleteRecords(DistanceRecord::class, emptyList(), listOf(distanceId(runId)))
        }
    }

    private suspend fun <T> quiet(fallback: T, block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // The app carries on without Health Connect, but the reason must be findable.
        android.util.Log.w("RunHealth", "Health Connect call failed", e)
        fallback
    }

    companion object {
        val WRITE = HealthPermission.getWritePermission(ExerciseSessionRecord::class)
        val DISTANCE = HealthPermission.getWritePermission(DistanceRecord::class)
        const val ROUTE = HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE
        val PERMISSIONS = setOf(WRITE, DISTANCE, ROUTE)

        fun sessionId(runId: String) = "pulse-run-$runId"
        fun distanceId(runId: String) = "pulse-run-$runId-distance"

        fun typeOf(kind: RunKind): Int = when (kind) {
            RunKind.Run -> ExerciseSessionRecord.EXERCISE_TYPE_RUNNING
            RunKind.Walk -> ExerciseSessionRecord.EXERCISE_TYPE_WALKING
            RunKind.Treadmill -> ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL
        }

        /** Route points as Health Connect wants them: inside the session, one for each moment, in order. */
        fun routeOf(run: RunEntity, points: List<GeoPoint>): ExerciseRoute? {
            val locations = points.filter { it.t in 0 until run.elapsedMs && it.lat in -90.0..90.0 && it.lon in -180.0..180.0 }
                .sortedBy { it.t }.distinctBy { it.t }
                .map { p ->
                    ExerciseRoute.Location(
                        time = Instant.ofEpochMilli(run.startMs + p.t), latitude = p.lat, longitude = p.lon,
                        altitude = p.altitude?.let(Length::meters),
                    )
                }
            return locations.takeIf { it.size >= 2 }?.let { ExerciseRoute(it) }
        }

        fun records(run: RunEntity, route: ExerciseRoute?, distance: Boolean): List<Record> {
            val zone = runCatching { ZoneId.of(run.zone) }.getOrDefault(ZoneId.systemDefault())
            val start = Instant.ofEpochMilli(run.startMs)
            val end = Instant.ofEpochMilli(run.endMs)
            val startOffset = zone.rules.getOffset(start)
            val endOffset = zone.rules.getOffset(end)
            fun meta(id: String) = Metadata.activelyRecorded(Device(type = Device.TYPE_PHONE), clientRecordId = id, clientRecordVersion = run.changedMs)
            val session = ExerciseSessionRecord(
                startTime = start, startZoneOffset = startOffset, endTime = end, endZoneOffset = endOffset,
                metadata = meta(sessionId(run.id)), exerciseType = typeOf(run.kind), title = run.title,
                notes = run.note.ifBlank { null }, exerciseRoute = route,
            )
            val meters = run.meters?.takeIf { distance && it > 0 }
                ?.let { DistanceRecord(startTime = start, startZoneOffset = startOffset, endTime = end, endZoneOffset = endOffset, distance = Length.meters(it), metadata = meta(distanceId(run.id))) }
            return listOfNotNull(session, meters)
        }
    }
}
