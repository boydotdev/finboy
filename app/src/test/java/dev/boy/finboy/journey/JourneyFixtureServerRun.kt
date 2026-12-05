package dev.boy.finboy.journey

import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 *     FINBOY_JOURNEY_SERVER=1 ./gradlew testDebugUnitTest --tests 'dev.boy.finboy.journey.JourneyFixtureServerRun' --rerun
 *
 * In a debug build, use primary http://10.0.2.2:8787, leave the direct URL blank, and sign in
 * with username `journey` and password `journey`. The host listener binds only to 127.0.0.1.
 * FINBOY_JOURNEY_PORT and FINBOY_JOURNEY_MINUTES override the defaults of 8787 and 45.
 * Tail FINBOY_JOURNEY_LEDGER (default /tmp/finboy-journey-ledger.txt) for readiness and writes.
 * Each launch appends a ready marker and starts with a fresh library.
 */
class JourneyFixtureServerRun {
    @Test fun runServer() {
        assumeTrue(setting("SERVER") == "1")
        val port = setting("PORT")?.toInt() ?: 8787
        val minutes = setting("MINUTES")?.toLong() ?: 45L
        require(port in 1..65535 && minutes > 0)
        val file = File(setting("LEDGER") ?: "/tmp/finboy-journey-ledger.txt")
        FileOutputStream(file, true).bufferedWriter().use { ledger ->
            JourneyFixtureServer(port, ledger).use {
                val ready = "JOURNEY SERVER READY on 127.0.0.1:$port"
                synchronized(it) {
                    ledger.appendLine(ready)
                    ledger.flush()
                }
                println(ready)
                TimeUnit.MINUTES.sleep(minutes)
            }
        }
    }

    private fun setting(name: String): String? {
        val key = "FINBOY_JOURNEY_$name"
        return System.getenv(key) ?: System.getProperty(key)
    }
}
