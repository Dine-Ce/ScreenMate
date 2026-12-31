package com.screenmate.app.music

import android.graphics.Bitmap
import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

data class NeteaseAccount(
    val loggedIn: Boolean = false,
    val userId: Long = 0L,
    val nickname: String = "",
    val cookie: String = ""
)

data class QrLoginSession(
    val unikey: String,
    val qrUrl: String
)

data class SongTrack(
    val songId: Long,
    val name: String,
    val artists: String,
    val album: String = "",
    val durationMs: Long = 0L
)

data class LyricLine(
    val timeMs: Long,
    val text: String
)

object NeteaseMusicClient {
    private val EAPI_KEY = "e82ckenh8dichen8".toByteArray(Charsets.UTF_8)
    private const val USER_AGENT =
        "NeteaseMusic/9.1.65.240927161425(9001065);Dalvik/2.1.0 (Linux; U; Android 14; Pixel 8)"

    private fun md5Hex(input: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun aesEcbEncryptHex(plain: String): String {
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(EAPI_KEY, "AES"))
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return encrypted.joinToString("") { "%02X".format(it) }
    }

    private fun mergeCookie(base: String, setCookies: List<String>?): String {
        val map = LinkedHashMap<String, String>()
        base.split(";").forEach { part ->
            val idx = part.indexOf('=')
            if (idx > 0) {
                val k = part.substring(0, idx).trim()
                val v = part.substring(idx + 1).trim()
                if (k.isNotEmpty()) map[k] = v
            }
        }
        setCookies?.forEach { raw ->
            val first = raw.substringBefore(";")
            val idx = first.indexOf('=')
            if (idx > 0) {
                val k = first.substring(0, idx).trim()
                val v = first.substring(idx + 1).trim()
                if (k.isNotEmpty()) map[k] = v
            }
        }
        if (!map.containsKey("os")) map["os"] = "android"
        if (!map.containsKey("appver")) map["appver"] = "9.1.65"
        if (!map.containsKey("channel")) map["channel"] = "xiaomi"
        return map.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    private fun eapiPost(
        apiPath: String,
        payload: JSONObject,
        cookie: String = ""
    ): Pair<JSONObject, String> {
        val text = payload.toString()
        val digest = md5Hex("nobody${apiPath}use${text}md5forencrypt")
        val raw = "$apiPath-36cd479b6b5-$text-36cd479b6b5-$digest"
        val paramsHex = aesEcbEncryptHex(raw)
        val endpoint = "https://interface.music.163.com/eapi" + apiPath.removePrefix("/api")
        val body = "params=" + URLEncoder.encode(paramsHex, "UTF-8")

        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 20000
            doOutput = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            setRequestProperty("Cookie", mergeCookie(cookie, null))
        }
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val respText = stream?.bufferedReader()?.use { it.readText() } ?: "{}"
        val setCookies = conn.headerFields["Set-Cookie"] ?: conn.headerFields["set-cookie"]
        val mergedCookie = mergeCookie(cookie, setCookies)
        conn.disconnect()
        val json = runCatching { JSONObject(respText) }.getOrElse {
            JSONObject().put("code", code).put("raw", respText)
        }
        return json to mergedCookie
    }

    fun createQrSession(): Result<QrLoginSession> = runCatching {
        val (json, _) = eapiPost("/api/login/qrcode/unikey", JSONObject().put("type", 3))
        val key = json.optString("unikey", "")
        require(key.isNotBlank()) { "获取二维码失败：${json.optString("message", json.toString())}" }
        QrLoginSession(unikey = key, qrUrl = "https://music.163.com/login?codekey=$key")
    }

    fun checkQrStatus(unikey: String, existingCookie: String = ""): Result<Pair<JSONObject, String>> = runCatching {
        eapiPost(
            "/api/login/qrcode/client/login",
            JSONObject().put("key", unikey).put("type", 3),
            existingCookie
        )
    }

    fun fetchAccount(cookie: String): Result<NeteaseAccount> = runCatching {
        if (cookie.isBlank()) return@runCatching NeteaseAccount()
        val (json, merged) = eapiPost("/api/nuser/account/get", JSONObject(), cookie)
        val profile = json.optJSONObject("profile")
        val account = json.optJSONObject("account")
        if (profile != null) {
            NeteaseAccount(
                loggedIn = true,
                userId = profile.optLong("userId", account?.optLong("id", 0L) ?: 0L),
                nickname = profile.optString("nickname", ""),
                cookie = merged
            )
        } else {
            NeteaseAccount(loggedIn = false, cookie = cookie)
        }
    }

    fun getListenTogetherStatus(cookie: String): Result<JSONObject> = runCatching {
        val (json, _) = eapiPost("/api/listen/together/status/get", JSONObject(), cookie)
        json
    }

    fun createRoom(cookie: String): Result<JSONObject> = runCatching {
        val (json, _) = eapiPost(
            "/api/listen/together/room/create",
            JSONObject().put("refer", "songplay_more"),
            cookie
        )
        json
    }

