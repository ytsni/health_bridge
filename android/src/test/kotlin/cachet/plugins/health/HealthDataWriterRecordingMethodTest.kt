package cachet.plugins.health

import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.testing.FakeHealthConnectClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Dart's RecordingMethod.toInt() sends 0 unknown, 1 active, 2 automatic, 3 manual, which are also
 * Health Connect's Metadata.RECORDING_METHOD_* values. The writer used to read 1 as manual and 3 as
 * active (upstream commit 00fca36).
 */
class HealthDataWriterRecordingMethodTest {
    private val writer = HealthDataWriter(FakeHealthConnectClient(), CoroutineScope(Dispatchers.Unconfined))

    @Test
    fun dartRecordingMethods_mapToTheSameHealthConnectRecordingMethods() {
        val dartToHealthConnect =
                mapOf(
                        0 to Metadata.RECORDING_METHOD_UNKNOWN,
                        1 to Metadata.RECORDING_METHOD_ACTIVELY_RECORDED,
                        2 to Metadata.RECORDING_METHOD_AUTOMATICALLY_RECORDED,
                        3 to Metadata.RECORDING_METHOD_MANUAL_ENTRY,
                )

        for ((dart, healthConnect) in dartToHealthConnect) {
            assertEquals("Dart $dart", healthConnect, writer.buildMetadata(dart).recordingMethod)
            assertEquals(
                    "Dart $dart with client identity",
                    healthConnect,
                    writer.buildMetadata(dart, clientRecordId = "weight-1", clientRecordVersion = 1L)
                            .recordingMethod,
            )
        }
    }
}
