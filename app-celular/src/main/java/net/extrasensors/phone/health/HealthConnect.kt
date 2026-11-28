package net.extrasensors.phone.health

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import net.extrasensors.phone.stats.BpReading
import net.extrasensors.phone.stats.SleepSession
import net.extrasensors.phone.stats.StageSpan
import java.time.Instant
import kotlin.reflect.KClass

/**
 * Leitura do Health Connect (só leitura). O Samsung Health publica lá o sono medido pelo relógio,
 * a pressão arterial e a FC de repouso, se a sincronização com o Health Connect estiver ligada
 * no Samsung Health.
 */
object HealthConnect {
    val PERMISSIONS: Set<String> = setOf(
        HealthPermission.getReadPermission(SleepSessionRecord::class),
        HealthPermission.getReadPermission(BloodPressureRecord::class),
        HealthPermission.getReadPermission(RestingHeartRateRecord::class),
    )

    enum class Status { AVAILABLE, NEEDS_UPDATE, UNAVAILABLE }

    fun status(context: Context): Status = when (HealthConnectClient.getSdkStatus(context)) {
        HealthConnectClient.SDK_AVAILABLE -> Status.AVAILABLE
        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> Status.NEEDS_UPDATE
        else -> Status.UNAVAILABLE
    }

    private fun client(context: Context) = HealthConnectClient.getOrCreate(context)

    suspend fun granted(context: Context): Set<String> =
        client(context).permissionController.getGrantedPermissions()

    private suspend fun <T : Record> readAll(context: Context, type: KClass<T>, from: Long, to: Long): List<T> {
        val out = mutableListOf<T>()
        var token: String? = null
        do {
            val resp = client(context).readRecords(
                ReadRecordsRequest(
                    recordType = type,
                    timeRangeFilter = TimeRangeFilter.between(Instant.ofEpochMilli(from), Instant.ofEpochMilli(to)),
                    pageToken = token,
                )
            )
            out += resp.records
            token = resp.pageToken
        } while (token != null)
        return out
    }

    suspend fun sleep(context: Context, from: Long, to: Long): List<SleepSession> =
        readAll(context, SleepSessionRecord::class, from, to).map { r ->
            SleepSession(
                r.startTime.toEpochMilli(), r.endTime.toEpochMilli(),
                r.stages.map { StageSpan(it.startTime.toEpochMilli(), it.endTime.toEpochMilli(), it.stage) },
            )
        }

    suspend fun bloodPressure(context: Context, from: Long, to: Long): List<BpReading> =
        readAll(context, BloodPressureRecord::class, from, to).map {
            BpReading(it.time.toEpochMilli(), it.systolic.inMillimetersOfMercury, it.diastolic.inMillimetersOfMercury)
        }.sortedBy { it.time }

    suspend fun restingHr(context: Context, from: Long, to: Long): List<Pair<Long, Long>> =
        readAll(context, RestingHeartRateRecord::class, from, to).map { it.time.toEpochMilli() to it.beatsPerMinute }
            .sortedBy { it.first }
}
