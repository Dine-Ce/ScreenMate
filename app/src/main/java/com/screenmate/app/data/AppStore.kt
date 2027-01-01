package com.screenmate.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class PersonaPreset(
    val id: String = UUID.randomUUID().toString().take(8),
    val name: String = "默认搭子",
    val personaPrompt: String = "你是用户的屏幕陪玩搭子，语气自然、简短吐槽，每次回复不超过25个字。"
)

data class ApiConfig(
    val baseUrl: String = "https://api.openai.com/v1",
    val apiKey: String = "",
    val model: String = "gpt-4o-mini"
)

data class GuidedStep(
    val instruction: String,
    val captureOnDone: Boolean = true,
    val buttonLabel: String = "下一步"
)

data class CaptureEntry(
    val stepIndex: Int,
    val label: String,
    val filePath: String,
    val capturedAt: Long = System.currentTimeMillis() / 1000L
)

data class GuidedTask(
    val taskId: String = "task_${UUID.randomUUID().toString().replace("-", "").take(8)}",
    val title: String,
    val targetApp: String = "",
    val steps: List<GuidedStep> = emptyList(),
    val returnHint: String = "完成后返回聊天框一起看",
    val currentStepIndex: Int = 0,
    val status: String = "running",
    val createdAt: Long = System.currentTimeMillis() / 1000L,
    val captures: MutableList<CaptureEntry> = mutableListOf(),
    val banners: MutableList<String> = mutableListOf()
)

data class DanmakuEntry(
    val role: String, // "danmaku" or "user"
    val text: String,
    val at: Long = System.currentTimeMillis() / 1000L,
    val framePath: String? = null
)

data class WatchSession(
    val sessionId: String = "watch_${UUID.randomUUID().toString().replace("-", "").take(8)}",
    val presetId: String,
    val contextBrief: String = "",
    val intervalSec: Int = 12,
    val durationMinutes: Int = 30,
    val startedAt: Long = System.currentTimeMillis() / 1000L,
    val endsAt: Long = System.currentTimeMillis() / 1000L + 30 * 60L,
    var status: String = "running",
    val timeline: MutableList<DanmakuEntry> = mutableListOf()
)

data class AppSettings(
    val darkTheme: Boolean = false,
    val customWallpaperPath: String? = null,
    val customIconPath: String? = null,
    val mcpPort: Int = 28765,
    val mcpToken: String = "",
    val activePresetId: String = "default_companion",
    val defaultContextBrief: String = "",
    val presets: List<PersonaPreset> = listOf(
        PersonaPreset(
            id = "default_companion",
            name = "默认搭子",
            personaPrompt = "你是用户的屏幕陪玩搭子，语气自然轻松，擅长简短精准地吐槽屏幕上的内容，每次发言尽量不超过25个字。"
        )
    ),
    val apiConfig: ApiConfig = ApiConfig(),
    val neteaseCookie: String = "",
    val neteaseUserId: Long = 0L,
    val neteaseNickname: String = "",
    val xhsCookie: String = "",
    val xhsUserId: String = "",
    val xhsNickname: String = "",
    val xhsRedId: String = "",
    val emailAddress: String = "",
    val emailAuthCode: String = "",
    val emailSmtpHost: String = "smtp.163.com",
    val emailSmtpPort: Int = 465,
    val emailImapHost: String = "imap.163.com",
    val emailImapPort: Int = 993,
    val fenhinBridgeUrl: String = "",
    val fenhinRoomCode: String = ""
)

data class RuntimeSnapshot(
    val mcpRunning: Boolean = false,
    val hasProjectionPermission: Boolean = false,
    val hasOverlayPermission: Boolean = false,
    val hasNotificationPermission: Boolean = false,
    val activeTask: GuidedTask? = null,
    val activeWatch: WatchSession? = null,
    val latestDanmaku: List<DanmakuEntry> = emptyList(),
    val neteaseLoggedIn: Boolean = false,
    val neteaseNickname: String = "",
    val neteaseRoomId: String = "",
    val neteaseRoomStatus: String = "未登录",
    val xhsLoggedIn: Boolean = false,
    val xhsNickname: String = "",
    val xhsStatus: String = "未登录",
    val fenhinStatus: String = "未连接",
    val statusLog: String = "就绪"
)

object AppStore {
    private const val PREFS_NAME = "screenmate_prefs"
    private const val KEY_SETTINGS = "settings_json"

    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _runtime = MutableStateFlow(RuntimeSnapshot())
    val runtime: StateFlow<RuntimeSnapshot> = _runtime.asStateFlow()

    val tasks = LinkedHashMap<String, GuidedTask>()
    var latestTaskId: String? = null

    val watchSessions = LinkedHashMap<String, WatchSession>()
    var activeWatchId: String? = null

