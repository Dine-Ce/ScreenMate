package com.screenmate.app.mcp

import android.util.Base64
import com.screenmate.app.data.AppStore
import com.screenmate.app.data.GuidedStep
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

interface McpBridge {
    fun getStatusJson(): JSONObject
    fun captureNow(note: String): Pair<JSONObject, ByteArray?>
    fun startGuidedTask(title: String, targetApp: String, steps: List<GuidedStep>, returnHint: String): JSONObject
    fun pushBanner(title: String, message: String, captureAction: Boolean, doneAction: Boolean): JSONObject
    fun getTaskCaptures(taskId: String?, includeImages: Boolean, maxImages: Int): Pair<JSONObject, List<File>>
    fun endGuidedTask(taskId: String?, clearCaptures: Boolean): JSONObject
    fun startWatchSession(durationMinutes: Int, presetId: String?, contextBrief: String, intervalSec: Int): JSONObject
    fun getWatchStatus(): JSONObject
    fun stopWatchSession(): JSONObject
    fun getWatchRecap(sessionId: String?, includeKeyFrames: Boolean, clearAfterRead: Boolean): Pair<JSONObject, List<File>>
    fun promptStepAndWait(title: String, message: String, buttonLabel: String, timeoutSec: Int, captureOnConfirm: Boolean): Pair<JSONObject, ByteArray?>
    fun upsertPersonaPreset(presetId: String?, name: String, personaPrompt: String, activate: Boolean): JSONObject
    fun setContextBrief(contextBrief: String): JSONObject
    fun neteaseGetStatus(includeLyrics: Boolean): JSONObject
    fun neteaseCreateRoom(): JSONObject
    fun neteaseJoinRoom(inviteOrRoomId: String, inviterId: String): JSONObject
    fun neteasePlaySong(keyword: String, songId: Long, replaceQueue: Boolean): JSONObject
    fun neteaseControl(action: String, progressMs: Long): JSONObject
    fun neteaseSearchSongs(keyword: String, limit: Int): JSONObject
    fun neteaseLeaveRoom(): JSONObject
    fun xhsGetStatus(): JSONObject
    fun xhsExplore(limit: Int): JSONObject
    fun xhsSearch(keyword: String, limit: Int): JSONObject
    fun xhsGetNote(noteIdOrUrl: String, xsecToken: String): JSONObject
    fun xhsInteract(noteIdOrUrl: String, xsecToken: String, like: Boolean, comment: String): JSONObject
    fun xhsPublishNote(title: String, content: String, tags: List<String>, imagePath: String): JSONObject
    fun xhsGetMessages(contact: String, limit: Int): JSONObject
    fun xhsSendMessage(contact: String, message: String): JSONObject
    fun sendEmail(to: String, subject: String, body: String, html: Boolean): JSONObject
    fun readEmails(folder: String, limit: Int, unreadOnly: Boolean): JSONObject
    fun searchEmails(query: String, folder: String, limit: Int): JSONObject
    fun replyEmail(messageId: String, body: String, html: Boolean): JSONObject
    fun deleteEmail(messageId: String, folder: String): JSONObject
    fun fenhinStatus(): JSONObject
    fun fenhinControl(room: String, mode: Int?, thrust: Int?, vibrate: Int?, suck: Int?, heater: Boolean?): JSONObject
    fun fenhinStop(): JSONObject
}

class LocalMcpServer(private val bridge: McpBridge) {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()

