package io.github.ankur17nith.fling

import android.Manifest.permission.ACCESS_NETWORK_STATE
import android.app.job.JobScheduler
import android.content.pm.PackageManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 34])
class PairedStartTest {

    private val app = RuntimeEnvironment.getApplication()

    @Test fun startsWhenPaired() {
        Laptop.save(app, Laptop("fedora", listOf("192.168.1.5"), 47823, "ab12", "a".repeat(64), "b".repeat(64)))
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertEquals("Looking for fedora", activity.findViewById<android.widget.TextView>(R.id.status).text.toString())

        val job = app.getSystemService(JobScheduler::class.java).allPendingJobs.single()
        // Android 14 and newer throw without this permission. The simulated
        // Android used here does not, so check the manifest instead.
        if (job.networkType != android.app.job.JobInfo.NETWORK_TYPE_NONE) {
            val asked = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
            assertNotNull(asked.requestedPermissions)
            assertTrue(ACCESS_NETWORK_STATE in asked.requestedPermissions!!)
        }
    }
}
