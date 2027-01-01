package com.screenmate.app.mcp

import android.app.Activity
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.screenmate.app.ai.VisionClient
import com.screenmate.app.capture.ScreenCaptureManager
import com.screenmate.app.capture.TaskNotificationHelper
import com.screenmate.app.data.AppStore
import com.screenmate.app.data.CaptureEntry
import com.screenmate.app.data.DanmakuEntry
import com.screenmate.app.data.GuidedStep
import com.screenmate.app.data.GuidedTask
import com.screenmate.app.data.WatchSession
import com.screenmate.app.email.Mail163Client
import com.screenmate.app.fenhin.FenhinClient
import com.screenmate.app.music.NeteaseListenManager
import com.screenmate.app.overlay.OverlayDanmakuController
import com.screenmate.app.xhs.XhsWebAgent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class ScreenMateService : Service(), McpBridge {

    companion object {
        const val ACTION_START_SERVER = "com.screenmate.app.START_SERVER"
        const val ACTION_STOP_SERVER = "com.screenmate.app.STOP_SERVER"
        const val ACTION_SET_PROJECTION = "com.screenmate.app.SET_PROJECTION"
        const val ACTION_START_WATCH_LOCAL = "com.screenmate.app.START_WATCH_LOCAL"
        const val ACTION_STOP_WATCH_LOCAL = "com.screenmate.app.STOP_WATCH_LOCAL"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_DURATION_MIN = "duration_min"
        const val EXTRA_CONTEXT_BRIEF = "context_brief"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var captureManager: ScreenCaptureManager
    private lateinit var overlayController: OverlayDanmakuController
    private lateinit var mcpServer: LocalMcpServer
    private lateinit var neteaseManager: NeteaseListenManager
    private lateinit var xhsAgent: XhsWebAgent
    private var watchJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        AppStore.init(this)
        TaskNotificationHelper.ensureChannels(this)
        captureManager = ScreenCaptureManager(this)
        overlayController = OverlayDanmakuController(
            context = this,
            onSendReply = { text -> handleUserDanmakuReply(text) },
            onCaptureClick = { captureForActiveTask("悬浮横幅截屏") },
            onNextStepClick = { advanceGuidedTask() },
            onDoneTaskClick = { endGuidedTask(null, false) },
            onStopWatchClick = { stopWatchSession() }
        )
        neteaseManager = NeteaseListenManager(this, scope)
        neteaseManager.refreshRuntimeStatus()
        if (AppStore.settings.value.neteaseCookie.isNotBlank()) {
            neteaseManager.startHeartbeatLoop()
        }
        xhsAgent = XhsWebAgent(this)
        if (AppStore.settings.value.xhsCookie.isNotBlank()) {
            AppStore.updateRuntime {
                it.copy(
                    xhsLoggedIn = true,
                    xhsNickname = AppStore.settings.value.xhsNickname,
                    xhsStatus = "已登录"
                )
            }
        }
        mcpServer = LocalMcpServer(this)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val port = AppStore.settings.value.mcpPort
        startForegroundCompat(port, false)

        when (intent?.action) {
            ACTION_START_SERVER, null -> {
                mcpServer.start(port)
            }
            ACTION_STOP_SERVER -> {
                stopWatchSession()
                captureManager.stop()
                mcpServer.stop()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_SET_PROJECTION -> {
                val code = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                @Suppress("DEPRECATION")
                val data = intent.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
                if (code == Activity.RESULT_OK && data != null) {
                    startForegroundCompat(port, true)
                    captureManager.startProjection(code, data)
                }
                if (!AppStore.runtime.value.mcpRunning) {
                    mcpServer.start(port)
                }
            }
            ACTION_START_WATCH_LOCAL -> {
                val minutes = intent.getIntExtra(EXTRA_DURATION_MIN, 30)
                val brief = intent.getStringExtra(EXTRA_CONTEXT_BRIEF) ?: ""
                startWatchSession(minutes, null, brief, 12)
            }
            ACTION_STOP_WATCH_LOCAL -> {
                stopWatchSession()
            }
            TaskNotificationHelper.ACTION_CAPTURE -> {
                captureForActiveTask("横幅按钮截屏")
            }
            TaskNotificationHelper.ACTION_NEXT_STEP -> {
                advanceGuidedTask()
            }
            TaskNotificationHelper.ACTION_DONE -> {
                endGuidedTask(null, false)
            }
        }
        return START_STICKY
    }

    private fun startForegroundCompat(port: Int, withProjection: Boolean) {
        val watchActive = AppStore.activeWatchId?.let { AppStore.watchSessions[it]?.status == "running" } == true
        val notif = TaskNotificationHelper.buildServiceNotification(this, port, watchActive)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val fgsType = if (withProjection || captureManager.isReady) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                } else {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                }
            } else {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                } else {
                    0
                }
            }
            if (fgsType != 0) {
                startForeground(TaskNotificationHelper.NOTIF_SERVICE_ID, notif, fgsType)
                return
            }
        }
        startForeground(TaskNotificationHelper.NOTIF_SERVICE_ID, notif)
    }

    private fun captureForActiveTask(label: String) {
        scope.launch {
            val jpeg = captureManager.captureJpeg()
            if (jpeg == null) {
                AppStore.updateRuntime { it.copy(statusLog = "截屏失败：请先开启录屏权限") }
                return@launch
            }
            val file = captureManager.saveJpegToCache("task", jpeg)
            val tid = AppStore.latestTaskId
            val task = tid?.let { AppStore.tasks[it] }
            if (task != null) {
                task.captures.add(CaptureEntry(task.currentStepIndex, label, file.absolutePath))
                AppStore.updateRuntime { it.copy(statusLog = "已保存途中截屏 (${task.captures.size} 张)") }
            } else {
                AppStore.updateRuntime { it.copy(statusLog = "已保存单张截屏") }
            }
            AppStore.refreshSnapshots()
        }
    }

    private fun advanceGuidedTask() {
        val tid = AppStore.latestTaskId ?: return
        val task = AppStore.tasks[tid] ?: return
        val currentStep = task.steps.getOrNull(task.currentStepIndex)
        if (currentStep?.captureOnDone == true) {
            captureForActiveTask("步骤 ${task.currentStepIndex + 1} 完成截屏")
        }
        val updated = task.copy(currentStepIndex = task.currentStepIndex + 1)
        AppStore.tasks[tid] = updated
        TaskNotificationHelper.showGuidedStepBanner(this, updated)
        showGuidedOverlayBanner(updated)
        AppStore.refreshSnapshots()
    }

    private fun showGuidedOverlayBanner(task: GuidedTask) {
        val step = task.steps.getOrNull(task.currentStepIndex)
        val title = if (step != null) {
            "${task.title} (${task.currentStepIndex + 1}/${task.steps.size})"
        } else {
            "${task.title} · 已完成"
        }
        val msg = step?.instruction ?: task.returnHint
        val nextLabel = if (step != null && task.currentStepIndex < task.steps.lastIndex) {
            step.buttonLabel.ifBlank { "下一步" }
        } else null
        overlayController.showOverlayBanner(
            title = title,
            message = msg,
            showCapture = true,
            nextLabel = nextLabel,
            showDone = true,
            autoDismissMs = if (step == null) 4500L else 0L
        )
    }

    override fun getStatusJson(): JSONObject {
        val s = AppStore.settings.value
        val r = AppStore.runtime.value
        val preset = AppStore.getActivePreset()
        val activeTask = AppStore.latestTaskId?.let { AppStore.tasks[it] }
        val activeWatch = AppStore.activeWatchId?.let { AppStore.watchSessions[it] }
        val rem = if (activeWatch != null && activeWatch.status == "running") {
            ((activeWatch.endsAt - System.currentTimeMillis() / 1000L).coerceAtLeast(0L)).toInt()
        } else 0
        return JSONObject()
            .put(
                "permissions",
                JSONObject()
                    .put("screen_capture", captureManager.isReady)
                    .put("overlay", overlayController.canDraw())
                    .put("notifications", r.hasNotificationPermission)
            )
            .put("active_preset", JSONObject().put("id", preset.id).put("name", preset.name))
            .put("mcp_port", s.mcpPort)
            .put(
                "mode1_guided_task",
                JSONObject()
                    .put("active", activeTask?.status == "running")
                    .put("task_id", activeTask?.taskId ?: JSONObject.NULL)
                    .put("title", activeTask?.title ?: JSONObject.NULL)
                    .put("captures_count", activeTask?.captures?.size ?: 0)
            )
            .put(
                "mode2_watch_danmaku",
                JSONObject()
                    .put("active", activeWatch?.status == "running" && rem > 0)
                    .put("session_id", activeWatch?.sessionId ?: JSONObject.NULL)
                    .put("remaining_seconds", rem)
                    .put("danmaku_count", activeWatch?.timeline?.size ?: 0)
            )
    }

    override fun captureNow(note: String): Pair<JSONObject, ByteArray?> {
        val jpeg = captureManager.captureJpeg()
        if (jpeg == null) {
            return JSONObject()
                .put("ok", false)
                .put("error", "screen_capture_not_ready")
                .put("hint", "请先在 ScreenMate 首页开启录屏权限") to null
        }
        val saved = captureManager.saveJpegToCache("now", jpeg)
        return JSONObject()
            .put("ok", true)
            .put("note", note)
            .put("captured_at", System.currentTimeMillis() / 1000L)
            .put("saved_file", saved.name) to jpeg
    }

    override fun startGuidedTask(
        title: String,
        targetApp: String,
        steps: List<GuidedStep>,
        returnHint: String
    ): JSONObject {
        val task = GuidedTask(
            title = title,
            targetApp = targetApp,
            steps = steps,
            returnHint = returnHint
        )
        AppStore.tasks[task.taskId] = task
        AppStore.latestTaskId = task.taskId
        TaskNotificationHelper.showGuidedStepBanner(this, task)
        showGuidedOverlayBanner(task)
        AppStore.updateRuntime { it.copy(statusLog = "模式一任务已启动：$title") }
        AppStore.refreshSnapshots()
        return JSONObject()
            .put("ok", true)
            .put("task_id", task.taskId)
            .put("title", title)
            .put("steps_count", steps.size)
            .put("banner_sent", true)
    }

    override fun pushBanner(
        title: String,
        message: String,
        captureAction: Boolean,
        doneAction: Boolean
    ): JSONObject {
        val tid = AppStore.latestTaskId
        tid?.let { AppStore.tasks[it]?.banners?.add("$title: $message") }
        TaskNotificationHelper.showCustomBanner(this, title, message, captureAction, doneAction)
        overlayController.showOverlayBanner(
            title = title,
            message = message,
            showCapture = captureAction,
            nextLabel = null,
            showDone = doneAction,
            autoDismissMs = 6000L
        )
        AppStore.updateRuntime { it.copy(statusLog = "已发送横幅：$title") }
        return JSONObject()
            .put("ok", true)
            .put("task_id", tid ?: JSONObject.NULL)
            .put("banner_sent", true)
    }

    override fun getTaskCaptures(
        taskId: String?,
        includeImages: Boolean,
        maxImages: Int
    ): Pair<JSONObject, List<File>> {
        val tid = taskId ?: AppStore.latestTaskId
        val task = tid?.let { AppStore.tasks[it] }
            ?: return JSONObject().put("ok", false).put("error", "no_task_found") to emptyList()
        val selected = task.captures.takeLast(maxImages)
        val arr = JSONArray()
        val files = mutableListOf<File>()
        selected.forEach { c ->
            arr.put(
                JSONObject()
                    .put("step_index", c.stepIndex)
                    .put("label", c.label)
                    .put("captured_at", c.capturedAt)
            )
            files.add(File(c.filePath))
        }
        val meta = JSONObject()
            .put("ok", true)
            .put("task_id", task.taskId)
            .put("title", task.title)
            .put("status", task.status)
            .put("captures_count", selected.size)
            .put("captures", arr)
        return meta to files
    }

    override fun endGuidedTask(taskId: String?, clearCaptures: Boolean): JSONObject {
        val tid = taskId ?: AppStore.latestTaskId
        val task = tid?.let { AppStore.tasks[it] }
            ?: return JSONObject().put("ok", false).put("error", "no_task_found")
        val finished = task.copy(status = "finished")
        if (clearCaptures) {
            finished.captures.forEach { runCatching { File(it.filePath).delete() } }
            finished.captures.clear()
        }
        AppStore.tasks[task.taskId] = finished
        TaskNotificationHelper.cancelBanner(this)
        overlayController.hideOverlayBanner()
        AppStore.updateRuntime { it.copy(statusLog = "模式一任务已结束") }
        AppStore.refreshSnapshots()
        return JSONObject().put("ok", true).put("task_id", task.taskId).put("status", "finished")
    }

    override fun startWatchSession(
        durationMinutes: Int,
        presetId: String?,
        contextBrief: String,
        intervalSec: Int
    ): JSONObject {
        watchJob?.cancel()
        val settings = AppStore.settings.value
        val preset = AppStore.getActivePreset(presetId)
        val effectiveBrief = contextBrief.trim().ifBlank { settings.defaultContextBrief.trim() }
        if (contextBrief.isNotBlank() && contextBrief.trim() != settings.defaultContextBrief.trim()) {
            AppStore.saveSettings(this, settings.copy(defaultContextBrief = contextBrief.trim()))
        }
        val clampedMinutes = durationMinutes.coerceIn(1, 30)
        val clampedInterval = intervalSec.coerceIn(5, 60)
        val now = System.currentTimeMillis() / 1000L
        val session = WatchSession(
            presetId = preset.id,
            contextBrief = effectiveBrief,
            intervalSec = clampedInterval,
            durationMinutes = clampedMinutes,
            startedAt = now,
            endsAt = now + clampedMinutes * 60L,
            status = "running"
        )
        AppStore.watchSessions[session.sessionId] = session
        AppStore.activeWatchId = session.sessionId
        overlayController.showWatchOverlay()
        overlayController.pushDanmaku("陪看已开启 · 上限 ${clampedMinutes} 分钟")
        startForegroundCompat(AppStore.settings.value.mcpPort, captureManager.isReady)
        AppStore.updateRuntime { it.copy(statusLog = "模式二陪看中（${preset.name}）") }
        AppStore.refreshSnapshots()

        watchJob = scope.launch {
            while (isActive) {
                val rem = session.endsAt - System.currentTimeMillis() / 1000L
                if (rem <= 0L) {
                    stopWatchSession()
                    break
                }
                delay(clampedInterval * 1000L)
                if (session.status != "running") break
                val jpeg = captureManager.captureJpeg()
                val settings = AppStore.settings.value
                val activePreset = AppStore.getActivePreset(session.presetId)
                val reply = VisionClient.generateDanmaku(
                    api = settings.apiConfig,
                    preset = activePreset,
                    contextBrief = session.contextBrief,
                    recentTimeline = session.timeline,
                    imageJpeg = jpeg
                )
                if (!reply.isNullOrBlank()) {
                    val frameFile = jpeg?.let { captureManager.saveJpegToCache("watch", it) }
                    session.timeline.add(
                        DanmakuEntry(
                            role = "danmaku",
                            text = reply,
                            framePath = frameFile?.absolutePath
                        )
                    )
                    overlayController.pushDanmaku(reply, isUser = false)
                    AppStore.refreshSnapshots()
                }
            }
        }

        return JSONObject()
            .put("ok", true)
            .put("session_id", session.sessionId)
            .put("preset_id", preset.id)
            .put("duration_minutes", clampedMinutes)
            .put("overlay_started", overlayController.canDraw())
    }

    private fun handleUserDanmakuReply(text: String) {
        val sid = AppStore.activeWatchId ?: return
        val session = AppStore.watchSessions[sid] ?: return
        session.timeline.add(DanmakuEntry(role = "user", text = text))
        overlayController.pushDanmaku(text, isUser = true)
        AppStore.refreshSnapshots()

        scope.launch {
            val jpeg = captureManager.captureJpeg()
            val settings = AppStore.settings.value
            val activePreset = AppStore.getActivePreset(session.presetId)
            val res = VisionClient.generateDanmakuDetailed(
                api = settings.apiConfig,
                preset = activePreset,
                contextBrief = session.contextBrief,
                recentTimeline = session.timeline,
                imageJpeg = jpeg,
                userReply = text
            )
            val reply = when {
                !res.text.isNullOrBlank() -> res.text
                res.error == "not_configured" -> "（未配置视觉 API，请先在设置里填写）"
                else -> "（本次回复请求失败：${res.error ?: "网络波动"}）"
            }
            session.timeline.add(DanmakuEntry(role = "danmaku", text = reply))
            overlayController.pushDanmaku(reply, isUser = false)
            AppStore.refreshSnapshots()
        }
    }

    override fun getWatchStatus(): JSONObject {
        val sid = AppStore.activeWatchId
        val s = sid?.let { AppStore.watchSessions[it] } ?: return JSONObject().put("active", false)
        val rem = (s.endsAt - System.currentTimeMillis() / 1000L).coerceAtLeast(0L).toInt()
        if (rem == 0) s.status = "finished"
        return JSONObject()
            .put("active", s.status == "running")
            .put("session_id", s.sessionId)
            .put("remaining_seconds", rem)
            .put("danmaku_count", s.timeline.count { it.role == "danmaku" })
            .put("user_reply_count", s.timeline.count { it.role == "user" })
    }

    override fun stopWatchSession(): JSONObject {
        watchJob?.cancel()
        watchJob = null
        overlayController.hideWatchOverlay()
        val sid = AppStore.activeWatchId
        val s = sid?.let { AppStore.watchSessions[it] }
            ?: return JSONObject().put("ok", false).put("error", "no_active_watch")
        s.status = "finished"
        startForegroundCompat(AppStore.settings.value.mcpPort, captureManager.isReady)
        AppStore.updateRuntime { it.copy(statusLog = "模式二陪看已结束，可回主聊天拉取回放") }
        AppStore.refreshSnapshots()
        return JSONObject().put("ok", true).put("session_id", s.sessionId).put("status", "finished")
    }

    override fun getWatchRecap(
        sessionId: String?,
        includeKeyFrames: Boolean,
        clearAfterRead: Boolean
    ): Pair<JSONObject, List<File>> {
        val sid = sessionId ?: AppStore.activeWatchId
        val s = sid?.let { AppStore.watchSessions[it] }
            ?: return JSONObject().put("ok", false).put("error", "no_watch_found") to emptyList()
        val timelineArr = JSONArray()
        val frames = mutableListOf<File>()
        val allFrameFiles = mutableListOf<File>()
        s.timeline.forEach { entry ->
            timelineArr.put(
                JSONObject()
                    .put("role", entry.role)
                    .put("text", entry.text)
                    .put("at", entry.at)
            )
            if (!entry.framePath.isNullOrBlank()) {
                val f = File(entry.framePath)
                allFrameFiles.add(f)
                if (includeKeyFrames) {
                    frames.add(f)
                }
            }
        }
        val selectedFrames = frames.takeLast(3)
        val meta = JSONObject()
            .put("ok", true)
            .put("session_id", s.sessionId)
            .put("preset_id", s.presetId)
            .put("context_brief", s.contextBrief)
            .put("status", s.status)
            .put("cleared", clearAfterRead)
            .put("timeline", timelineArr)
        if (clearAfterRead) {
            val keepPaths = selectedFrames.map { it.absolutePath }.toSet()
            allFrameFiles.forEach { f ->
                if (f.absolutePath !in keepPaths) runCatching { f.delete() }
            }
            s.timeline.clear()
            if (s.status == "finished") {
                AppStore.watchSessions.remove(s.sessionId)
                if (AppStore.activeWatchId == s.sessionId) {
                    AppStore.activeWatchId = null
                }
            }
            AppStore.refreshSnapshots()
        }
        return meta to selectedFrames
    }

    override fun upsertPersonaPreset(
        presetId: String?,
        name: String,
        personaPrompt: String,
        activate: Boolean
    ): JSONObject {
        val current = AppStore.settings.value
        val targetId = presetId?.trim()?.ifBlank { null } ?: current.activePresetId
        val existing = current.presets.firstOrNull { it.id == targetId }
        val finalPreset = if (existing != null) {
            existing.copy(
                name = name.trim().ifBlank { existing.name },
                personaPrompt = personaPrompt.trim()
            )
        } else {
            com.screenmate.app.data.PersonaPreset(
                id = targetId.ifBlank { "slot_${java.util.UUID.randomUUID().toString().take(6)}" },
                name = name.trim().ifBlank { "AI 人设" },
                personaPrompt = personaPrompt.trim()
            )
        }
        val updatedList = if (existing != null) {
            current.presets.map { if (it.id == existing.id) finalPreset else it }
        } else {
            current.presets + finalPreset
        }
        val updated = current.copy(
            activePresetId = if (activate) finalPreset.id else current.activePresetId,
            presets = updatedList
        )
        AppStore.saveSettings(this, updated)
        AppStore.updateRuntime { it.copy(statusLog = "已更新人设槽位：${finalPreset.name}") }
        return JSONObject()
            .put("ok", true)
            .put("preset_id", finalPreset.id)
            .put("name", finalPreset.name)
            .put("activated", updated.activePresetId == finalPreset.id)
    }

    override fun setContextBrief(contextBrief: String): JSONObject {
        val clean = contextBrief.trim()
        val current = AppStore.settings.value
        AppStore.saveSettings(this, current.copy(defaultContextBrief = clean))
        AppStore.activeWatchId?.let { sid ->
            AppStore.watchSessions[sid]?.let { session ->
                if (session.status == "running") {
                    AppStore.watchSessions[sid] = session.copy(contextBrief = clean)
                    AppStore.refreshSnapshots()
                }
            }
        }
        AppStore.updateRuntime { it.copy(statusLog = "已更新当前聊天前情摘要") }
        return JSONObject()
            .put("ok", true)
            .put("context_brief", clean)
    }

    override fun promptStepAndWait(
        title: String,
        message: String,
        buttonLabel: String,
        timeoutSec: Int,
        captureOnConfirm: Boolean
    ): Pair<JSONObject, ByteArray?> {
        if (!overlayController.canDraw()) {
            return JSONObject()
                .put("ok", false)
                .put("error", "overlay_permission_missing")
                .put("hint", "请先在 ScreenMate 开启悬浮窗权限") to null
        }
        val latch = CountDownLatch(1)
        val decision = AtomicReference("timeout")

        AppStore.updateRuntime { it.copy(statusLog = "等待操作：$title") }
        overlayController.showInteractiveStepBanner(
            title = title,
            message = message,
            confirmLabel = buttonLabel,
            onConfirm = {
                decision.set("confirmed")
                latch.countDown()
            },
            onCancel = {
                decision.set("cancelled")
                latch.countDown()
            }
        )

        val completed = runCatching {
            latch.await(timeoutSec.toLong(), TimeUnit.SECONDS)
        }.getOrDefault(false)

        if (!completed) {
            overlayController.hideOverlayBanner()
            AppStore.updateRuntime { it.copy(statusLog = "等待超时：$title") }
            return JSONObject()
                .put("ok", false)
                .put("status", "timeout")
                .put("title", title) to null
        }

        val status = decision.get()
        if (status != "confirmed") {
            AppStore.updateRuntime { it.copy(statusLog = "已跳过：$title") }
            return JSONObject()
                .put("ok", true)
                .put("status", status)
                .put("title", title) to null
        }

        var jpeg: ByteArray? = null
        if (captureOnConfirm) {
            runCatching { Thread.sleep(220L) }
            jpeg = captureManager.captureJpeg()
            jpeg?.let { captureManager.saveJpegToCache("step", it) }
        }
        AppStore.updateRuntime { it.copy(statusLog = "已回传画面：$title") }
        val meta = JSONObject()
            .put("ok", true)
            .put("status", "confirmed")
            .put("title", title)
            .put("captured", jpeg != null)
            .put("captured_at", System.currentTimeMillis() / 1000L)
        return meta to jpeg
    }

    override fun neteaseGetStatus(includeLyrics: Boolean): JSONObject {
        return neteaseManager.getStatusJson(includeLyrics)
    }

    override fun neteaseCreateRoom(): JSONObject {
        return neteaseManager.createRoom()
    }

    override fun neteaseJoinRoom(inviteOrRoomId: String, inviterId: String): JSONObject {
        return neteaseManager.joinRoom(inviteOrRoomId, inviterId)
    }

    override fun neteasePlaySong(keyword: String, songId: Long, replaceQueue: Boolean): JSONObject {
        return neteaseManager.searchAndPlay(keyword, songId, replaceQueue)
    }

    override fun neteaseControl(action: String, progressMs: Long): JSONObject {
        return neteaseManager.controlPlayback(action, progressMs)
    }

    override fun neteaseSearchSongs(keyword: String, limit: Int): JSONObject {
        return neteaseManager.searchSongs(keyword, limit)
    }

    override fun neteaseLeaveRoom(): JSONObject {
        return neteaseManager.leaveRoom()
    }

    override fun xhsGetStatus(): JSONObject {
        return xhsAgent.refreshAccountStatus()
    }

    override fun xhsExplore(limit: Int): JSONObject {
        return xhsAgent.fetchExploreFeed(limit)
    }

    override fun xhsSearch(keyword: String, limit: Int): JSONObject {
        return xhsAgent.searchNotes(keyword, limit)
    }

    override fun xhsGetNote(noteIdOrUrl: String, xsecToken: String): JSONObject {
        return xhsAgent.getNoteDetail(noteIdOrUrl, xsecToken)
    }

    override fun xhsInteract(noteIdOrUrl: String, xsecToken: String, like: Boolean, comment: String): JSONObject {
        return xhsAgent.interactNote(noteIdOrUrl, xsecToken, like, comment)
    }

    override fun xhsPublishNote(title: String, content: String, tags: List<String>, imagePath: String): JSONObject {
        return xhsAgent.publishNote(title, content, tags, imagePath)
    }

    override fun xhsGetMessages(contact: String, limit: Int): JSONObject {
        return xhsAgent.getMessages(contact, limit)
    }

    override fun xhsSendMessage(contact: String, message: String): JSONObject {
        return xhsAgent.sendMessage(contact, message)
    }

    override fun sendEmail(to: String, subject: String, body: String, html: Boolean): JSONObject {
        return Mail163Client.sendEmail(to = to, subject = subject, body = body, html = html)
    }

    override fun readEmails(folder: String, limit: Int, unreadOnly: Boolean): JSONObject {
        return Mail163Client.readEmails(folder = folder, limit = limit, unreadOnly = unreadOnly)
    }

    override fun searchEmails(query: String, folder: String, limit: Int): JSONObject {
        return Mail163Client.readEmails(folder = folder, limit = limit, unreadOnly = false, query = query)
    }

    override fun replyEmail(messageId: String, body: String, html: Boolean): JSONObject {
        return Mail163Client.replyEmail(messageId = messageId, body = body, html = html)
    }

    override fun deleteEmail(messageId: String, folder: String): JSONObject {
        return Mail163Client.deleteEmail(messageId = messageId, folder = folder)
    }

    override fun fenhinStatus(): JSONObject {
        return FenhinClient.statusJson()
    }

    override fun fenhinControl(room: String, mode: Int?, thrust: Int?, vibrate: Int?, suck: Int?, heater: Boolean?): JSONObject {
        return FenhinClient.control(room = room, newMode = mode, thrust = thrust, vibrate = vibrate, suck = suck, heater = heater)
    }

    override fun fenhinStop(): JSONObject {
        return FenhinClient.stop()
    }

    override fun onDestroy() {
        watchJob?.cancel()
        neteaseManager.stopHeartbeatLoop()
        xhsAgent.destroy()
        overlayController.hideAll()
        captureManager.stop()
        mcpServer.stop()
        scope.cancel()
        super.onDestroy()
    }
}
