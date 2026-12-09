package cachet.plugins.health

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.response.ReadRecordsResponse
import androidx.health.connect.client.testing.FakeHealthConnectClient
import androidx.health.connect.client.time.TimeRangeFilter
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel.Result
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * Sleep stage reads return the stages that start in the range, whichever session they belong to,
 * as HealthKit does (upstream commit 98cb8b2). Health Connect matches sleep sessions by their start
 * time ([StartMatchingSleepClient]), so a night that began before the range used to be missed
 * entirely, and a range that ends mid-session used to return the stages after its end.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HealthSleepStageReadTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun afternoonRead_returnsTheStagesOfANightThatBeganBeforeTheRange() =
            runTest(dispatcher) {
                val fake = FakeHealthConnectClient()
                fake.insertRecords(listOf(night()))

                val points = readStages(fake, at("2026-07-02T00:15:00Z"), at("2026-07-02T16:15:00Z"))

                assertEquals(listOf(at("2026-07-02T01:00:00Z")), points.map(::dateFrom))
            }

    @Test
    fun eveningRead_leavesOutTheStagesThatStartAfterTheRange() =
            runTest(dispatcher) {
                val fake = FakeHealthConnectClient()
                fake.insertRecords(listOf(night()))

                val points = readStages(fake, at("2026-07-01T06:30:00Z"), at("2026-07-01T22:30:00Z"))

                assertEquals(listOf(at("2026-07-01T22:10:00Z")), points.map(::dateFrom))
            }

    @Test
    fun consecutiveRanges_returnEachStageOnce() =
            runTest(dispatcher) {
                val fake = FakeHealthConnectClient()
                fake.insertRecords(listOf(night()))

                val evening = readStages(fake, at("2026-07-01T06:30:00Z"), at("2026-07-01T22:30:00Z"))
                val morning = readStages(fake, at("2026-07-01T22:30:00Z"), at("2026-07-02T14:30:00Z"))

                assertEquals(
                        listOf(at("2026-07-01T22:10:00Z"), at("2026-07-02T01:00:00Z")),
                        (evening + morning).map(::dateFrom),
                )
            }

    @Test
    fun sessionRead_stillReturnsTheSessionsThatStartInTheRange() =
            runTest(dispatcher) {
                val fake = FakeHealthConnectClient()
                fake.insertRecords(listOf(night()))

                val early = read(fake, "SLEEP_SESSION", at("2026-07-02T00:15:00Z"), at("2026-07-02T16:15:00Z"))
                val covering = read(fake, "SLEEP_SESSION", at("2026-07-01T21:00:00Z"), at("2026-07-02T16:15:00Z"))

                assertEquals(0, early.size)
                assertEquals(1, covering.size)
            }

    @Test
    fun keepLookbackSessions_dropsSessionsEndingByTheStartOrAlreadyRead() =
            runTest(dispatcher) {
                val start = at("2026-07-02T00:15:00Z")
                val fake = FakeHealthConnectClient()
                fake.insertRecords(
                        listOf(
                                session(at("2026-07-01T20:00:00Z"), start),
                                session(at("2026-07-01T22:00:00Z"), at("2026-07-02T06:00:00Z")),
                                session(at("2026-07-01T23:00:00Z"), at("2026-07-02T07:00:00Z")),
                        )
                )
                val stored =
                        fake.readRecords(
                                        ReadRecordsRequest(
                                                SleepSessionRecord::class,
                                                TimeRangeFilter.between(
                                                        at("2026-07-01T00:00:00Z"),
                                                        at("2026-07-03T00:00:00Z"),
                                                ),
                                        )
                                )
                                .records
                                .sortedBy { it.startTime }
                assertEquals(3, stored.size)
                val (_, alreadyRead, spanning) = stored

                val kept =
                        keepSleepLookbackSessions(stored, start, setOf(alreadyRead.metadata.id))

                assertEquals(listOf(spanning), kept)
            }

    private suspend fun kotlinx.coroutines.test.TestScope.readStages(
            fake: FakeHealthConnectClient,
            start: Instant,
            end: Instant,
    ): List<Map<*, *>> = read(fake, "SLEEP_ASLEEP", start, end)

    private suspend fun kotlinx.coroutines.test.TestScope.read(
            fake: FakeHealthConnectClient,
            dataType: String,
            start: Instant,
            end: Instant,
    ): List<Map<*, *>> {
        val reader =
                HealthDataReader(StartMatchingSleepClient(fake), CoroutineScope(dispatcher), HealthDataConverter())
        val result = CapturingResult()
        reader.getData(
                MethodCall(
                        "getData",
                        hashMapOf(
                                "dataTypeKey" to dataType,
                                "startTime" to start.toEpochMilli(),
                                "endTime" to end.toEpochMilli(),
                                "recordingMethodsToFilter" to emptyList<Int>(),
                        ),
                ),
                result,
        )
        advanceUntilIdle()
        @Suppress("UNCHECKED_CAST")
        return result.successes.single() as List<Map<*, *>>
    }

    private fun night() =
            SleepSessionRecord(
                    startTime = at("2026-07-01T22:00:00Z"),
                    startZoneOffset = ZoneOffset.UTC,
                    endTime = at("2026-07-02T06:00:00Z"),
                    endZoneOffset = ZoneOffset.UTC,
                    metadata = Metadata.manualEntry(),
                    stages =
                            listOf(
                                    SleepSessionRecord.Stage(
                                            at("2026-07-01T22:10:00Z"),
                                            at("2026-07-02T01:00:00Z"),
                                            SleepSessionRecord.STAGE_TYPE_SLEEPING,
                                    ),
                                    SleepSessionRecord.Stage(
                                            at("2026-07-02T01:00:00Z"),
                                            at("2026-07-02T06:00:00Z"),
                                            SleepSessionRecord.STAGE_TYPE_SLEEPING,
                                    ),
                            ),
            )

    private fun session(start: Instant, end: Instant) =
            SleepSessionRecord(
                    startTime = start,
                    startZoneOffset = ZoneOffset.UTC,
                    endTime = end,
                    endZoneOffset = ZoneOffset.UTC,
                    metadata = Metadata.manualEntry(),
            )

    private fun dateFrom(point: Map<*, *>): Instant =
            Instant.ofEpochMilli(point["date_from"] as Long)

    private fun at(text: String): Instant = Instant.parse(text)
}