    fun start(port: Int): Boolean {
        stop()
        return runCatching {
            val ss = ServerSocket(port, 32, InetAddress.getByName("127.0.0.1"))
            serverSocket = ss
            running.set(true)
            pool.execute {
                while (running.get()) {
                    val client = runCatching { ss.accept() }.getOrNull() ?: break
                    pool.execute { handleClient(client) }
                }
            }
            AppStore.updateRuntime { it.copy(mcpRunning = true, statusLog = "本地 MCP 已监听 127.0.0.1:$port") }
            true
        }.getOrElse { err ->
            AppStore.updateRuntime { it.copy(mcpRunning = false, statusLog = "MCP 启动失败: ${err.message}") }
            false
        }
    }

    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        AppStore.updateRuntime { it.copy(mcpRunning = false) }
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 180000
            val input = BufferedInputStream(s.getInputStream())
            val headerBytes = ByteArrayOutputStream()
            var prev = 0
            var state = 0
            while (true) {
                val b = input.read()
                if (b == -1) return
                headerBytes.write(b)
                state = when {
                    state == 0 && b == '\r'.code -> 1
                    state == 1 && b == '\n'.code -> 2
                    state == 2 && b == '\r'.code -> 3
                    state == 3 && b == '\n'.code -> 4
                    else -> 0
                }
                if (state == 4 || headerBytes.size() > 32768) break
                prev = b
            }
            val headerText = headerBytes.toString("UTF-8")
            val lines = headerText.split("\r\n")
            if (lines.isEmpty()) return
            val parts = lines[0].split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val path = parts[1].substringBefore("?")

            val headers = HashMap<String, String>()
            for (i in 1 until lines.size) {
                val idx = lines[i].indexOf(':')
                if (idx > 0) {
                    headers[lines[i].substring(0, idx).trim().lowercase()] =
                        lines[i].substring(idx + 1).trim()
                }
            }

            if (method == "OPTIONS") {
                writeResponse(s, 204, "")
                return
            }

            if (method == "GET" && path == "/health") {
                val body = JSONObject()
                    .put("ok", true)
                    .put("service", JSONObject().put("name", "screenmate-local-mcp").put("version", "1.0.0"))
                    .toString()
                writeResponse(s, 200, body)
                return
            }

            if (method != "POST" || path != "/mcp") {
                writeResponse(s, 404, JSONObject().put("error", "not_found").toString())
                return
            }

            val expectedToken = AppStore.settings.value.mcpToken.trim()
            if (expectedToken.isNotEmpty()) {
                val auth = headers["authorization"] ?: ""
                if (auth != "Bearer $expectedToken") {
                    writeResponse(s, 401, JSONObject().put("error", "unauthorized").toString())
                    return
                }
            }

            val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
            val bodyBuf = ByteArray(contentLength)
            var offset = 0
            while (offset < contentLength) {
                val read = input.read(bodyBuf, offset, contentLength - offset)
                if (read <= 0) break
                offset += read
            }
            val req = runCatching { JSONObject(String(bodyBuf, 0, offset, Charsets.UTF_8)) }.getOrNull()
            if (req == null) {
                val err = JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("id", JSONObject.NULL)
                    .put("error", JSONObject().put("code", -32700).put("message", "Parse error"))
                    .toString()
                writeResponse(s, 400, err)
                return
            }

            val reqId = req.opt("id") ?: JSONObject.NULL
            val rpcMethod = req.optString("method", "")
            val params = req.optJSONObject("params") ?: JSONObject()

            if (rpcMethod == "notifications/initialized") {
                writeResponse(s, 202, "")
                return
            }

