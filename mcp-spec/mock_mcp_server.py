#!/usr/bin/env python3
"""
ScreenMate Local MCP Reference Server (Streamable HTTP / JSON-RPC 2.0)
Zero external dependencies. Used to verify exact MCP contract before porting to Android Kotlin.
"""

import base64
import json
import os
import time
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Any, Dict, List

PROTOCOL_VERSION = "2025-03-26"
SERVER_INFO = {"name": "screenmate-local-mcp", "version": "0.1.0"}

# 1x1 light mist PNG placeholder for protocol image-block verification
SAMPLE_PNG_B64 = (
    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+X2dIAAAAASUVORK5CYII="
)


class ScreenMateState:
    def __init__(self) -> None:
        self.permissions = {
            "screen_capture": True,
            "overlay": True,
            "notifications": True,
        }
        self.active_preset = "default_companion"
        self.presets = {
            "default_companion": {
                "name": "默认搭子",
                "persona_prompt": "你是用户的屏幕陪玩搭子，语气自然、简短吐槽。",
            }
        }
        self.tasks: Dict[str, Dict[str, Any]] = {}
        self.latest_task_id: str | None = None
        self.watch_sessions: Dict[str, Dict[str, Any]] = {}
        self.active_watch_id: str | None = None

    def get_status(self) -> Dict[str, Any]:
        active_task = self.tasks.get(self.latest_task_id) if self.latest_task_id else None
        active_watch = self.watch_sessions.get(self.active_watch_id) if self.active_watch_id else None
        remaining = 0
        if active_watch and active_watch["status"] == "running":
            remaining = max(0, int(active_watch["ends_at"] - time.time()))
            if remaining == 0:
                active_watch["status"] = "finished"
        return {
            "permissions": self.permissions,
            "active_preset": {
                "id": self.active_preset,
                "name": self.presets[self.active_preset]["name"],
            },
            "mode1_guided_task": {
                "active": bool(active_task and active_task["status"] == "running"),
                "task_id": active_task["task_id"] if active_task else None,
                "title": active_task["title"] if active_task else None,
                "captures_count": len(active_task["captures"]) if active_task else 0,
            },
            "mode2_watch_danmaku": {
                "active": bool(active_watch and active_watch["status"] == "running"),
                "session_id": active_watch["session_id"] if active_watch else None,
                "remaining_seconds": remaining,
                "danmaku_count": len(active_watch["timeline"]) if active_watch else 0,
            },
        }


STATE = ScreenMateState()

TOOLS: List[Dict[str, Any]] = [
    {
        "name": "get_companion_status",
        "description": "查看 ScreenMate 权限状态、当前固定人设槽位以及模式一/模式二运行状态。",
        "inputSchema": {"type": "object", "properties": {}},
    },
    {
        "name": "capture_now",
        "description": "立即截取当前手机屏幕一帧，以图片块返回供直接查看。",
        "inputSchema": {
            "type": "object",
            "properties": {
                "note": {"type": "string", "description": "可选截图备注"}
            },
        },
    },
    {
        "name": "start_guided_task",
        "description": "启动模式一：下发分步横幅通知，引导玩家切到目标应用完成步骤并途中截屏留存。",
        "inputSchema": {
            "type": "object",
            "properties": {
                "title": {"type": "string", "description": "任务标题"},
                "target_app": {"type": "string", "description": "建议切换的目标应用名或包名"},
                "steps": {
                    "type": "array",
                    "items": {
                        "type": "object",
                        "properties": {
                            "instruction": {"type": "string"},
                            "capture_on_done": {"type": "boolean"},
                            "button_label": {"type": "string"},
                        },
                        "required": ["instruction"],
                    },
                },
                "return_hint": {"type": "string", "description": "完成后引导返回聊天框的横幅文案"},
            },
            "required": ["title", "steps"],
        },
    },
    {
        "name": "push_banner",
        "description": "向模式一当前任务追加一条实时横幅通知，可附带一键截屏与完成按钮。",
        "inputSchema": {
            "type": "object",
            "properties": {
                "title": {"type": "string"},
                "message": {"type": "string"},
                "capture_action": {"type": "boolean"},
                "done_action": {"type": "boolean"},
            },
            "required": ["message"],
        },
    },
    {
        "name": "get_task_captures",
        "description": "玩家回到聊天框后，提取模式一途中保存的截图与步骤记录一起讨论。",
        "inputSchema": {
            "type": "object",
            "properties": {
                "task_id": {"type": "string"},
                "include_images": {"type": "boolean"},
                "max_images": {"type": "integer", "minimum": 1, "maximum": 10},
            },
        },
    },
    {
        "name": "end_guided_task",
        "description": "结束模式一分步任务并收起通知栏卡片。",
        "inputSchema": {
            "type": "object",
            "properties": {
                "task_id": {"type": "string"},
                "clear_captures": {"type": "boolean"},
            },
        },
    },
    {
        "name": "start_watch_session",
        "description": "启动模式二：挂起悬浮球看屏弹幕陪玩（上限 30 分钟），可注入本次聊天前情并沿用 App 内固定人设。",
        "inputSchema": {
            "type": "object",
            "properties": {
                "duration_minutes": {"type": "integer", "minimum": 1, "maximum": 30},
                "preset_id": {"type": "string"},
                "context_brief": {"type": "string", "description": "当前聊天前情摘要与梗"},
                "danmaku_interval_sec": {"type": "integer", "minimum": 5, "maximum": 60},
            },
        },
    },
    {
        "name": "get_watch_status",
        "description": "查看模式二悬浮球看屏剩余时间、已发弹幕数与玩家回复数。",
        "inputSchema": {"type": "object", "properties": {}},
    },
    {
        "name": "stop_watch_session",
        "description": "手动结束当前悬浮球看屏会话并结算回放记录。",
        "inputSchema": {"type": "object", "properties": {}},
    },
    {
        "name": "get_watch_recap",
        "description": "拉取最近一场模式二悬浮球看屏的弹幕与玩家气泡回复流水，无缝衔接回主聊天。",
        "inputSchema": {
            "type": "object",
            "properties": {
                "session_id": {"type": "string"},
                "include_key_frames": {"type": "boolean"},
            },
        },
    },
]


