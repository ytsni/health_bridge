package cachet.plugins.health

import android.app.Activity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class HealthPermissionLauncherRegistrationTest {
    @Test
    fun nonComponentActivity_getsNoLauncherInsteadOfClassCastException() {
        var registerCalls = 0

        val launcher =
                registerHealthConnectPermissionLauncher(Activity()) {
                    registerCalls += 1
                    NoopPermissionLauncher()
                }

        assertNull(launcher)
        assertEquals(0, registerCalls)
    }

    @Test
    fun missingActivity_getsNoLauncher() {
        assertNull(registerHealthConnectPermissionLauncher(null) { NoopPermissionLauncher() })
    }

    @Test
    fun startedActivity_getsNoLauncherInsteadOfIllegalStateException() {
        val launcher =
                registerPermissionLauncherOrNull("StartedActivity") {
                    throw IllegalStateException(
                            "LifecycleOwner StartedActivity is attempting to register while " +
                                    "current state is RESUMED. LifecycleOwners must call " +
                                    "register before they are STARTED."
                    )
                }

        assertNull(launcher)
    }

    @Test
    fun registeredLauncher_isReturned() {
        val registered = NoopPermissionLauncher()

        assertSame(registered, registerPermissionLauncherOrNull("CreatedActivity") { registered })
    }

    @Test
    fun withoutLauncher_permissionRequestRepliesFalse() {
        val lifecycle = HealthConnectPermissionRequestLifecycle()
        val result = LauncherTestResult()

        lifecycle.detachPermanently()
        lifecycle.launch(setOf("read-weight"), result)

        assertEquals(listOf<Any?>(false), result.successes)
    }

    @Test
    fun failedReattach_repliesFalseToRequestPendingAcrossConfigurationChange() {
        val lifecycle = HealthConnectPermissionRequestLifecycle()
        val pending = LauncherTestResult()
        lifecycle.attach(NoopPermissionLauncher())
        lifecycle.launch(setOf("read-weight"), pending)
        lifecycle.detachForConfigurationChange()

        // HealthPlugin.onAttachedToActivity detaches permanently when the new activity cannot
        // register a launcher.
        lifecycle.detachPermanently()

        assertEquals(listOf<Any?>(false), pending.successes)
    }
}

private class NoopPermissionLauncher : HealthConnectPermissionLauncher {
    override fun launch(permissions: Set<String>) {}

    override fun unregister() {}
}

private class LauncherTestResult : io.flutter.plugin.common.MethodChannel.Result {
    val successes = mutableListOf<Any?>()

    override fun success(result: Any?) {
        successes += result
    }

    override fun error(errorCode: String, errorMessage: String?, errorDetails: Any?) {
        throw AssertionError("unexpected error $errorCode")
    }

    override fun notImplemented() {
        throw AssertionError("unexpected notImplemented")
    }
}