            val resp = when (rpcMethod) {
                "initialize" -> jsonRpcResult(
                    reqId,
                    JSONObject()
                        .put("protocolVersion", "2025-03-26")
                        .put("capabilities", JSONObject().put("tools", JSONObject().put("listChanged", false)))
                        .put("serverInfo", JSONObject().put("name", "screenmate-local-mcp").put("version", "1.0.0"))
                )
                "ping" -> jsonRpcResult(reqId, JSONObject())
                "tools/list" -> jsonRpcResult(reqId, JSONObject().put("tools", toolSchemas()))
                "tools/call" -> {
                    val name = params.optString("name", "")
                    val args = params.optJSONObject("arguments") ?: JSONObject()
                    jsonRpcResult(reqId, dispatchTool(name, args))
                }
                else -> JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("id", reqId)
                    .put("error", JSONObject().put("code", -32601).put("message", "Method not found: $rpcMethod"))
            }
            writeResponse(s, 200, resp.toString())
        }
    }

    private fun writeResponse(socket: Socket, code: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val statusText = when (code) {
            200 -> "OK"
            202 -> "Accepted"
            204 -> "No Content"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            else -> "Not Found"
        }
        val header = buildString {
            append("HTTP/1.1 $code $statusText\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Headers: Content-Type, Authorization\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Connection: close\r\n\r\n")
        }
        val out = socket.getOutputStream()
        out.write(header.toByteArray(Charsets.UTF_8))
        if (bytes.isNotEmpty()) out.write(bytes)
        out.flush()
    }

    private fun jsonRpcResult(id: Any, result: JSONObject): JSONObject {
        return JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id)
            .put("result", result)
    }

    private fun textResult(obj: JSONObject): JSONObject {
        val content = JSONArray().put(JSONObject().put("type", "text").put("text", obj.toString(2)))
        return JSONObject().put("content", content)
    }

    private fun dispatchTool(name: String, args: JSONObject): JSONObject {
        return when (name) {
            "get_companion_status" -> textResult(bridge.getStatusJson())
            "capture_now" -> {
                val (meta, jpeg) = bridge.captureNow(args.optString("note", ""))
                val content = JSONArray().put(JSONObject().put("type", "text").put("text", meta.toString()))
                if (jpeg != null) {
                    content.put(
                        JSONObject()
                            .put("type", "image")
                            .put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP))
                            .put("mimeType", "image/jpeg")
                    )
                }
                JSONObject().put("content", content)
            }
            "start_guided_task" -> {
                val stepsArr = args.optJSONArray("steps") ?: JSONArray()
                val steps = mutableListOf<GuidedStep>()
                for (i in 0 until stepsArr.length()) {
                    val item = stepsArr.optJSONObject(i) ?: continue
                    steps.add(
                        GuidedStep(
                            instruction = item.optString("instruction", ""),
                            captureOnDone = item.optBoolean("capture_on_done", true),
                            buttonLabel = item.optString("button_label", "下一步")
                        )
                    )
                }
                textResult(
                    bridge.startGuidedTask(
                        title = args.optString("title", "分步引导"),
                        targetApp = args.optString("target_app", ""),
                        steps = steps,
                        returnHint = args.optString("return_hint", "完成后回到聊天框一起看")
                    )
                )
            }
            "push_banner" -> textResult(
                bridge.pushBanner(
                    title = args.optString("title", "新提示"),
                    message = args.optString("message", ""),
                    captureAction = args.optBoolean("capture_action", true),
                    doneAction = args.optBoolean("done_action", false)
                )
            )
            "get_task_captures" -> {
                val includeImages = args.optBoolean("include_images", true)
                val maxImages = args.optInt("max_images", 5).coerceIn(1, 10)
                val (meta, files) = bridge.getTaskCaptures(
                    taskId = args.optString("task_id", "").ifBlank { null },
                    includeImages = includeImages,
                    maxImages = maxImages
                )
                val content = JSONArray().put(JSONObject().put("type", "text").put("text", meta.toString(2)))
                if (includeImages) {
                    files.forEach { f ->
                        if (f.exists()) {
                            val b64 = Base64.encodeToString(f.readBytes(), Base64.NO_WRAP)
                            content.put(
                                JSONObject()
                                    .put("type", "image")
                                    .put("data", b64)
                                    .put("mimeType", "image/jpeg")
                            )
                        }
                    }
                }
                JSONObject().put("content", content)
            }
            "end_guided_task" -> textResult(
                bridge.endGuidedTask(
                    taskId = args.optString("task_id", "").ifBlank { null },
                    clearCaptures = args.optBoolean("clear_captures", false)
                )
            )
            "start_watch_session" -> textResult(
                bridge.startWatchSession(
                    durationMinutes = args.optInt("duration_minutes", 30).coerceIn(1, 30),
                    presetId = args.optString("preset_id", "").ifBlank { null },
                    contextBrief = args.optString("context_brief", ""),
                    intervalSec = args.optInt("danmaku_interval_sec", 12).coerceIn(5, 60)
                )
            )
            "get_watch_status" -> textResult(bridge.getWatchStatus())
            "stop_watch_session" -> textResult(bridge.stopWatchSession())
            "prompt_step_and_wait" -> {
                val (meta, jpeg) = bridge.promptStepAndWait(
                    title = args.optString("title", "下一步指引"),
                    message = args.optString("message", ""),
                    buttonLabel = args.optString("button_label", "做好了·截屏"),
                    timeoutSec = args.optInt("timeout_sec", 90).coerceIn(10, 150),
                    captureOnConfirm = args.optBoolean("capture_on_confirm", true)
                )
                val content = JSONArray().put(JSONObject().put("type", "text").put("text", meta.toString(2)))
                if (jpeg != null) {
                    content.put(
                        JSONObject()
                            .put("type", "image")
                            .put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP))
                            .put("mimeType", "image/jpeg")
                    )
                }
                JSONObject().put("content", content)
            }
            "get_watch_recap" -> {
                val includeFrames = args.optBoolean("include_key_frames", false)
                val clearAfterRead = args.optBoolean("clear_after_read", true)
                val (meta, files) = bridge.getWatchRecap(
                    sessionId = args.optString("session_id", "").ifBlank { null },
                    includeKeyFrames = includeFrames,
                    clearAfterRead = clearAfterRead
                )
                val content = JSONArray().put(JSONObject().put("type", "text").put("text", meta.toString(2)))
                if (includeFrames) {
                    files.take(3).forEach { f ->
                        if (f.exists()) {
                            val b64 = Base64.encodeToString(f.readBytes(), Base64.NO_WRAP)
                            content.put(
                                JSONObject()
                                    .put("type", "image")
                                    .put("data", b64)
                                    .put("mimeType", "image/jpeg")
                            )
                        }
                    }
                }
                if (clearAfterRead) {
                    files.forEach { f -> runCatching { f.delete() } }
                }
                JSONObject().put("content", content)
            }
            "upsert_persona_preset" -> textResult(
                bridge.upsertPersonaPreset(
                    presetId = args.optString("preset_id", "").ifBlank { null },
                    name = args.optString("name", ""),
                    personaPrompt = args.optString("persona_prompt", ""),
                    activate = args.optBoolean("activate", true)
                )
            )
            "set_context_brief" -> textResult(
                bridge.setContextBrief(
                    contextBrief = args.optString("context_brief", "")
                )
            )
            "netease_listen_status" -> textResult(
                bridge.neteaseGetStatus(
                    includeLyrics = args.optBoolean("include_lyrics", true)
                )
            )
            "netease_create_room" -> textResult(bridge.neteaseCreateRoom())
            "netease_join_room" -> textResult(
                bridge.neteaseJoinRoom(
                    inviteOrRoomId = args.optString("invite_link", args.optString("room_id", "")),
                    inviterId = args.optString("inviter_id", "")
                )
            )
            "netease_play_song" -> textResult(
                bridge.neteasePlaySong(
                    keyword = args.optString("keyword", ""),
                    songId = args.optLong("song_id", 0L),
                    replaceQueue = args.optBoolean("replace_queue", false)
                )
            )
            "netease_control" -> textResult(
                bridge.neteaseControl(
                    action = args.optString("action", "play"),
                    progressMs = args.optLong("progress_ms", 0L)
                )
            )
            "netease_search_songs" -> textResult(
                bridge.neteaseSearchSongs(
                    keyword = args.optString("keyword", ""),
                    limit = args.optInt("limit", 6).coerceIn(1, 20)
                )
            )
            "netease_leave_room" -> textResult(bridge.neteaseLeaveRoom())
            "xhs_status" -> textResult(bridge.xhsGetStatus())
            "xhs_explore" -> textResult(
                bridge.xhsExplore(
                    limit = args.optInt("limit", 10).coerceIn(1, 20)
                )
            )
            "xhs_search" -> textResult(
                bridge.xhsSearch(
                    keyword = args.optString("keyword", ""),
                    limit = args.optInt("limit", 10).coerceIn(1, 20)
                )
            )
            "xhs_get_note" -> textResult(
                bridge.xhsGetNote(
                    noteIdOrUrl = args.optString("note_id", args.optString("url", "")),
                    xsecToken = args.optString("xsec_token", "")
                )
            )
            "xhs_interact" -> textResult(
                bridge.xhsInteract(
                    noteIdOrUrl = args.optString("note_id", args.optString("url", "")),
                    xsecToken = args.optString("xsec_token", ""),
                    like = args.optBoolean("like", false),
                    comment = args.optString("comment", "")
                )
            )
            "xhs_publish_note" -> {
                val tagsArr = args.optJSONArray("tags")
                val tags = mutableListOf<String>()
                if (tagsArr != null) {
                    for (i in 0 until tagsArr.length()) {
                        val t = tagsArr.optString(i, "").trim()
                        if (t.isNotEmpty()) tags.add(t)
                    }
                }
                textResult(
                    bridge.xhsPublishNote(
                        title = args.optString("title", ""),
                        content = args.optString("content", ""),
                        tags = tags,
                        imagePath = args.optString("image_path", "")
                    )
                )
            }
            "xhs_get_messages" -> textResult(
                bridge.xhsGetMessages(
                    contact = args.optString("contact", ""),
                    limit = args.optInt("limit", 15).coerceIn(1, 30)
                )
            )
            "xhs_send_message" -> textResult(
                bridge.xhsSendMessage(
                    contact = args.optString("contact", ""),
                    message = args.optString("message", "")
                )
            )
            "send_email" -> textResult(
                bridge.sendEmail(
                    to = args.optString("to", ""),
                    subject = args.optString("subject", ""),
                    body = args.optString("body", ""),
                    html = args.optBoolean("html", false)
                )
            )
            "read_emails" -> textResult(
                bridge.readEmails(
                    folder = args.optString("folder", "INBOX"),
                    limit = args.optInt("limit", 10).coerceIn(1, 30),
                    unreadOnly = args.optBoolean("unreadOnly", false)
                )
            )
            "search_emails" -> textResult(
                bridge.searchEmails(
                    query = args.optString("query", ""),
                    folder = args.optString("folder", "INBOX"),
                    limit = args.optInt("limit", 10).coerceIn(1, 30)
                )
            )
            "reply_email" -> textResult(
                bridge.replyEmail(
                    messageId = args.optString("messageId", ""),
                    body = args.optString("body", ""),
                    html = args.optBoolean("html", false)
                )
            )
            "delete_email" -> textResult(
                bridge.deleteEmail(
                    messageId = args.optString("messageId", ""),
                    folder = args.optString("folder", "INBOX")
                )
            )
            "fenhin_status" -> textResult(bridge.fenhinStatus())
            "fenhin_control" -> textResult(
                bridge.fenhinControl(
                    room = args.optString("room", ""),
                    mode = if (args.has("mode")) args.optInt("mode") else null,
                    thrust = if (args.has("thrust")) args.optInt("thrust") else null,
                    vibrate = if (args.has("vibrate")) args.optInt("vibrate") else null,
                    suck = if (args.has("suck")) args.optInt("suck") else null,
                    heater = if (args.has("heater")) args.optBoolean("heater") else null
                )
            )
            "fenhin_stop" -> textResult(bridge.fenhinStop())
            else -> JSONObject()
                .put("isError", true)
                .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", "Unknown tool: $name")))
        }
    }

    private fun toolSchemas(): JSONArray {
        fun tool(name: String, desc: String, props: JSONObject = JSONObject(), required: List<String> = emptyList()): JSONObject {
            val schema = JSONObject().put("type", "object").put("properties", props)
            if (required.isNotEmpty()) schema.put("required", JSONArray(required))
            return JSONObject().put("name", name).put("description", desc).put("inputSchema", schema)
        }
        fun prop(type: String, desc: String) = JSONObject().put("type", type).put("description", desc)

        return JSONArray()
            .put(tool("get_companion_status", "查看 ScreenMate 权限状态、当前人设槽位与双模式运行状态。"))
            .put(tool("capture_now", "立即截取当前屏幕一帧并返回图片。", JSONObject().put("note", prop("string", "可选截图备注"))))
            .put(
                tool(
                    "start_guided_task",
                    "启动模式一：下发分步横幅通知，引导切屏操作并在途中截屏留存。",
                    JSONObject()
                        .put("title", prop("string", "任务标题"))
                        .put("target_app", prop("string", "建议切换的目标应用"))
                        .put(
                            "steps",
                            JSONObject()
                                .put("type", "array")
                                .put(
                                    "items",
                                    JSONObject()
                                        .put("type", "object")
                                        .put(
                                            "properties",
                                            JSONObject()
                                                .put("instruction", prop("string", "步骤指引"))
                                                .put("capture_on_done", prop("boolean", "完成该步时自动截屏"))
                                                .put("button_label", prop("string", "按钮文案"))
                                        )
                                        .put("required", JSONArray(listOf("instruction")))
                                )
                        )
                        .put("return_hint", prop("string", "完成后引导返回聊天框的提示")),
                    listOf("title", "steps")
                )
            )
            .put(
                tool(
                    "push_banner",
                    "向模式一追加一条实时横幅通知，可带截屏与完成按钮。",
                    JSONObject()
                        .put("title", prop("string", "横幅标题"))
                        .put("message", prop("string", "横幅内容"))
                        .put("capture_action", prop("boolean", "显示截屏按钮"))
                        .put("done_action", prop("boolean", "显示完成按钮")),
                    listOf("message")
                )
            )
            .put(
                tool(
                    "get_task_captures",
                    "回到聊天框后提取模式一途中保存的截图与步骤记录。",
                    JSONObject()
                        .put("task_id", prop("string", "可选任务ID"))
                        .put("include_images", prop("boolean", "是否附带图片块"))
                        .put("max_images", prop("integer", "最多返回几张图(1-10)"))
                )
            )
            .put(
                tool(
                    "end_guided_task",
                    "结束模式一任务并收起横幅通知。",
                    JSONObject()
                        .put("task_id", prop("string", "可选任务ID"))
                        .put("clear_captures", prop("boolean", "是否清空本次截图缓存"))
                )
            )
            .put(
                tool(
                    "start_watch_session",
                    "启动模式二：挂起上限30分钟的悬浮球看屏弹幕陪玩，可注入当前聊天前情。",
                    JSONObject()
                        .put("duration_minutes", prop("integer", "时长1-30分钟"))
                        .put("preset_id", prop("string", "可选人设槽位ID"))
                        .put("context_brief", prop("string", "本次聊天前情摘要"))
                        .put("danmaku_interval_sec", prop("integer", "看屏间隔秒数(5-60)"))
                )
            )
            .put(tool("get_watch_status", "查询模式二悬浮球看屏剩余时间与弹幕计数。"))
            .put(tool("stop_watch_session", "结束当前模式二悬浮球看屏并结算记录。"))
            .put(
                tool(
                    "prompt_step_and_wait",
                    "实时分步交互：在屏幕顶层弹出毛玻璃横幅并等待玩家操作完成点击按钮，点击后立刻截屏并把图片实时返回给当前轮次，便于你看完画面立刻决定下一步。",
                    JSONObject()
                        .put("title", prop("string", "横幅标题"))
                        .put("message", prop("string", "这一步让玩家做什么"))
                        .put("button_label", prop("string", "确认按钮文案，默认「做好了·截屏」"))
                        .put("timeout_sec", prop("integer", "最长等待秒数(10-150，默认90)"))
                        .put("capture_on_confirm", prop("boolean", "玩家点按钮时是否自动截屏返回，默认true")),
                    listOf("message")
                )
            )
            .put(
                tool(
                    "get_watch_recap",
                    "提取最近一场悬浮球看屏的弹幕与回复流水，衔接回主聊天；默认拉取后自动清空该场记录。",
                    JSONObject()
                        .put("session_id", prop("string", "可选会话ID"))
                        .put("include_key_frames", prop("boolean", "是否附带最多3张关键帧"))
                        .put("clear_after_read", prop("boolean", "拉回后是否自动清空记录，默认true"))
                )
            )
            .put(
                tool(
                    "upsert_persona_preset",
                    "由AI自动写入或更新一个固定人设槽位，并可设为当前激活人设。",
                    JSONObject()
                        .put("preset_id", prop("string", "可选槽位ID；留空则更新当前激活槽位或新建"))
                        .put("name", prop("string", "人设名称"))
                        .put("persona_prompt", prop("string", "人设提示词与说话风格"))
                        .put("activate", prop("boolean", "是否设为当前激活槽位，默认true")),
                    listOf("persona_prompt")
                )
            )
            .put(
                tool(
                    "set_context_brief",
                    "由AI自动写入或更新「刚才聊了什么」的前情摘要，供悬浮球陪看直接衔接。",
                    JSONObject()
                        .put("context_brief", prop("string", "当前聊天前情摘要内容")),
                    listOf("context_brief")
                )
            )
            .put(
                tool(
                    "netease_listen_status",
                    "查询网易云「一起听」当前房间状态、正在播放的歌曲、播放进度、精确到秒的当前歌词上下文与房间播放队列。",
                    JSONObject()
                        .put("include_lyrics", prop("boolean", "是否附带当前进度前后的歌词切片，默认 true"))
                )
            )
            .put(
                tool(
                    "netease_create_room",
                    "使用已登录的网易云账号创建「一起听」房间，返回 room_id 与邀请链接，并自动开启后台心跳保活。"
                )
            )
            .put(
                tool(
                    "netease_join_room",
                    "接受邀请加入对方的网易云「一起听」房间，支持直接传邀请链接或 room_id + inviter_id，进房后自动保活心跳。",
                    JSONObject()
                        .put("invite_link", prop("string", "网易云一起听分享链接（或直接填 room_id）"))
                        .put("room_id", prop("string", "可选：单独传房间ID"))
                        .put("inviter_id", prop("string", "可选：邀请人网易云用户ID（当未从链接解析到时必填）"))
                )
            )
            .put(
                tool(
                    "netease_play_song",
                    "在当前网易云「一起听」房间里搜歌并插播/切歌（支持传歌名关键词或 song_id）。",
                    JSONObject()
                        .put("keyword", prop("string", "歌名或「歌名 歌手」"))
                        .put("song_id", prop("integer", "可选：网易云歌曲ID，优先于 keyword"))
                        .put("replace_queue", prop("boolean", "是否清空旧队列只放这首，默认 false（插播到队首）"))
                )
            )
            .put(
                tool(
                    "netease_control",
                    "控制当前网易云「一起听」房间的播放状态：play / pause / next / prev / seek。",
                    JSONObject()
                        .put("action", prop("string", "操作类型：play / pause / next / prev / seek"))
                        .put("progress_ms", prop("integer", "seek 时的目标毫秒进度")),
                    listOf("action")
                )
            )
            .put(
                tool(
                    "netease_search_songs",
                    "搜索网易云曲库，返回歌曲ID、歌名、歌手与时长。",
                    JSONObject()
                        .put("keyword", prop("string", "搜索关键词"))
                        .put("limit", prop("integer", "返回数量(1-20)，默认 6")),
                    listOf("keyword")
                )
            )
            .put(
                tool(
                    "netease_leave_room",
                    "离开或结束当前的网易云「一起听」房间。"
                )
            )
            .put(
                tool(
                    "xhs_status",
                    "查询小红书后台静默引擎的登录状态、昵称与账号信息。"
                )
            )
            .put(
                tool(
                    "xhs_explore",
                    "在后台静默刷取小红书推荐首页笔记列表（返回 note_id、标题、作者、点赞数、xsec_token 与链接）。",
                    JSONObject()
                        .put("limit", prop("integer", "返回笔记数量(1-20)，默认 10"))
                )
            )
            .put(
                tool(
                    "xhs_search",
                    "按关键词在小红书后台搜索笔记列表。",
                    JSONObject()
                        .put("keyword", prop("string", "搜索关键词"))
                        .put("limit", prop("integer", "返回数量(1-20)，默认 10")),
                    listOf("keyword")
                )
            )
            .put(
                tool(
                    "xhs_get_note",
                    "读取指定小红书笔记的正文内容、作者与热门评论列表。",
                    JSONObject()
                        .put("note_id", prop("string", "笔记 ID 或完整笔记 URL"))
                        .put("xsec_token", prop("string", "可选：列表接口返回的 xsec_token，传入可避免风控拦截")),
                    listOf("note_id")
                )
            )
            .put(
                tool(
                    "xhs_interact",
                    "对指定小红书笔记执行静默点赞和/或发表评论。",
                    JSONObject()
                        .put("note_id", prop("string", "笔记 ID 或完整笔记 URL"))
                        .put("xsec_token", prop("string", "可选：xsec_token"))
                        .put("like", prop("boolean", "是否点赞，默认 false"))
                        .put("comment", prop("string", "可选：要发表的评论文本")),
                    listOf("note_id")
                )
            )
            .put(
                tool(
                    "xhs_publish_note",
                    "通过小红书创作服务平台后台静默发布图文笔记；未传图片路径时自动生成极简文字卡片图。",
                    JSONObject()
                        .put("title", prop("string", "笔记标题（最多20字）"))
                        .put("content", prop("string", "笔记正文内容"))
                        .put(
                            "tags",
                            JSONObject()
                                .put("type", "array")
                                .put("description", "可选话题标签列表（不带#）")
                                .put("items", JSONObject().put("type", "string"))
                        )
                        .put("image_path", prop("string", "可选：本机图片绝对路径；留空则自动生成文字卡片图")),
                    listOf("title", "content")
                )
            )
            .put(
                tool(
                    "xhs_get_messages",
                    "读取小红书私信会话列表、指定联系人的聊天内容，并自动提取私信里分享的笔记 ID 与链接（可接着调 xhs_get_note 查看全文）。",
                    JSONObject()
                        .put("contact", prop("string", "可选：联系人昵称关键词，传入则打开对应对话读取消息与分享笔记"))
                        .put("limit", prop("integer", "返回条目数量(1-30)，默认 15"))
                )
            )
            .put(
                tool(
                    "xhs_send_message",
                    "在小红书后台私信中向指定联系人回复一条文本消息。",
                    JSONObject()
                        .put("contact", prop("string", "联系人昵称关键词"))
                        .put("message", prop("string", "要发送的私信内容")),
                    listOf("contact", "message")
                )
            )
            .put(
                tool(
                    "send_email",
                    "通过已配置的 163 SMTP 发送一封邮件。",
                    JSONObject()
                        .put("to", prop("string", "收件人邮箱地址"))
                        .put("subject", prop("string", "邮件主题"))
                        .put("body", prop("string", "邮件正文"))
                        .put("html", prop("boolean", "是否为 HTML 正文，默认 false")),
                    listOf("to", "subject", "body")
                )
            )
            .put(
                tool(
                    "read_emails",
                    "通过已配置的 163 IMAP 读取收件箱邮件列表。",
                    JSONObject()
                        .put("folder", prop("string", "文件夹名，默认 INBOX"))
                        .put("limit", prop("integer", "返回数量(1-30)，默认 10"))
                        .put("unreadOnly", prop("boolean", "是否仅未读，默认 false"))
                )
            )
            .put(
                tool(
                    "search_emails",
                    "按关键词在 163 IMAP 邮箱中搜索邮件。",
                    JSONObject()
                        .put("query", prop("string", "搜索关键词"))
                        .put("folder", prop("string", "文件夹名，默认 INBOX"))
                        .put("limit", prop("integer", "返回数量(1-30)，默认 10")),
                    listOf("query")
                )
            )
            .put(
                tool(
                    "reply_email",
                    "根据 messageId 回复一封邮件。",
                    JSONObject()
                        .put("messageId", prop("string", "邮件 ID"))
                        .put("body", prop("string", "回复正文"))
                        .put("html", prop("boolean", "是否为 HTML 正文，默认 false")),
                    listOf("messageId", "body")
                )
            )
            .put(
                tool(
                    "delete_email",
                    "根据 messageId 删除一封邮件。",
                    JSONObject()
                        .put("messageId", prop("string", "邮件 ID"))
                        .put("folder", prop("string", "文件夹名，默认 INBOX")),
                    listOf("messageId")
                )
            )
            .put(
                tool(
                    "fenhin_status",
                    "查询分欣三代远程控制当前档位与桥接连接状态。"
                )
            )
            .put(
                tool(
                    "fenhin_control",
                    "控制分欣三代档位（模式/伸缩/震动/吮吸/加热），未填的参数保持不变。",
                    JSONObject()
                        .put("room", prop("string", "可选：房间码"))
                        .put("mode", prop("integer", "节奏模式(0-10)"))
                        .put("thrust", prop("integer", "伸缩强度(0-10)"))
                        .put("vibrate", prop("integer", "震动强度(0-10)"))
                        .put("suck", prop("integer", "吮吸强度(0-10)"))
                        .put("heater", prop("boolean", "是否开启加热"))
                )
            )
            .put(
                tool(
                    "fenhin_stop",
                    "一键停止分欣三代所有输出（归零）。"
                )
            )
    }
}
