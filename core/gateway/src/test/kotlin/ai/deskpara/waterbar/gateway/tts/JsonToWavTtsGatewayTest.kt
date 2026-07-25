package ai.deskpara.waterbar.gateway.tts

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class JsonToWavTtsGatewayTest {
    private lateinit var server: MockWebServer

    @BeforeEach
    fun startServer() {
        server = MockWebServer()
        server.start()
    }

    @AfterEach
    fun stopServer() {
        server.shutdown()
    }

    @Test
    fun requestMatchesFrozenVectorAndAcceptsBothWavMimeTypes() = runBlocking {
        val wav = playableWav()
        server.enqueue(wavResponse(wav, "audio/x-wav; charset=binary"))

        val result = gateway(credential = "separate-token").synthesize(
            TtsRequest("SYNTHETIC_REPLY_NON_USER_V1", "tts-1"),
        )

        assertTrue(result is TtsResult.Success)
        assertArrayEquals(wav, (result as TtsResult.Success).wav)
        val recorded = server.takeRequest()
        assertEquals("POST", recorded.method)
        assertEquals("/api/v1/tts", recorded.path)
        assertEquals("audio/wav", recorded.headers["Accept"])
        assertEquals("application/json", recorded.headers["Content-Type"])
        assertEquals("tts-1", recorded.headers["X-Request-ID"])
        assertEquals("Bearer separate-token", recorded.headers["Authorization"])
        assertArrayEquals(frozenVector().readBytes(), recorded.body.readByteArray())
    }

    @Test
    fun optionalCredentialIsNotInvented() = runBlocking {
        server.enqueue(wavResponse(playableWav()))

        gateway().synthesize(TtsRequest("测试回复。", "tts-no-auth"))

        assertFalse(server.takeRequest().headers.names().contains("Authorization"))
    }

    @Test
    fun responseClassificationIsStrict() = runBlocking {
        val cases = listOf(
            MockResponse().setResponseCode(401) to TtsFailure.UNAUTHORIZED,
            MockResponse().setResponseCode(429) to TtsFailure.RATE_LIMITED,
            MockResponse().setResponseCode(503) to TtsFailure.SERVER_ERROR,
            MockResponse().setResponseCode(418) to TtsFailure.HTTP_STATUS,
            MockResponse().setResponseCode(302).setHeader("Location", "https://other.invalid/a") to
                TtsFailure.CROSS_ORIGIN_REDIRECT,
            MockResponse().setResponseCode(307).setHeader("Location", "/other") to TtsFailure.REDIRECT_REJECTED,
            MockResponse().setResponseCode(200).setHeader("Content-Type", "application/octet-stream")
                .setBody(Buffer().write(playableWav())) to TtsFailure.WRONG_MIME,
            wavResponse(byteArrayOf(), "audio/wav") to TtsFailure.EMPTY_WAV,
            wavResponse("RIFF invalid WAVE".encodeToByteArray()) to TtsFailure.INVALID_WAV,
        )
        cases.forEach { (response, failure) ->
            server.enqueue(response)
            assertEquals(TtsResult.Failure(failure), gateway().synthesize(TtsRequest("测试。", "case-$failure")))
        }
        assertEquals(cases.size, server.requestCount)
    }

    @Test
    fun debugLoggerReceivesTextErrorBodyAndTypedFailureWithoutBinaryWav() = runBlocking {
        val logs = mutableListOf<String>()
        val errorBody = """{"error":"voice unavailable"}"""
        server.enqueue(
            MockResponse().setResponseCode(503)
                .setHeader("Content-Type", "application/json")
                .setBody(errorBody),
        )

        val result = gateway(debugLog = logs::add).synthesize(TtsRequest("测试。", "tts-debug"))

        assertEquals(TtsResult.Failure(TtsFailure.SERVER_ERROR), result)
        assertTrue(logs.any { it.contains("tts_request effect_id=tts-debug input=测试。") })
        assertTrue(logs.any { it.contains("tts_http effect_id=tts-debug status=503") })
        assertTrue(logs.any { it.contains("tts_response_body effect_id=tts-debug body=$errorBody") })
        assertTrue(logs.any { it.contains("tts_result effect_id=tts-debug failure=SERVER_ERROR") })

        logs.clear()
        server.enqueue(wavResponse(playableWav()))
        assertTrue(gateway(debugLog = logs::add).synthesize(TtsRequest("测试。", "tts-binary")) is TtsResult.Success)
        assertTrue(logs.any { it.contains("tts_response_body effect_id=tts-binary omitted=binary") })
        assertTrue(logs.none { it.contains("RIFF") })
    }

    @Test
    fun timeoutCancellationAndResponseLimitAreBounded() = runBlocking {
        server.enqueue(wavResponse(playableWav()).setBodyDelay(2, TimeUnit.SECONDS))
        assertEquals(
            TtsResult.Failure(TtsFailure.TIMEOUT),
            gateway(timeoutMs = 100).synthesize(TtsRequest("测试。", "timeout")),
        )

        server.enqueue(
            MockResponse().setHeader("Content-Type", "audio/wav")
                .setBody(Buffer().write(ByteArray(MAX_TTS_RESPONSE_BYTES.toInt() + 1))),
        )
        assertEquals(
            TtsResult.Failure(TtsFailure.RESPONSE_TOO_LARGE),
            gateway().synthesize(TtsRequest("测试。", "oversize")),
        )

        server.enqueue(wavResponse(playableWav()).setBodyDelay(2, TimeUnit.SECONDS))
        val pending = async { gateway().synthesize(TtsRequest("测试。", "cancel")) }
        delay(50)
        pending.cancelAndJoin()
        assertTrue(pending.isCancelled)
        assertEquals(3, server.requestCount)
    }

    @Test
    fun configuredOperationBudgetOverridesShorterBaseSocketTimeout() = runBlocking {
        server.enqueue(wavResponse(playableWav()).setBodyDelay(150, TimeUnit.MILLISECONDS))
        val shortSocketClient = OkHttpClient.Builder().readTimeout(50, TimeUnit.MILLISECONDS).build()

        val result = gateway(timeoutMs = 500, baseClient = shortSocketClient)
            .synthesize(TtsRequest("测试。", "socket-budget"))

        assertTrue(result is TtsResult.Success, result.toString())
    }

    @Test
    fun configurationAndInputRejectAmbiguousValuesBeforeNetwork() = runBlocking {
        listOf(
            "http://deskpara.invalid/tts",
            "https://user@deskpara.invalid/tts",
            "https://deskpara.invalid/tts?key=value",
            "https://deskpara.invalid/tts/",
            "https://DESKPARA.invalid/tts",
            "https://deskpara.invalid:443/tts",
            "https://deskpara.invalid/tts/%2e%2e/secret",
        ).forEach { value -> assertThrows(IllegalArgumentException::class.java) { TtsGatewayConfig.create(value) } }
        TtsGatewayConfig.create(credential = "provider token:quoted\"")
        assertIllegalArgument { gateway().synthesize(TtsRequest("\n", "invalid")) }
        assertIllegalArgument { gateway().synthesize(TtsRequest("测试。", "bad id")) }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun serviceTwentyFourKilohertzMonoPcmIsPlayable() {
        assertTrue(WavValidation.isPlayable(playableWav(sampleRate = 24_000)))
    }

    private fun gateway(
        credential: String? = null,
        timeoutMs: Long = 5_000,
        baseClient: OkHttpClient = OkHttpClient(),
        debugLog: (String) -> Unit = {},
    ): TtsGateway = JsonToWavTtsGateway(
        baseClient,
        TtsGatewayConfig.create(
            url = server.url("/api/v1/tts").toString(),
            credential = credential,
            allowLoopbackForTests = true,
            timeoutMs = timeoutMs,
        ),
        debugLog,
    )

    private fun wavResponse(bytes: ByteArray, mime: String = "audio/wav"): MockResponse =
        MockResponse().setResponseCode(200).setHeader("Content-Type", mime).setBody(Buffer().write(bytes))

    private fun frozenVector(): File = generateSequence(File(checkNotNull(System.getProperty("user.dir")))) { it.parentFile }
        .first { it.resolve("docs/protocols/services-v1.md").isFile }
        .resolve("docs/protocols/service-v1/fixtures/requests/tts-request.json")
}

internal fun playableWav(sampleCount: Int = 16, sampleRate: Int = 16_000): ByteArray {
    val dataSize = sampleCount * 2
    return ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".encodeToByteArray())
        putInt(36 + dataSize)
        put("WAVEfmt ".encodeToByteArray())
        putInt(16)
        putShort(1.toShort())
        putShort(1.toShort())
        putInt(sampleRate)
        putInt(sampleRate * 2)
        putShort(2.toShort())
        putShort(16.toShort())
        put("data".encodeToByteArray())
        putInt(dataSize)
        repeat(sampleCount) { putShort(0.toShort()) }
    }.array()
}

private suspend fun assertIllegalArgument(block: suspend () -> Unit) {
    try {
        block()
        throw AssertionError("expected IllegalArgumentException")
    } catch (_: IllegalArgumentException) {
        // Expected.
    }
}