def ok_text(payload: Any) -> Dict[str, Any]:
    return {
        "content": [
            {"type": "text", "text": json.dumps(payload, ensure_ascii=False, indent=2)}
        ]
    }


def call_tool(name: str, args: Dict[str, Any]) -> Dict[str, Any]:
    if name == "get_companion_status":
        return ok_text(STATE.get_status())

    if name == "capture_now":
        note = args.get("note", "")
        return {
            "content": [
                {
                    "type": "text",
                    "text": json.dumps(
                        {"ok": True, "captured_at": int(time.time()), "note": note},
                        ensure_ascii=False,
                    ),
                },
                {"type": "image", "data": SAMPLE_PNG_B64, "mimeType": "image/png"},
            ]
        }

    if name == "start_guided_task":
        task_id = f"task_{uuid.uuid4().hex[:8]}"
        steps = args.get("steps", [])
        task = {
            "task_id": task_id,
            "title": args.get("title", "分步引导"),
            "target_app": args.get("target_app", ""),
            "steps": steps,
            "return_hint": args.get("return_hint", "完成后点通知回到聊天框一起看"),
            "status": "running",
            "created_at": int(time.time()),
            "banners": [],
            "captures": [
                {
                    "step_index": 0,
                    "label": "示例途中截屏",
                    "captured_at": int(time.time()),
                    "mimeType": "image/png",
                    "data": SAMPLE_PNG_B64,
                }
            ],
        }
        STATE.tasks[task_id] = task
        STATE.latest_task_id = task_id
        return ok_text(
            {
                "ok": True,
                "task_id": task_id,
                "title": task["title"],
                "steps_count": len(steps),
                "banner_sent": True,
            }
        )

    if name == "push_banner":
        tid = STATE.latest_task_id
        banner = {
            "title": args.get("title", "新提示"),
            "message": args.get("message", ""),
            "capture_action": args.get("capture_action", True),
            "done_action": args.get("done_action", False),
            "sent_at": int(time.time()),
        }
        if tid and tid in STATE.tasks:
            STATE.tasks[tid]["banners"].append(banner)
        return ok_text({"ok": True, "task_id": tid, "banner": banner})

    if name == "get_task_captures":
        tid = args.get("task_id") or STATE.latest_task_id
        if not tid or tid not in STATE.tasks:
            return ok_text({"ok": False, "error": "no_task_found"})
        task = STATE.tasks[tid]
        include_images = args.get("include_images", True)
        max_images = min(max(int(args.get("max_images", 5)), 1), 10)
        caps = task["captures"][:max_images]
        meta = {
            "ok": True,
            "task_id": tid,
            "title": task["title"],
            "status": task["status"],
            "captures": [
                {"step_index": c["step_index"], "label": c["label"], "captured_at": c["captured_at"]}
                for c in caps
            ],
        }
        content: List[Dict[str, Any]] = [
            {"type": "text", "text": json.dumps(meta, ensure_ascii=False, indent=2)}
        ]
        if include_images:
            for c in caps:
                content.append({"type": "image", "data": c["data"], "mimeType": c["mimeType"]})
        return {"content": content}

    if name == "end_guided_task":
        tid = args.get("task_id") or STATE.latest_task_id
        if not tid or tid not in STATE.tasks:
            return ok_text({"ok": False, "error": "no_task_found"})
        STATE.tasks[tid]["status"] = "finished"
        if args.get("clear_captures"):
            STATE.tasks[tid]["captures"] = []
        return ok_text({"ok": True, "task_id": tid, "status": "finished"})

    if name == "start_watch_session":
        duration = min(max(int(args.get("duration_minutes", 30)), 1), 30)
        preset_id = args.get("preset_id") or STATE.active_preset
        if preset_id not in STATE.presets:
            preset_id = STATE.active_preset
        sid = f"watch_{uuid.uuid4().hex[:8]}"
        now = time.time()
        session = {
            "session_id": sid,
            "preset_id": preset_id,
            "context_brief": args.get("context_brief", ""),
            "interval_sec": min(max(int(args.get("danmaku_interval_sec", 12)), 5), 60),
            "duration_minutes": duration,
            "started_at": int(now),
            "ends_at": now + duration * 60,
            "status": "running",
            "timeline": [
                {
                    "role": "danmaku",
                    "text": "弹幕层已挂起，准备边看边吐槽。",
                    "at": int(now),
                }
            ],
        }
        STATE.watch_sessions[sid] = session
        STATE.active_watch_id = sid
        return ok_text(
            {
                "ok": True,
                "session_id": sid,
                "duration_minutes": duration,
                "preset_id": preset_id,
                "overlay_started": True,
            }
        )

    if name == "get_watch_status":
        sid = STATE.active_watch_id
        if not sid or sid not in STATE.watch_sessions:
            return ok_text({"active": False})
        s = STATE.watch_sessions[sid]
        rem = max(0, int(s["ends_at"] - time.time()))
        if rem == 0:
            s["status"] = "finished"
        return ok_text(
            {
                "active": s["status"] == "running",
                "session_id": sid,
                "remaining_seconds": rem,
                "danmaku_count": sum(1 for x in s["timeline"] if x["role"] == "danmaku"),
                "user_reply_count": sum(1 for x in s["timeline"] if x["role"] == "user"),
            }
        )

    if name == "stop_watch_session":
        sid = STATE.active_watch_id
        if not sid or sid not in STATE.watch_sessions:
            return ok_text({"ok": False, "error": "no_active_watch"})
        STATE.watch_sessions[sid]["status"] = "finished"
        return ok_text({"ok": True, "session_id": sid, "status": "finished"})

    if name == "get_watch_recap":
        sid = args.get("session_id") or STATE.active_watch_id
        if not sid or sid not in STATE.watch_sessions:
            return ok_text({"ok": False, "error": "no_watch_found"})
        s = STATE.watch_sessions[sid]
        return ok_text(
            {
                "ok": True,
                "session_id": sid,
                "preset_id": s["preset_id"],
                "context_brief": s["context_brief"],
                "status": s["status"],
                "timeline": s["timeline"],
            }
        )

    return {"isError": True, "content": [{"type": "text", "text": f"Unknown tool: {name}"}]}


