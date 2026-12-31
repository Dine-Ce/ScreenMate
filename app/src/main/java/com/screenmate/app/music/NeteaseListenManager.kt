package com.screenmate.app.music

import android.content.Context
import com.screenmate.app.data.AppStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger

class NeteaseListenManager(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private var heartbeatJob: Job? = null
    private val clientSeq = AtomicInteger(1)
    private val lyricCache = LinkedHashMap<Long, List<LyricLine>>()

    @Volatile
    private var currentRoomId: String = ""

    @Volatile
    private var currentSongId: Long = 0L

    @Volatile
    private var currentPlayStatus: String = "PLAY"

    @Volatile
    private var currentProgressMs: Long = 0L

    @Volatile
    private var lastRoomStatusText: String = "未在房间"

    private fun cookie(): String = AppStore.settings.value.neteaseCookie.trim()

    private fun requireCookie(): String? {
        val c = cookie()
        return c.ifBlank { null }
    }

    fun refreshRuntimeStatus() {
        val s = AppStore.settings.value
        AppStore.updateRuntime {
            it.copy(
                neteaseLoggedIn = s.neteaseCookie.isNotBlank() && s.neteaseUserId > 0L,
                neteaseNickname = s.neteaseNickname,
                neteaseRoomId = currentRoomId,
                neteaseRoomStatus = lastRoomStatusText
            )
        }
    }

    fun startHeartbeatLoop() {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive) {
                val c = requireCookie()
                if (c != null) {
                    runCatching {
                        val statusRes = NeteaseMusicClient.getListenTogetherStatus(c).getOrNull()
                        val data = statusRes?.optJSONObject("data")
                        val inRoom = data?.optBoolean("inRoom", false) == true
                        val roomInfo = data?.optJSONObject("roomInfo")
                        val roomId = roomInfo?.optString("roomId", "")?.ifBlank { currentRoomId } ?: currentRoomId
                        val statusObj = data?.optJSONObject("status")
                        val songId = statusObj?.optLong("songId", 0L) ?: 0L
                        val playStatus = statusObj?.optString("playStatus", "PLAY")?.ifBlank { "PLAY" } ?: "PLAY"
                        val progress = statusObj?.optLong("progress", 0L) ?: 0L

                        if (inRoom && roomId.isNotBlank()) {
                            currentRoomId = roomId
                            if (songId > 0L) currentSongId = songId
                            currentPlayStatus = playStatus
                            currentProgressMs = progress
                            lastRoomStatusText = "房间在线 ($roomId)"
                            NeteaseMusicClient.sendHeartbeat(
                                cookie = c,
                                roomId = roomId,
                                songId = if (currentSongId > 0L) currentSongId.toString() else "",
                                playStatus = currentPlayStatus,
                                progressMs = currentProgressMs
                            )
                        } else if (currentRoomId.isNotBlank()) {
                            val hb = NeteaseMusicClient.sendHeartbeat(
                                cookie = c,
                                roomId = currentRoomId,
                                songId = if (currentSongId > 0L) currentSongId.toString() else "",
                                playStatus = currentPlayStatus,
                                progressMs = currentProgressMs
                            ).getOrNull()
                            val code = hb?.optInt("code", -1) ?: -1
                            if (code == 200) {
                                lastRoomStatusText = "房间心跳保活中 ($currentRoomId)"
                            } else {
                                lastRoomStatusText = "未在房间"
                            }
                        } else {
                            lastRoomStatusText = "已登录，待进房"
                        }
                        refreshRuntimeStatus()
                    }
                }
                delay(8000L)
            }
        }
    }

    fun stopHeartbeatLoop() {
        heartbeatJob?.cancel()
        heartbeatJob = null
    }

    private fun extractStringList(parent: JSONObject?, key: String): List<String> {
        if (parent == null) return emptyList()
        val raw = parent.opt(key) ?: return emptyList()
        val arr = when (raw) {
            is JSONArray -> raw
            is JSONObject -> raw.optJSONArray("result") ?: raw.optJSONArray("list") ?: raw.optJSONArray("ids")
            else -> null
        } ?: return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val item = arr.opt(i)
            val idStr = when (item) {
                is JSONObject -> item.optString("id", item.optString("songId", ""))
                else -> item?.toString() ?: ""
            }.trim()
            if (idStr.isNotBlank() && idStr != "null") out.add(idStr)
        }
        return out
    }

    private fun findFirstLong(vararg objs: JSONObject?, keys: List<String>): Long {
        for (o in objs) {
            if (o == null) continue
            for (k in keys) {
                if (!o.has(k) || o.isNull(k)) continue
                val v = o.opt(k)
                val num = when (v) {
                    is Number -> v.toLong()
                    is String -> v.trim().toLongOrNull() ?: 0L
                    else -> 0L
                }
                if (num > 0L) return num
            }
        }
        return 0L
    }

    private fun findFirstString(vararg objs: JSONObject?, keys: List<String>): String {
        for (o in objs) {
            if (o == null) continue
            for (k in keys) {
                if (!o.has(k) || o.isNull(k)) continue
                val v = o.optString(k, "").trim()
                if (v.isNotBlank() && v != "null") return v
            }
        }
        return ""
    }

    fun getStatusJson(includeLyrics: Boolean = true): JSONObject {
        val c = requireCookie() ?: return JSONObject()
            .put("ok", false)
            .put("error", "netease_not_logged_in")
            .put("hint", "请先在 ScreenMate 的「设置 -> 网易云一起听」里通过内置登录绑定账号")

        val s = AppStore.settings.value
        val statusJson = NeteaseMusicClient.getListenTogetherStatus(c).getOrElse { err ->
            return JSONObject().put("ok", false).put("error", err.message ?: "status_failed")
        }
        val data = statusJson.optJSONObject("data") ?: JSONObject()
        val inRoom = data.optBoolean("inRoom", false)
        val roomInfo = data.optJSONObject("roomInfo")
        val roomId = roomInfo?.optString("roomId", "")?.ifBlank { currentRoomId } ?: currentRoomId
        val statusObj = data.optJSONObject("status")

        val checkData = if (inRoom && roomId.isNotBlank()) {
            NeteaseMusicClient.checkRoom(c, roomId).getOrNull()?.optJSONObject("data")
        } else null
        val plRes = if (inRoom && roomId.isNotBlank()) {
            NeteaseMusicClient.getSyncPlaylist(c, roomId).getOrNull()
        } else null
        val plRoot = plRes?.optJSONObject("data")
        val plPlayCmd = plRoot?.optJSONObject("playCommand")
        val plData = plRoot?.optJSONObject("playlist") ?: plRoot
        val plPlayInfo = plRoot?.optJSONObject("playInfo")
            ?: plData?.optJSONObject("playInfo")
            ?: checkData?.optJSONObject("playInfo")
            ?: data.optJSONObject("playInfo")
        val plStatus = plRoot?.optJSONObject("status")
            ?: checkData?.optJSONObject("status")
            ?: roomInfo?.optJSONObject("status")

        val displayStrIds = extractStringList(plData, "displayList")
            .ifEmpty { extractStringList(plRoot, "displayList") }
        val displayIds = displayStrIds.mapNotNull { it.toLongOrNull() }

        val resolvedSongId = findFirstLong(
            plPlayCmd, statusObj, plPlayInfo, plStatus, plData, plRoot, checkData, roomInfo, data,
            keys = listOf("targetSongId", "songId", "currentSongId", "playingSongId", "trackId")
        ).let { found ->
            when {
                found > 0L -> found
                currentSongId > 0L -> currentSongId
                displayIds.isNotEmpty() -> displayIds.first()
                else -> 0L
            }
        }

        val playStatus = findFirstString(
            plPlayCmd, statusObj, plPlayInfo, plStatus, plData, plRoot, roomInfo,
            keys = listOf("playStatus", "playState")
        ).ifBlank { currentPlayStatus }

        val rawProgressMs = findFirstLong(
            plPlayCmd, statusObj, plPlayInfo, plStatus, plData, plRoot, checkData, roomInfo, data,
            keys = listOf("progress", "progressMs", "position", "currentTime", "playTime")
        )
        val serverSeqMs = plPlayCmd?.optLong("serverSeq", 0L) ?: 0L
        val estimatedProgressMs = if (playStatus.equals("PLAY", ignoreCase = true) && serverSeqMs > 1_000_000_000_000L) {
            val elapsed = (System.currentTimeMillis() - serverSeqMs).coerceIn(0L, 600_000L)
            rawProgressMs + elapsed
        } else {
            rawProgressMs
        }
        val progressMs = if (estimatedProgressMs > 0L) estimatedProgressMs else currentProgressMs

        if (inRoom && roomId.isNotBlank()) {
            currentRoomId = roomId
            if (resolvedSongId > 0L) currentSongId = resolvedSongId
            currentPlayStatus = playStatus
            currentProgressMs = progressMs
            lastRoomStatusText = "房间在线 ($roomId)"
            startHeartbeatLoop()
        }
        refreshRuntimeStatus()

        val out = JSONObject()
            .put("ok", true)
            .put("account", JSONObject().put("user_id", s.neteaseUserId).put("nickname", s.neteaseNickname))
            .put("in_room", inRoom)
            .put("room_id", roomId)
            .put("play_status", playStatus)
            .put("progress_ms", progressMs)
            .put("progress_text", formatMs(progressMs))

        val usersArr = JSONArray()
        roomInfo?.optJSONArray("roomUsers")?.let { ru ->
            for (i in 0 until ru.length()) {
                val u = ru.optJSONObject(i) ?: continue
                usersArr.put(
                    JSONObject()
                        .put("user_id", u.optLong("userId", 0L))
                        .put("nickname", u.optString("nickname", ""))
                )
            }
        }
        if (usersArr.length() > 0) out.put("room_users", usersArr)

        if (resolvedSongId > 0L) {
            val track = NeteaseMusicClient.getSongDetails(c, listOf(resolvedSongId)).getOrNull()?.firstOrNull()
            val clampedProgressMs = if (track != null && track.durationMs > 0L) {
                progressMs.coerceIn(0L, track.durationMs)
            } else {
                progressMs
            }
            out.put("progress_ms", clampedProgressMs)
            out.put("progress_text", formatMs(clampedProgressMs))
            val songJson = JSONObject().put("song_id", resolvedSongId)
            if (track != null) {
                songJson
                    .put("name", track.name)
                    .put("artists", track.artists)
                    .put("album", track.album)
                    .put("duration_ms", track.durationMs)
                    .put("duration_text", formatMs(track.durationMs))
            }
            out.put("current_song", songJson)

            if (includeLyrics) {
                val lines = lyricCache[resolvedSongId] ?: run {
                    val (lrc, _) = NeteaseMusicClient.getLyric(c, resolvedSongId).getOrDefault("" to "")
                    val parsed = NeteaseMusicClient.parseLrc(lrc)
                    if (parsed.isNotEmpty()) lyricCache[resolvedSongId] = parsed
                    parsed
                }
                out.put("lyrics", NeteaseMusicClient.sliceLyricsAround(lines, clampedProgressMs))
            }
        }

        if (displayIds.isNotEmpty()) {
            val details = NeteaseMusicClient.getSongDetails(c, displayIds.take(15)).getOrDefault(emptyList())
            val detailMap = details.associateBy { it.songId }
            val qArr = JSONArray()
            displayIds.take(15).forEach { id ->
                val t = detailMap[id]
                qArr.put(
                    JSONObject()
                        .put("song_id", id)
                        .put("name", t?.name ?: "")
                        .put("artists", t?.artists ?: "")
                )
            }
            out.put("queue", qArr)
        }

        return out
    }

    fun createRoom(): JSONObject {
        val c = requireCookie() ?: return JSONObject()
            .put("ok", false)
            .put("error", "netease_not_logged_in")
            .put("hint", "请先在 ScreenMate 的「设置 -> 网易云一起听」里通过内置登录绑定账号")

        val res = NeteaseMusicClient.createRoom(c).getOrElse { err ->
            return JSONObject().put("ok", false).put("error", err.message ?: "create_room_failed")
        }
        val data = res.optJSONObject("data") ?: JSONObject()
        val roomInfo = data.optJSONObject("roomInfo") ?: JSONObject()
        val roomId = roomInfo.optString("roomId", data.optString("roomId", ""))
        val uid = AppStore.settings.value.neteaseUserId
        if (roomId.isNotBlank()) {
            currentRoomId = roomId
            lastRoomStatusText = "房间已创建 ($roomId)"
            startHeartbeatLoop()
            refreshRuntimeStatus()
        }
        val inviteUrl = if (roomId.isNotBlank() && uid > 0L) {
            "https://music.163.com/m/at/listen-together?roomId=$roomId&inviterId=$uid"
        } else ""
        return JSONObject()
            .put("ok", res.optInt("code", -1) == 200)
            .put("room_id", roomId)
            .put("inviter_id", uid)
            .put("invite_url", inviteUrl)
            .put("raw", res)
    }

    fun joinRoom(inviteLinkOrRoomId: String, inviterId: String = ""): JSONObject {
        val c = requireCookie() ?: return JSONObject()
            .put("ok", false)
            .put("error", "netease_not_logged_in")
            .put("hint", "请先在 ScreenMate 的「设置 -> 网易云一起听」里通过内置登录绑定账号")

        val parsed = NeteaseMusicClient.parseInviteLink(inviteLinkOrRoomId)
        val roomId = parsed?.first ?: inviteLinkOrRoomId.trim()
        val inviter = inviterId.trim().ifBlank { parsed?.second ?: "" }
        if (roomId.isBlank() || inviter.isBlank()) {
            return JSONObject()
                .put("ok", false)
                .put("error", "missing_room_or_inviter")
                .put("hint", "请提供网易云一起听分享链接，或同时传入 room_id 与 inviter_id")
        }
        val res = NeteaseMusicClient.acceptInvitation(c, roomId, inviter).getOrElse { err ->
            return JSONObject().put("ok", false).put("error", err.message ?: "join_failed")
        }
        val ok = res.optInt("code", -1) == 200
        if (ok) {
            currentRoomId = roomId
            lastRoomStatusText = "已进房 ($roomId)"
            startHeartbeatLoop()
            refreshRuntimeStatus()
        }
        return JSONObject()
            .put("ok", ok)
            .put("room_id", roomId)
            .put("inviter_id", inviter)
            .put("raw", res)
    }

    fun searchAndPlay(keyword: String, songIdArg: Long = 0L, replaceQueue: Boolean = false): JSONObject {
        val c = requireCookie() ?: return JSONObject()
            .put("ok", false)
            .put("error", "netease_not_logged_in")
            .put("hint", "请先在 ScreenMate 的「设置 -> 网易云一起听」里通过内置登录绑定账号")

        val statusJson = NeteaseMusicClient.getListenTogetherStatus(c).getOrNull()
        val data = statusJson?.optJSONObject("data")
        val roomId = data?.optJSONObject("roomInfo")?.optString("roomId", "")?.ifBlank { currentRoomId } ?: currentRoomId
        if (roomId.isBlank()) {
            return JSONObject()
                .put("ok", false)
                .put("error", "not_in_room")
                .put("hint", "当前未在网易云一起听房间中，请先创建房间或接受邀请进房")
        }
        currentRoomId = roomId

        val targetTrack: SongTrack? = if (songIdArg > 0L) {
            NeteaseMusicClient.getSongDetails(c, listOf(songIdArg)).getOrNull()?.firstOrNull()
                ?: SongTrack(songIdArg, "", "")
        } else {
            NeteaseMusicClient.searchSongs(c, keyword, 5).getOrNull()?.firstOrNull()
        }
        if (targetTrack == null || targetTrack.songId <= 0L) {
            return JSONObject().put("ok", false).put("error", "song_not_found").put("keyword", keyword)
        }

        val formerSongId = data?.optJSONObject("status")?.optLong("songId", currentSongId) ?: currentSongId
        val plRes = NeteaseMusicClient.getSyncPlaylist(c, roomId).getOrNull()
        val plRoot = plRes?.optJSONObject("data")
        val plObj = plRoot?.optJSONObject("playlist") ?: plRoot
        val version = plObj?.optJSONArray("version")?.optJSONObject(0)?.optInt("version", 1) ?: 1
        val displayList = mutableListOf<String>()
        if (!replaceQueue) {
            extractStringList(plObj, "displayList").forEach { idStr ->
                if (idStr.isNotBlank() && idStr != targetTrack.songId.toString()) {
                    displayList.add(idStr)
                }
            }
        }
        displayList.add(0, targetTrack.songId.toString())
        val uid = AppStore.settings.value.neteaseUserId
        val syncRes = NeteaseMusicClient.updateSyncPlaylist(
            cookie = c,
            roomId = roomId,
            userId = uid,
            version = version + 1,
            displayList = displayList,
            randomList = displayList,
            commandType = "REPLACE"
        ).getOrNull()

        val playRes = NeteaseMusicClient.sendPlayCommand(
            cookie = c,
            roomId = roomId,
            commandType = "GOTO",
            playStatus = "PLAY",
            progressMs = 0L,
            formerSongId = formerSongId.toString(),
            targetSongId = targetTrack.songId.toString(),
            clientSeq = clientSeq.getAndIncrement()
        ).getOrNull()

        currentSongId = targetTrack.songId
        currentPlayStatus = "PLAY"
        currentProgressMs = 0L
        NeteaseMusicClient.sendHeartbeat(c, roomId, targetTrack.songId.toString(), "PLAY", 0L)

        return JSONObject()
            .put("ok", playRes?.optInt("code", -1) == 200 || syncRes?.optInt("code", -1) == 200)
            .put("room_id", roomId)
            .put("song", JSONObject()
                .put("song_id", targetTrack.songId)
                .put("name", targetTrack.name)
                .put("artists", targetTrack.artists)
                .put("album", targetTrack.album))
            .put("sync_code", syncRes?.optInt("code", -1) ?: -1)
            .put("play_code", playRes?.optInt("code", -1) ?: -1)
    }

    fun controlPlayback(action: String, progressMs: Long = 0L): JSONObject {
        val c = requireCookie() ?: return JSONObject()
            .put("ok", false)
            .put("error", "netease_not_logged_in")

        val statusJson = NeteaseMusicClient.getListenTogetherStatus(c).getOrNull()
        val data = statusJson?.optJSONObject("data")
        val roomId = data?.optJSONObject("roomInfo")?.optString("roomId", "")?.ifBlank { currentRoomId } ?: currentRoomId
        if (roomId.isBlank()) {
            return JSONObject().put("ok", false).put("error", "not_in_room")
        }
        val songId = data?.optJSONObject("status")?.optLong("songId", currentSongId) ?: currentSongId
        val curProgress = if (progressMs > 0L) progressMs else (data?.optJSONObject("status")?.optLong("progress", currentProgressMs) ?: currentProgressMs)
        val (cmdType, playStatus) = when (action.lowercase()) {
            "pause" -> "PAUSE" to "PAUSE"
            "play", "resume" -> "PLAY" to "PLAY"
            "seek" -> "SEEK" to "PLAY"
            "next" -> "NEXT" to "PLAY"
            "prev", "previous" -> "PREV" to "PLAY"
            else -> "PLAY" to "PLAY"
        }
        val res = NeteaseMusicClient.sendPlayCommand(
            cookie = c,
            roomId = roomId,
            commandType = cmdType,
            playStatus = playStatus,
            progressMs = curProgress,
            formerSongId = songId.toString(),
            targetSongId = songId.toString(),
            clientSeq = clientSeq.getAndIncrement()
        ).getOrElse { err ->
            return JSONObject().put("ok", false).put("error", err.message ?: "control_failed")
        }
        currentPlayStatus = playStatus
        currentProgressMs = curProgress
        return JSONObject()
            .put("ok", res.optInt("code", -1) == 200)
            .put("action", action)
            .put("room_id", roomId)
            .put("raw", res)
    }

    fun searchSongs(keyword: String, limit: Int = 6): JSONObject {
        val c = cookie()
        val list = NeteaseMusicClient.searchSongs(c, keyword, limit).getOrElse { err ->
            return JSONObject().put("ok", false).put("error", err.message ?: "search_failed")
        }
        val arr = JSONArray()
        list.forEach { t ->
            arr.put(
                JSONObject()
                    .put("song_id", t.songId)
                    .put("name", t.name)
                    .put("artists", t.artists)
                    .put("album", t.album)
                    .put("duration_text", formatMs(t.durationMs))
            )
        }
        return JSONObject().put("ok", true).put("songs", arr)
    }

    fun leaveRoom(): JSONObject {
        val c = requireCookie() ?: return JSONObject().put("ok", false).put("error", "netease_not_logged_in")
        val roomId = currentRoomId.ifBlank {
            NeteaseMusicClient.getListenTogetherStatus(c).getOrNull()
                ?.optJSONObject("data")?.optJSONObject("roomInfo")?.optString("roomId", "") ?: ""
        }
        if (roomId.isBlank()) {
            return JSONObject().put("ok", true).put("message", "当前不在任何房间中")
        }
        val res = NeteaseMusicClient.endRoom(c, roomId).getOrNull()
        currentRoomId = ""
        lastRoomStatusText = "已离开房间"
        refreshRuntimeStatus()
        return JSONObject().put("ok", res?.optInt("code", -1) == 200).put("room_id", roomId).put("raw", res ?: JSONObject())
    }

    private fun formatMs(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        return "%02d:%02d".format(totalSec / 60L, totalSec % 60L)
    }
}
