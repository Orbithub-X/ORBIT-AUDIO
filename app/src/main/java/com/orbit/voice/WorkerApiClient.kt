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
                val bodyText = response.body?.string().orEmpty()
                val parsed = parseErrorBody(bodyText)
                val retryAfter = parsed.retryAfterSeconds
                    ?: response.header("Retry-After")?.toIntOrNull()
                val message = errorMessage(response.code, parsed.code, retryAfter)
                throw TtsRequestException(response.code, message, parsed.code, retryAfter)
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
        message: String,
        val errorCode: String? = null,
        val retryAfterSeconds: Int? = null
    ) : IllegalStateException(message)

    internal data class ParsedError(val code: String?, val retryAfterSeconds: Int?)

    internal fun parseErrorBody(bodyText: String): ParsedError {
        if (bodyText.isBlank()) return ParsedError(null, null)
        return runCatching {
            val json = JSONObject(bodyText)
            ParsedError(
                code = json.optString("code").takeIf { it.isNotBlank() },
                retryAfterSeconds = json.optInt("retryAfterSeconds", 0).takeIf { it > 0 }
            )
        }.getOrDefault(ParsedError(null, null))
    }

    internal fun errorMessage(statusCode: Int, errorCode: String?, retryAfterSeconds: Int?): String =
        when (errorCode) {
            "AUTH_FAILED" -> "访问密码错误或已失效"
            "INVALID_REQUEST" -> "请求内容无效，请检查文章后重试"
            "TEXT_TOO_LONG" -> "本段文本过长，请减小每段字符数"
            "RATE_LIMITED" -> if (retryAfterSeconds != null) {
                "语音服务正在限流，建议等待 $retryAfterSeconds 秒后重试"
            } else {
                "语音服务正在限流，请稍后重试"
            }
            "UPSTREAM_TIMEOUT" -> "语音服务响应超时，请重试"
            "UPSTREAM_UNAVAILABLE" -> "语音服务暂时异常，请稍后重试"
            "MODEL_UNAVAILABLE" -> "语音模型暂时不可用，请稍后重试"
            "CONTENT_REJECTED" -> "这段内容被语音服务拒绝，请修改后重试"
            "SERVICE_NOT_CONFIGURED" -> "语音服务尚未配置完成"
            else -> when (statusCode) {
                401, 403 -> "访问密码错误或已失效"
                408 -> "语音服务响应超时，请重试"
                413 -> "本段文本过长，请减小每段字符数"
                429 -> "语音服务正在限流，请稍后重试"
                in 500..599 -> "语音服务暂时异常，请稍后重试"
                else -> "语音生成请求失败（HTTP $statusCode）"
            }
        }

    fun normalizeBase(value: String): String {
        val clean = value.trim().trimEnd('/')
        require(clean.startsWith("https://")) { "服务端地址必须使用 HTTPS" }
        return clean
    }

}
