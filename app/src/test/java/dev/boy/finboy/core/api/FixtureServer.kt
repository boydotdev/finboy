package dev.boy.finboy.core.api

import java.io.Closeable
import java.util.concurrent.TimeUnit
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest

/** All integration-style JVM network tests are confined to this in-process loopback server. */
class FixtureServer : Closeable {
    val server = MockWebServer().apply { start() }
    val url: String get() = server.url("/").toString().trimEnd('/')
    fun enqueueFixture(name: String, status: Int = 200) = enqueue(fixture(name), status)
    fun enqueue(body: String = "", status: Int = 200) { server.enqueue(MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)) }
    fun request(): RecordedRequest = requireNotNull(server.takeRequest(3, TimeUnit.SECONDS)) { "Expected fixture request" }
    override fun close() { server.shutdown() }
    companion object {
        fun fixture(name: String): String = requireNotNull(FixtureServer::class.java.getResource("/fixtures/$name")).readText()
    }
}