    fun checkRoom(cookie: String, roomId: String): Result<JSONObject> = runCatching {
        val (json, _) = eapiPost(
            "/api/listen/together/room/check",
            JSONObject().put("roomId", roomId),
            cookie
        )
        json
    }

    fun acceptInvitation(cookie: String, roomId: String, inviterId: String): Result<JSONObject> = runCatching {
        val (json, _) = eapiPost(
            "/api/listen/together/play/invitation/accept",
            JSONObject()
                .put("refer", "inbox_invite")
                .put("roomId", roomId)
                .put("inviterId", inviterId),
            cookie
        )
        json
    }

    fun sendHeartbeat(
        cookie: String,
        roomId: String,
        songId: String,
        playStatus: String = "PLAY",
        progressMs: Long = 0L
    ): Result<JSONObject> = runCatching {
        val (json, _) = eapiPost(
            "/api/listen/together/heartbeat",
            JSONObject()
                .put("roomId", roomId)
                .put("songId", songId)
                .put("playStatus", playStatus)
                .put("progress", progressMs),
            cookie
        )
        json
    }

    fun getSyncPlaylist(cookie: String, roomId: String): Result<JSONObject> = runCatching {
        val (json, _) = eapiPost(
            "/api/listen/together/sync/playlist/get",
            JSONObject().put("roomId", roomId),
            cookie
        )
        json
    }

    fun sendPlayCommand(
        cookie: String,
        roomId: String,
        commandType: String,
        playStatus: String,
        progressMs: Long,
        formerSongId: String,
        targetSongId: String,
        clientSeq: Int
    ): Result<JSONObject> = runCatching {
        val cmdInfo = JSONObject()
            .put("commandType", commandType)
            .put("progress", progressMs)
            .put("playStatus", playStatus)
            .put("formerSongId", formerSongId)
            .put("targetSongId", targetSongId)
            .put("clientSeq", clientSeq)
            .toString()
        val (json, _) = eapiPost(
            "/api/listen/together/play/command/report",
            JSONObject()
                .put("roomId", roomId)
                .put("commandInfo", cmdInfo),
            cookie
        )
        json
    }

    fun updateSyncPlaylist(
        cookie: String,
        roomId: String,
        userId: Long,
        version: Int,
        displayList: List<String>,
        randomList: List<String>,
        commandType: String = "REPLACE"
    ): Result<JSONObject> = runCatching {
        val versionArr = JSONArray().put(
            JSONObject().put("userId", userId).put("version", version)
        )
        val param = JSONObject()
            .put("commandType", commandType)
            .put("version", versionArr)
            .put("anchorSongId", "")
            .put("anchorPosition", -1)
            .put("randomList", JSONArray(randomList))
            .put("displayList", JSONArray(displayList))
            .toString()
        val (json, _) = eapiPost(
            "/api/listen/together/sync/list/command/report",
            JSONObject()
                .put("roomId", roomId)
                .put("playlistParam", param),
            cookie
        )
        json
    }

    fun endRoom(cookie: String, roomId: String): Result<JSONObject> = runCatching {
        val (json, _) = eapiPost(
            "/api/listen/together/end/v2",
            JSONObject().put("roomId", roomId),
            cookie
        )
        json
    }

    fun searchSongs(cookie: String, keywords: String, limit: Int = 8): Result<List<SongTrack>> = runCatching {
        val (json, _) = eapiPost(
            "/api/cloudsearch/pc",
            JSONObject()
                .put("s", keywords)
                .put("type", 1)
                .put("limit", limit.coerceIn(1, 20))
                .put("offset", 0)
                .put("total", true),
            cookie
        )
        val songs = json.optJSONObject("result")?.optJSONArray("songs") ?: JSONArray()
        val list = mutableListOf<SongTrack>()
        for (i in 0 until songs.length()) {
            val s = songs.optJSONObject(i) ?: continue
            val arArr = s.optJSONArray("ar") ?: JSONArray()
            val artists = buildList {
                for (j in 0 until arArr.length()) {
                    arArr.optJSONObject(j)?.optString("name", "")?.takeIf { it.isNotBlank() }?.let { add(it) }
                }
            }.joinToString(" / ")
            list.add(
                SongTrack(
                    songId = s.optLong("id", 0L),
                    name = s.optString("name", ""),
                    artists = artists,
                    album = s.optJSONObject("al")?.optString("name", "") ?: "",
                    durationMs = s.optLong("dt", 0L)
                )
            )
        }
        list
    }

