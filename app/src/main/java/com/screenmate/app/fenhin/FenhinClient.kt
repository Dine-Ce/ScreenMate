package com.screenmate.app.fenhin

import com.screenmate.app.data.AppStore
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

object FenhinClient {

    @Volatile var roomCode: String = ""
    @Volatile var mode: Int = 0
    @Volatile var thrustLevel: Int = 0
    @Volatile var vibrateLevel: Int = 0
    @Volatile var suckLevel: Int = 0
    @Volatile var heaterOn: Boolean = false

    private fun effectiveRoom(overrideRoom: String = ""): String {
        return overrideRoom.trim().ifBlank { roomCode.ifBlank { AppStore.settings.value.fenhinRoomCode.trim() } }
    }

    fun statusJson(): JSONObject {
        val s = AppStore.settings.value
        val bridgeUrl = s.fenhinBridgeUrl.trim()
        return JSONObject()
            .put("ok", true)
            .put("bridge_configured", bridgeUrl.isNotBlank())
            .put("bridge_url", bridgeUrl)
            .put("room_code", effectiveRoom())
            .put("mode", mode)
            .put("thrust_level", thrustLevel)
            .put("vibrate_level", vibrateLevel)
            .put("suck_level", suckLevel)
            .put("heater_on", heaterOn)
    }

    private fun postToBridge(payload: JSONObject): JSONObject? {
        val urlStr = AppStore.settings.value.fenhinBridgeUrl.trim()
        if (urlStr.isBlank()) return null
        return runCatching {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8000
                readTimeout = 8000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }
            OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use { it.write(payload.toString()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() } ?: ""
            JSONObject()
                .put("http_code", code)
                .put("ok", code in 200..299)
                .put("response", text.take(500))
        }.getOrElse { err ->
            JSONObject()
                .put("ok", false)
                .put("error", "bridge_request_failed")
                .put("detail", err.message ?: err.javaClass.simpleName)
        }
    }

    fun control(
        room: String = "",
        newMode: Int? = null,
        thrust: Int? = null,
        vibrate: Int? = null,
        suck: Int? = null,
        heater: Boolean? = null
    ): JSONObject {
        if (room.isNotBlank()) roomCode = room.trim()
        if (newMode != null) mode = newMode.coerceIn(0, 10)
        if (thrust != null) thrustLevel = thrust.coerceIn(0, 10)
        if (vibrate != null) vibrateLevel = vibrate.coerceIn(0, 10)
        if (suck != null) suckLevel = suck.coerceIn(0, 10)
        if (heater != null) heaterOn = heater

        val out = statusJson()
        val payload = JSONObject()
            .put("action", "control")
            .put("room_code", effectiveRoom(room))
            .put("mode", mode)
            .put("thrust_level", thrustLevel)
            .put("vibrate_level", vibrateLevel)
            .put("suck_level", suckLevel)
            .put("heater_on", heaterOn)

        val bridgeRes = postToBridge(payload)
        if (bridgeRes != null) {
            out.put("bridge", bridgeRes)
            if (!bridgeRes.optBoolean("ok", false)) {
                out.put("ok", false)
            }
        } else {
            out.put("hint", "已更新本地状态；如需直连设备，请在 ScreenMate「设置 → 分欣三代」填写桥接服务 URL")
        }
        AppStore.updateRuntime {
            it.copy(fenhinStatus = "模式$mode · 伸缩$thrustLevel 震动$vibrateLevel 吮吸$suckLevel")
        }
        return out
    }

    fun stop(): JSONObject {
        mode = 0
        thrustLevel = 0
        vibrateLevel = 0
        suckLevel = 0
        heaterOn = false
        val out = statusJson()
        val payload = JSONObject()
            .put("action", "stop")
            .put("room_code", effectiveRoom())
        val bridgeRes = postToBridge(payload)
        if (bridgeRes != null) out.put("bridge", bridgeRes)
        AppStore.updateRuntime { it.copy(fenhinStatus = "已停止") }
        return out
    }
}
