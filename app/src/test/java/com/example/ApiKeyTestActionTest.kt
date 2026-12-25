package com.example

import com.example.data.AiApiClient
import com.example.model.AiProvider
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.SocketTimeoutException
import java.net.UnknownHostException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ApiKeyTestActionTest {

    private fun clientWithInterceptor(interceptor: Interceptor): AiApiClient {
        val okHttp = OkHttpClient.Builder()
            .addInterceptor(interceptor)
            .build()
        return AiApiClient(client = okHttp)
    }

    private fun jsonResponse(chain: Interceptor.Chain, code: Int, body: String): Response {
        return Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code in 200..299) "OK" else "Error")
            .body(body.toResponseBody("application/json; charset=utf-8".toMediaType()))
            .build()
    }

    @Test
    fun testApiKey_validGeminiKey_returnsProviderModelLatencyAndShortPrompt() = runBlocking {
        val dummyKey = "AIza" + "ValidTestKey1234567890"
        var capturedBody = ""
        var capturedHeaderKey = ""
        var capturedUrl = ""

        val apiClient = clientWithInterceptor { chain ->
            val req = chain.request()
            capturedUrl = req.url.toString()
            capturedHeaderKey = req.header("x-goog-api-key").orEmpty()
            val buffer = Buffer()
            req.body?.writeTo(buffer)
            capturedBody = buffer.readUtf8()
            jsonResponse(
                chain,
                200,
                """{"candidates":[{"content":{"parts":[{"text":"OK"}]}}]}"""
            )
        }

        val result = apiClient.testApiKey(
            rawApiKey = dummyKey,
            provider = AiProvider.GOOGLE_GEMINI,
            modelId = "gemini-2.5-flash"
        )

        assertTrue(result.isSuccess)
        val data = result.getOrThrow()
        assertEquals(AiProvider.GOOGLE_GEMINI, data.provider)
        assertEquals("gemini-2.5-flash", data.modelId)
        assertTrue(data.latencyMs >= 1L)
        assertEquals(dummyKey, capturedHeaderKey)
        assertTrue(capturedUrl.contains("gemini-2.5-flash:generateContent"))
        assertTrue(capturedBody.contains("OK"))
        assertFalse(capturedBody.contains("WhatsApp"))
        assertEquals(20_000L, AiApiClient.KEY_TEST_TIMEOUT_MS)
    }

    @Test
    fun testApiKey_http401And403_returnClearMessageAndNeverLeakKey() = runBlocking {
        val secretKey = "sk-proj-" + "SuperSecretKey999999"

        for (code in listOf(401, 403)) {
            val apiClient = clientWithInterceptor { chain ->
                jsonResponse(
                    chain,
                    code,
                    """{"error":{"message":"Incorrect API key provided: $secretKey"}}"""
                )
            }

            val result = apiClient.testApiKey(
                rawApiKey = secretKey,
                provider = AiProvider.OPENAI,
                modelId = "gpt-4o-mini"
            )

            assertTrue(result.isFailure)
            val msg = result.exceptionOrNull()?.message.orEmpty()
            assertTrue("Expected auth error for $code, got: $msg", msg.contains("salah atau tidak diizinkan"))
            assertFalse("Message must never leak API key", msg.contains(secretKey))
            assertFalse("Message must never leak key fragment", msg.contains("SuperSecretKey"))
        }
    }

    @Test
    fun testApiKey_http404_429_5xx_returnExpectedIndonesianMessages() = runBlocking {
        val dummyKey = "gsk_" + "DemoKey1234567890"
        val cases = listOf(
            404 to "Model tidak ditemukan",
            429 to "kuota habis",
            500 to "Gangguan di penyedia",
            503 to "Gangguan di penyedia"
        )

        for ((code, expectedSnippet) in cases) {
            val apiClient = clientWithInterceptor { chain ->
                jsonResponse(chain, code, """{"error":{"message":"raw detail"}}""")
            }

            val result = apiClient.testApiKey(
                rawApiKey = dummyKey,
                provider = AiProvider.GROQ,
                modelId = "llama-3.1-8b-instant"
            )

            assertTrue(result.isFailure)
            val msg = result.exceptionOrNull()?.message.orEmpty()
            assertTrue("Expected '$expectedSnippet' for HTTP $code, got: $msg", msg.contains(expectedSnippet))
        }
    }

    @Test
    fun testApiKey_timeoutAndNoInternet_returnCheckInternetMessage() = runBlocking {
        val dummyKey = "xai-" + "DemoKey1234567890"

        val timeoutClient = clientWithInterceptor {
            throw SocketTimeoutException("Read timed out")
        }
        val timeoutResult = timeoutClient.testApiKey(
            rawApiKey = dummyKey,
            provider = AiProvider.XAI_GROK,
            modelId = "grok-3-mini"
        )
        assertTrue(timeoutResult.isFailure)
        assertTrue(timeoutResult.exceptionOrNull()?.message.orEmpty().contains("internet"))

        val offlineClient = clientWithInterceptor {
            throw UnknownHostException("Unable to resolve host")
        }
        val offlineResult = offlineClient.testApiKey(
            rawApiKey = dummyKey,
            provider = AiProvider.XAI_GROK,
            modelId = "grok-3-mini"
        )
        assertTrue(offlineResult.isFailure)
        assertTrue(offlineResult.exceptionOrNull()?.message.orEmpty().contains("internet"))
    }

    @Test
    fun sanitizeMessage_redactsApiKey() {
        val key = "sk-ant-" + "SecretAnthropicKey123"
        val sanitized = AiApiClient.sanitizeMessage("Error with $key rejected", key)
        assertFalse(sanitized.contains(key))
        assertTrue(sanitized.contains("[REDACTED]"))
    }
}