    fun init(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_SETTINGS, null) ?: return
        runCatching {
            val obj = JSONObject(raw)
            val presetsArr = obj.optJSONArray("presets") ?: JSONArray()
            val presets = mutableListOf<PersonaPreset>()
            for (i in 0 until presetsArr.length()) {
                val p = presetsArr.getJSONObject(i)
                presets.add(
                    PersonaPreset(
                        id = p.optString("id", "preset_$i"),
                        name = p.optString("name", "槽位 ${i + 1}"),
                        personaPrompt = p.optString("personaPrompt", "")
                    )
                )
            }
            if (presets.isEmpty()) {
                presets.add(PersonaPreset(id = "default_companion"))
            }
            val apiObj = obj.optJSONObject("apiConfig") ?: JSONObject()
            _settings.value = AppSettings(
                darkTheme = obj.optBoolean("darkTheme", false),
                customWallpaperPath = obj.optString("customWallpaperPath", "").ifBlank { null },
                customIconPath = obj.optString("customIconPath", "").ifBlank { null },
                mcpPort = obj.optInt("mcpPort", 28765),
                mcpToken = obj.optString("mcpToken", ""),
                activePresetId = obj.optString("activePresetId", presets.first().id),
                defaultContextBrief = obj.optString("defaultContextBrief", ""),
                presets = presets,
                apiConfig = ApiConfig(
                    baseUrl = apiObj.optString("baseUrl", "https://api.openai.com/v1"),
                    apiKey = apiObj.optString("apiKey", ""),
                    model = apiObj.optString("model", "gpt-4o-mini")
                ),
                neteaseCookie = obj.optString("neteaseCookie", ""),
                neteaseUserId = obj.optLong("neteaseUserId", 0L),
                neteaseNickname = obj.optString("neteaseNickname", ""),
                xhsCookie = obj.optString("xhsCookie", ""),
                xhsUserId = obj.optString("xhsUserId", ""),
                xhsNickname = obj.optString("xhsNickname", ""),
                xhsRedId = obj.optString("xhsRedId", ""),
                emailAddress = obj.optString("emailAddress", ""),
                emailAuthCode = obj.optString("emailAuthCode", ""),
                emailSmtpHost = obj.optString("emailSmtpHost", "smtp.163.com"),
                emailSmtpPort = obj.optInt("emailSmtpPort", 465),
                emailImapHost = obj.optString("emailImapHost", "imap.163.com"),
                emailImapPort = obj.optInt("emailImapPort", 993),
                fenhinBridgeUrl = obj.optString("fenhinBridgeUrl", ""),
                fenhinRoomCode = obj.optString("fenhinRoomCode", "")
            )
        }
    }

    fun saveSettings(context: Context, updated: AppSettings) {
        _settings.value = updated
        val presetsArr = JSONArray()
        updated.presets.forEach { p ->
            presetsArr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("personaPrompt", p.personaPrompt)
            )
        }
        val obj = JSONObject()
            .put("darkTheme", updated.darkTheme)
            .put("customWallpaperPath", updated.customWallpaperPath ?: "")
            .put("customIconPath", updated.customIconPath ?: "")
            .put("mcpPort", updated.mcpPort)
            .put("mcpToken", updated.mcpToken)
            .put("activePresetId", updated.activePresetId)
            .put("defaultContextBrief", updated.defaultContextBrief)
            .put("presets", presetsArr)
            .put(
                "apiConfig",
                JSONObject()
                    .put("baseUrl", updated.apiConfig.baseUrl)
                    .put("apiKey", updated.apiConfig.apiKey)
                    .put("model", updated.apiConfig.model)
            )
            .put("neteaseCookie", updated.neteaseCookie)
            .put("neteaseUserId", updated.neteaseUserId)
            .put("neteaseNickname", updated.neteaseNickname)
            .put("xhsCookie", updated.xhsCookie)
            .put("xhsUserId", updated.xhsUserId)
            .put("xhsNickname", updated.xhsNickname)
            .put("xhsRedId", updated.xhsRedId)
            .put("emailAddress", updated.emailAddress)
            .put("emailAuthCode", updated.emailAuthCode)
            .put("emailSmtpHost", updated.emailSmtpHost)
            .put("emailSmtpPort", updated.emailSmtpPort)
            .put("emailImapHost", updated.emailImapHost)
            .put("emailImapPort", updated.emailImapPort)
            .put("fenhinBridgeUrl", updated.fenhinBridgeUrl)
            .put("fenhinRoomCode", updated.fenhinRoomCode)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SETTINGS, obj.toString())
            .apply()
    }

    fun getActivePreset(presetId: String? = null): PersonaPreset {
        val s = _settings.value
        if (!presetId.isNullOrBlank()) {
            s.presets.firstOrNull { it.id == presetId }?.let { return it }
        }
        return s.presets.firstOrNull { it.id == s.activePresetId } ?: s.presets.first()
    }

    fun updateRuntime(transform: (RuntimeSnapshot) -> RuntimeSnapshot) {
        _runtime.value = transform(_runtime.value)
    }

    fun refreshSnapshots() {
        val activeTask = latestTaskId?.let { tasks[it] }
        val activeWatch = activeWatchId?.let { watchSessions[it] }
        _runtime.value = _runtime.value.copy(
            activeTask = activeTask?.copy(captures = activeTask.captures.toMutableList()),
            activeWatch = activeWatch?.copy(timeline = activeWatch.timeline.toMutableList()),
            latestDanmaku = activeWatch?.timeline?.takeLast(12)?.toList() ?: emptyList()
        )
    }

    fun capturesDir(context: Context): File {
        return File(context.cacheDir, "captures").apply { mkdirs() }
    }

    fun clearAllCaptures(context: Context) {
        capturesDir(context).listFiles()?.forEach { it.delete() }
        tasks.values.forEach { it.captures.clear() }
        refreshSnapshots()
    }
}