class McpHandler(BaseHTTPRequestHandler):
    token = os.environ.get("SCREENMATE_TOKEN", "")

    def log_message(self, format: str, *args: Any) -> None:
        pass

    def _send_json(self, code: int, body: Dict[str, Any]) -> None:
        raw = json.dumps(body, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def do_GET(self) -> None:
        if self.path == "/health":
            self._send_json(200, {"ok": True, "service": SERVER_INFO})
            return
        self._send_json(404, {"error": "not_found"})

    def do_POST(self) -> None:
        if self.path != "/mcp":
            self._send_json(404, {"error": "not_found"})
            return

        if self.token:
            auth = self.headers.get("Authorization", "")
            if auth != f"Bearer {self.token}":
                self._send_json(401, {"error": "unauthorized"})
                return

        length = int(self.headers.get("Content-Length", "0"))
        raw = self.rfile.read(length)
        try:
            req = json.loads(raw.decode("utf-8"))
        except Exception:
            self._send_json(
                400,
                {"jsonrpc": "2.0", "id": None, "error": {"code": -32700, "message": "Parse error"}},
            )
            return

        req_id = req.get("id")
        method = req.get("method", "")
        params = req.get("params") or {}

        if method == "notifications/initialized":
            self.send_response(202)
            self.end_headers()
            return

        if method == "initialize":
            self._send_json(
                200,
                {
                    "jsonrpc": "2.0",
                    "id": req_id,
                    "result": {
                        "protocolVersion": PROTOCOL_VERSION,
                        "capabilities": {"tools": {"listChanged": False}},
                        "serverInfo": SERVER_INFO,
                    },
                },
            )
            return

        if method == "ping":
            self._send_json(200, {"jsonrpc": "2.0", "id": req_id, "result": {}})
            return

        if method == "tools/list":
            self._send_json(200, {"jsonrpc": "2.0", "id": req_id, "result": {"tools": TOOLS}})
            return

        if method == "tools/call":
            tool_name = params.get("name", "")
            arguments = params.get("arguments") or {}
            result = call_tool(tool_name, arguments)
            self._send_json(200, {"jsonrpc": "2.0", "id": req_id, "result": result})
            return

        self._send_json(
            200,
            {
                "jsonrpc": "2.0",
                "id": req_id,
                "error": {"code": -32601, "message": f"Method not found: {method}"},
            },
        )


def run(host: str = "127.0.0.1", port: int = 28765) -> None:
    httpd = ThreadingHTTPServer((host, port), McpHandler)
    print(f"ScreenMate MCP listening on http://{host}:{port}/mcp", flush=True)
    httpd.serve_forever()


if __name__ == "__main__":
    run(port=int(os.environ.get("PORT", "28765")))
