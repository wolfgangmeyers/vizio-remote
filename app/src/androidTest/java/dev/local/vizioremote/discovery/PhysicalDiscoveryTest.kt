package dev.local.vizioremote.discovery

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in hardware proof: requires a real TV on the local network, not an emulator. */
@RunWith(AndroidJUnit4::class)
class PhysicalDiscoveryTest {
    @Test fun expectedTvOnPhysicalLan() = runBlocking {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("physicalDiscovery") == "true")
        val args = InstrumentationRegistry.getArguments()
        val expectedHost = requireNotNull(args.getString("expectedTvHost")) { "Pass -e expectedTvHost <TV LAN IP>" }
        val expectedName = args.getString("expectedTvName")
        val started = SystemClock.elapsedRealtime()
        val results = AndroidTvDiscovery(InstrumentationRegistry.getInstrumentation().targetContext).discover()
        val elapsed = SystemClock.elapsedRealtime() - started
        android.util.Log.i("PhysicalDiscoveryTest", "${elapsed}ms: $results")
        assertTrue("Scan took ${elapsed}ms", elapsed < 10_000)
        assertTrue("Candidates: $results", results.any { it.host == expectedHost && it.port == 7345 && (expectedName == null || it.name == expectedName) })
    }
}
