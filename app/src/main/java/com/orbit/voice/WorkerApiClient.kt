package com.orbit.voice

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Network access to the Orbit Audio Worker. Request paths, JSON fields,
 * password header, error messages and MP3 validation are unchanged from the
 * original MainActivity implementation.
 */
internal object WorkerApiClient {
    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .callTimeout(210, TimeUnit.SECONDS)
        .build()

    fun authenticate(base: String, password: String): AuthResult {
        val url = normalizeBase(base) + "/api/auth"
        val body = JSONObject().put("password", password).toString()
            .toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = Request.Builder().url(url).post(body).build()
        http.newCall(request).execute().use { response ->
            return classifyAuthStatus(response.code)
        }
    }

    /**
     * Keeps the existing Worker request path, JSON body, and password header.
     * The response type and MPEG frame signature are checked before any .mp3 file is written.
     */
    fun requestTts(base: String, password: String, text: String): ByteArray {
        val body = JSONObject().put("text", text).toString()
            .toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = Request.Builder().url(normalizeBase(base) + "/api/tts")
            .header("x-app-access-password", password).post(body).build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                response.body?.string()
                val message = when (response.code) {
                    401, 403 -> "访问密码错误或已失效"
                    408 -> "语音服务响应超时，请重试"
                    413 -> "本段文本过长，请减小每段字符数"
                    429 -> "语音服务正在限流，请稍后重试"
                    in 500..599 -> "语音服务暂时异常，请稍后重试"
                    else -> "语音生成请求失败（HTTP ${response.code}）"
                }
                throw TtsRequestException(response.code, message)
            }
            val contentType = response.header("Content-Type").orEmpty().lowercase()
            if (contentType.contains("json") || contentType.startsWith("text/")) {
                throw IllegalStateException("服务端返回了非音频内容（$contentType）")
            }
            val bytes = response.body?.bytes() ?: throw IllegalStateException("服务端返回空音频")
            if (!AudioFileStore.isValidMp3(bytes)) {
                throw IllegalStateException("服务端响应未通过 MP3 数据校验")
            }
            return bytes
        }
    }

    class TtsRequestException(
        val statusCode: Int,
        message: String
    ) : IllegalStateException(message)

    fun normalizeBase(value: String): String {
        val clean = value.trim().trimEnd('/')
        require(clean.startsWith("https://")) { "服务端地址必须使用 HTTPS" }
        return clean
    }

}