/**
 * Answers sleep session reads as Health Connect does on a device: a session matches when it
 * starts in the range (upstream verified this on Android 17). FakeHealthConnectClient instead
 * returns only the sessions that lie wholly inside the range.
 */
private class StartMatchingSleepClient(private val fake: FakeHealthConnectClient) :
        HealthConnectClient by fake {
    override suspend fun <T : Record> readRecords(request: ReadRecordsRequest<T>): ReadRecordsResponse<T> {
        if (request.recordType != SleepSessionRecord::class) return fake.readRecords(request)
        val range = request.timeRangeFilter
        val from = checkNotNull(range.startTime)
        val to = checkNotNull(range.endTime)
        val all =
                fake.readRecords(
                                ReadRecordsRequest(
                                        SleepSessionRecord::class,
                                        TimeRangeFilter.between(Instant.EPOCH, Instant.parse("2100-01-01T00:00:00Z")),
                                )
                        )
                        .records
        @Suppress("UNCHECKED_CAST")
        return ReadRecordsResponse(
                all.filter { !it.startTime.isBefore(from) && it.startTime.isBefore(to) } as List<T>,
                null,
        )
    }
}

private class CapturingResult : Result {
    val successes = mutableListOf<Any?>()

    override fun success(result: Any?) {
        successes += result
    }

    override fun error(errorCode: String, errorMessage: String?, errorDetails: Any?) {
        throw AssertionError("unexpected error $errorCode: $errorMessage")
    }

    override fun notImplemented() {
        throw AssertionError("unexpected notImplemented")
    }
}
