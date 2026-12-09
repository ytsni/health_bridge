package cachet.plugins.health

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Duration
import java.time.Instant

// Sleep stage reads return the stages that start in the read's range, whichever session they
// belong to, as HealthKit does. Ported from upstream carp-health-flutter commit 98cb8b2.
//
// Health Connect matches sleep sessions by their start time: a read from 00:15 returns no stage
// of a night that began at 22:00. A stage read therefore also reads the sessions that began in
// the SLEEP_LOOKBACK before the range, and keeps only the stages that start inside the range.
// SLEEP_SESSION reads are unchanged: they return the sessions that start in the range.

/** How far before a stage read's start to look for sessions whose stages start in the range. */
internal val SLEEP_LOOKBACK: Duration = Duration.ofHours(24)

/** Whether [dataType] is a sleep stage type: a sleep type other than SLEEP_SESSION. */
internal fun isSleepStageType(dataType: String): Boolean =
        dataType in HealthConstants.mapSleepStageToType.values

/**
 * Reads, page by page, the sleep sessions that began in the [SLEEP_LOOKBACK] before [startTime]
 * and may hold stages that start at or after it, leaving out [pageSessionIds] (the sessions the
 * read of the range itself returned).
 */
internal suspend fun readSleepLookbackSessions(
        client: HealthConnectClient,
        startTime: Instant,
        pageSessionIds: Set<String>,
): List<Record> {
    // Nothing to look back at from a read that starts at the epoch, a common "everything" start.
    val lookbackStart = maxOf(startTime.minus(SLEEP_LOOKBACK), Instant.EPOCH)
    if (!lookbackStart.isBefore(startTime)) return emptyList()
    val sessions = mutableListOf<Record>()
    var pageToken: String? = null
    do {
        val response =
                client.readRecords(
                        ReadRecordsRequest(
                                recordType = SleepSessionRecord::class,
                                timeRangeFilter = TimeRangeFilter.between(lookbackStart, startTime),
                                pageToken = pageToken,
                        )
                )
        sessions.addAll(keepSleepLookbackSessions(response.records, startTime, pageSessionIds))
        pageToken = response.pageToken?.takeUnless { it.isEmpty() }
    } while (pageToken != null)
    return sessions
}

/**
 * The [sessions] of a lookback read that end after [startTime] and are not among
 * [pageSessionIds], which keeps the lookback harmless should Health Connect match by overlap. A
 * session that ends at [startTime] has no stage that starts at or after it.
 */
internal fun keepSleepLookbackSessions(
        sessions: List<Record>,
        startTime: Instant,
        pageSessionIds: Set<String>,
): List<Record> =
        sessions.filter {
            it is SleepSessionRecord &&
                    it.endTime.isAfter(startTime) &&
                    it.metadata.id !in pageSessionIds
        }

/** Whether [stage] starts in [from, to). */
internal fun sleepStageStartsIn(stage: SleepSessionRecord.Stage, from: Instant, to: Instant): Boolean =
        !stage.startTime.isBefore(from) && stage.startTime.isBefore(to)
