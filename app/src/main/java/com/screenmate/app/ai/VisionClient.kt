package com.screenmate.app.ai

import android.util.Base64
import com.screenmate.app.data.ApiConfig
import com.screenmate.app.data.DanmakuEntry
import com.screenmate.app.data.PersonaPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class DanmakuResult(
    val text: String?,
    val error: String? = null
)

object VisionClient {

    suspend fun fetchModels(baseUrl: String, apiKey: String): Result<List<String>> = withContext(Dispatchers.IO) {
        val cleanBase = baseUrl.trim().trimEnd('/')
        val cleanKey = apiKey.trim()
        if (cleanBase.isBlank() || cleanKey.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("请先填写 Base URL 和 API Key"))
        }
        runCatching {
            val endpoint = "$cleanBase/models"
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12000
                readTimeout = 20000
                setRequestProperty("Authorization", "Bearer $cleanKey")
                setRequestProperty("Accept", "application/json")
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val respText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            conn.disconnect()
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code: ${respText.take(120)}")
            }
            val json = JSONObject(respText)
            val data = json.optJSONArray("data") ?: JSONArray()
            val models = mutableListOf<String>()
            for (i in 0 until data.length()) {
                val id = data.optJSONObject(i)?.optString("id", "")?.trim().orEmpty()
                if (id.isNotBlank()) models.add(id)
            }
            models.distinct().sorted()
        }
    }

    suspend fun generateDanmakuDetailed(
        api: ApiConfig,
        preset: PersonaPreset,
        contextBrief: String,
        recentTimeline: List<DanmakuEntry>,
        imageJpeg: ByteArray?,
        userReply: String? = null
    ): DanmakuResult = withContext(Dispatchers.IO) {
        if (api.apiKey.isBlank() || api.baseUrl.isBlank() || api.model.isBlank()) {
            return@withContext DanmakuResult(null, "not_configured")
        }
        try {
            val endpoint = api.baseUrl.trim().trimEnd('/') + "/chat/completions"
            val systemText = buildString {
                append(preset.personaPrompt.trim())
                append("\n\n【输出要求】")
                append("\n- 你正在以弹幕形式陪伴玩家看屏幕。")
                append("\n- 保持自然简短，每次只输出一句 6~28 个字的纯中文口语吐槽或回应，不加引号、不加动作括号。")
                if (contextBrief.isNotBlank()) {
                    append("\n\n【当前聊天前情摘要】\n")
                    append(contextBrief.trim())
                }
            }

            val messages = JSONArray().put(
                JSONObject().put("role", "system").put("content", systemText)
            )

            if (recentTimeline.isNotEmpty()) {
                val historyText = recentTimeline.takeLast(8).joinToString("\n") { entry ->
                    val speaker = if (entry.role == "user") "玩家" else "你"
                    "$speaker: ${entry.text}"
                }
                messages.put(
                    JSONObject()
                        .put("role", "assistant")
                        .put("content", "近期弹幕互动：\n$historyText")
                )
            }

            val contentArray = JSONArray()
            val prompt = if (!userReply.isNullOrBlank()) {
                "玩家刚刚回复了你的弹幕：「$userReply」。结合当前屏幕画面，简短接一句。"
            } else {
                "看看当前屏幕画面，用一句简短弹幕吐槽或点评最有趣/值得注意的地方。"
            }
            contentArray.put(JSONObject().put("type", "text").put("text", prompt))

            if (imageJpeg != null && imageJpeg.isNotEmpty()) {
                val b64 = Base64.encodeToString(imageJpeg, Base64.NO_WRAP)
                contentArray.put(
                    JSONObject()
                        .put("type", "image_url")
                        .put(
                            "image_url",
                            JSONObject().put("url", "data:image/jpeg;base64,$b64")
                        )
                )
            }

            messages.put(JSONObject().put("role", "user").put("content", contentArray))

            val payload = JSONObject()
                .put("model", api.model.trim())
                .put("messages", messages)
                .put("max_tokens", 120)
                .put("temperature", 0.85)
                .toString()

            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15000
                readTimeout = 35000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Authorization", "Bearer ${api.apiKey.trim()}")
            }
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val respText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            conn.disconnect()
            if (code !in 200..299) {
                return@withContext DanmakuResult(null, "HTTP $code")
            }

            val json = JSONObject(respText)
            val choice = json.optJSONArray("choices")?.optJSONObject(0)
            val msgObj = choice?.optJSONObject("message")
            val contentVal = msgObj?.opt("content")
            val rawText = when (contentVal) {
                is String -> contentVal
                is JSONArray -> {
                    val sb = StringBuilder()
                    for (i in 0 until contentVal.length()) {
                        val part = contentVal.optJSONObject(i)
                        if (part != null) {
                            sb.append(part.optString("text", ""))
                        }
                    }
                    sb.toString()
                }
                else -> ""
            }.trim()
            if (rawText.isBlank()) {
                DanmakuResult(null, "模型返回为空")
            } else {
                DanmakuResult(rawText.replace("\n", " ").take(60), null)
            }
        } catch (e: Exception) {
            DanmakuResult(null, e.message ?: "请求超时或网络异常")
        }
    }

    suspend fun generateDanmaku(
        api: ApiConfig,
        preset: PersonaPreset,
        contextBrief: String,
        recentTimeline: List<DanmakuEntry>,
        imageJpeg: ByteArray?,
        userReply: String? = null
    ): String? {
        return generateDanmakuDetailed(
            api = api,
            preset = preset,
            contextBrief = contextBrief,
            recentTimeline = recentTimeline,
            imageJpeg = imageJpeg,
            userReply = userReply
        ).text
    }
}
