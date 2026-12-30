# ScreenMate Local MCP Protocol Specification (v1)

本地运行于 Android 前台服务（默认 `http://127.0.0.1:28765/mcp`），实现 MCP Streamable HTTP（JSON-RPC 2.0 over HTTP POST），供 Kelivo 或任意支持 HTTP MCP 的客户端直连。

## 安全与隐私边界
- 仅绑定 `127.0.0.1` 回环地址，不对外网暴露。
- 可选本地 Bearer Token 鉴权（在 App 设置页一键复制配置到 Kelivo）。
- 所有返回数据均不含用户填写的 API Key。
- 截图仅保存在 App 私有缓存目录，支持手动清空与会话过期自动清理。

## 工具清单

### 通用
1. `get_companion_status`
   - 返回权限状态（录屏、悬浮窗、通知）、当前激活人设槽位名（不含密钥）、模式一与模式二的运行状态。
2. `capture_now`
   - 立即截取当前屏幕一帧（需已授予录屏权限），可选是否缓存到最近截图池，直接返回 MCP `image` 内容块（JPEG base64）供模型直看。

### 模式一：分步横幅引导 + 途中截屏复盘
3. `start_guided_task`
   - 参数：`title`（任务标题）、`target_app`（可选目标应用名或包名）、`steps`（步骤数组：每步含 `instruction`、`capture_on_done`、`button_label`）、`return_hint`（完成后返回聊天提示）。
   - 效果：在 Android 端弹出高优先级横幅通知（Heads-up Notification），带「截屏」「下一步」「完成」动作按钮；每步完成或点截屏会把截图存入本次任务队列。
4. `push_banner`
   - 参数：`title`、`message`、`capture_action`（是否附带一键截屏按钮）、`done_action`（是否附带完成按钮）。
   - 效果：在任务进行中动态追加一条横幅指令。
5. `get_task_captures`
   - 参数：`task_id`（可选，默认最近一次任务）、`include_images`（默认 true）、`max_images`（默认 5，防上下文爆掉）。
   - 效果：返回任务每步的完成记录 + 途中截取的图片（以标准 MCP `image` block 返回），回到聊天框后即可直接看图讨论。
6. `end_guided_task`
   - 参数：`task_id`（可选）、`clear_captures`（默认 false）。
   - 效果：结束任务并收起通知栏常驻卡片。

### 模式二：30 分钟悬浮球看屏弹幕 + 气泡回复
7. `start_watch_session`
   - 参数：
     - `duration_minutes`（1~30，默认 30，硬上限 30）
     - `preset_id`（可选，指定 App 内已保存的固定人设槽位，不填用当前激活槽位）
     - `context_brief`（本次聊天前情摘要，与固定人设拼接，避免串味）
     - `danmaku_interval_sec`（默认 12 秒，看屏并决定是否飘弹幕的间隔）
   - 效果：启动悬浮球与弹幕层，由 App 内置视觉模型按固定人设 + `context_brief` 看屏飘弹幕；用户点击悬浮球可展开迷你气泡回复弹幕。
8. `get_watch_status`
   - 返回悬浮球会话是否进行中、剩余秒数、已发送弹幕数、用户回复数。
9. `stop_watch_session`
   - 手动结束当前悬浮球陪看并生成本场回放记录。
10. `get_watch_recap`
    - 参数：`session_id`（可选，默认最近一场）、`include_key_frames`（默认 false，最多 3 张）。
    - 效果：返回本场看屏时间、弹幕与用户回复的完整对话流水，供主聊天无缝衔接。
