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

object VisionClient {

    suspend fun generateDanmaku(
        api: ApiConfig,
        preset: PersonaPreset,
        contextBrief: String,
        recentTimeline: List<DanmakuEntry>,
        imageJpeg: ByteArray?,
        userReply: String? = null
    ): String? = withContext(Dispatchers.IO) {
        if (api.apiKey.isBlank() || api.baseUrl.isBlank() || api.model.isBlank()) {
            return@withContext null
        }
        runCatching {
            val endpoint = api.baseUrl.trimEnd('/') + "/chat/completions"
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
                .put("max_tokens", 90)
                .put("temperature", 0.85)
                .toString()

            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 12000
                readTimeout = 20000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Authorization", "Bearer ${api.apiKey.trim()}")
            }
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val respText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            conn.disconnect()
            if (code !in 200..299) return@runCatching null

            val json = JSONObject(respText)
            val text = json.optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content", "")
                ?.trim()
            if (text.isNullOrBlank()) null else text.replace("\n", " ").take(60)
        }.getOrNull()
    }
}