    fun getSongDetails(cookie: String, songIds: List<Long>): Result<List<SongTrack>> = runCatching {
        if (songIds.isEmpty()) return@runCatching emptyList()
        val cArr = JSONArray()
        songIds.distinct().take(30).forEach { id -> cArr.put(JSONObject().put("id", id)) }
        val (json, _) = eapiPost(
            "/api/v3/song/detail",
            JSONObject().put("c", cArr.toString()),
            cookie
        )
        val songs = json.optJSONArray("songs") ?: JSONArray()
        val list = mutableListOf<SongTrack>()
        for (i in 0 until songs.length()) {
            val s = songs.optJSONObject(i) ?: continue
            val arArr = s.optJSONArray("ar") ?: JSONArray()
            val artists = buildList {
                for (j in 0 until arArr.length()) {
                    arArr.optJSONObject(j)?.optString("name", "")?.takeIf { it.isNotBlank() }?.let { add(it) }
                }
            }.joinToString(" / ")
            list.add(
                SongTrack(
                    songId = s.optLong("id", 0L),
                    name = s.optString("name", ""),
                    artists = artists,
                    album = s.optJSONObject("al")?.optString("name", "") ?: "",
                    durationMs = s.optLong("dt", 0L)
                )
            )
        }
        list
    }

    fun getLyric(cookie: String, songId: Long): Result<Pair<String, String>> = runCatching {
        val (json, _) = eapiPost(
            "/api/song/lyric",
            JSONObject()
                .put("id", songId)
                .put("tv", -1)
                .put("lv", -1)
                .put("rv", -1)
                .put("kv", -1)
                .put("_nmclfl", 1),
            cookie
        )
        val lrc = json.optJSONObject("lrc")?.optString("lyric", "") ?: ""
        val tlyric = json.optJSONObject("tlyric")?.optString("lyric", "") ?: ""
        lrc to tlyric
    }

    fun parseLrc(raw: String): List<LyricLine> {
        val regex = Regex("\\[(\\d{1,2}):(\\d{2})(?:\\.(\\d{1,3}))?\\]")
        val out = mutableListOf<LyricLine>()
        raw.lines().forEach { line ->
            val matches = regex.findAll(line).toList()
            if (matches.isEmpty()) return@forEach
            val lyricText = line.replace(regex, "").trim()
            if (lyricText.isBlank()) return@forEach
            matches.forEach { m ->
                val min = m.groupValues[1].toLongOrNull() ?: 0L
                val sec = m.groupValues[2].toLongOrNull() ?: 0L
                val frac = m.groupValues[3]
                val ms = when (frac.length) {
                    1 -> (frac.toLongOrNull() ?: 0L) * 100L
                    2 -> (frac.toLongOrNull() ?: 0L) * 10L
                    3 -> frac.toLongOrNull() ?: 0L
                    else -> 0L
                }
                out.add(LyricLine(timeMs = min * 60_000L + sec * 1_000L + ms, text = lyricText))
            }
        }
        return out.sortedBy { it.timeMs }
    }

    fun sliceLyricsAround(lines: List<LyricLine>, progressMs: Long, before: Int = 2, after: Int = 4): JSONObject {
        if (lines.isEmpty()) {
            return JSONObject().put("current_line", "").put("window", JSONArray())
        }
        var curIdx = 0
        for (i in lines.indices) {
            if (lines[i].timeMs <= progressMs) curIdx = i else break
        }
        val start = (curIdx - before).coerceAtLeast(0)
        val end = (curIdx + after).coerceAtMost(lines.lastIndex)
        val arr = JSONArray()
        for (i in start..end) {
            val item = lines[i]
            val sec = item.timeMs / 1000L
            val stamp = "%02d:%02d".format(sec / 60L, sec % 60L)
            arr.put(
                JSONObject()
                    .put("time", stamp)
                    .put("text", item.text)
                    .put("is_current", i == curIdx)
            )
        }
        return JSONObject()
            .put("current_line", lines[curIdx].text)
            .put("window", arr)
    }

    fun parseInviteLink(input: String): Pair<String, String>? {
        val trimmed = input.trim()
        val roomRegex = Regex("(?:roomId|room_id)[=:]([A-Za-z0-9_-]+)", RegexOption.IGNORE_CASE)
        val inviterRegex = Regex("(?:inviterId|inviter_id|userid|uid)[=:](\\d+)", RegexOption.IGNORE_CASE)
        val roomId = roomRegex.find(trimmed)?.groupValues?.getOrNull(1) ?: return null
        val inviterId = inviterRegex.find(trimmed)?.groupValues?.getOrNull(1) ?: ""
        return roomId to inviterId
    }

    fun generateQrBitmap(content: String, sizePx: Int = 480): Bitmap? {
        return runCatching {
            val writer = com.google.zxing.qrcode.QRCodeWriter()
            val matrix = writer.encode(content, com.google.zxing.BarcodeFormat.QR_CODE, sizePx, sizePx)
            val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            for (x in 0 until sizePx) {
                for (y in 0 until sizePx) {
                    bmp.setPixel(x, y, if (matrix.get(x, y)) Color.BLACK else Color.WHITE)
                }
            }
            bmp
        }.getOrNull()
    }
}
