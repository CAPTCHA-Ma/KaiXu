"""KaiXu 演示端：极简拟真微信群聊客户端（纯标准库 tkinter，免安装依赖）。

双层隔离：
1. state/chat-server-state.json：模拟微信服务端状态（全部群与消息），KaiXu 不读取。
2. snapshot/demo-wechat-export.json：仅投影当前登录账号可见的群与消息（kaixu-wechat-v1）。
"""

from __future__ import annotations

import argparse
import hashlib
import json
import mimetypes
import os
import pathlib
import shutil
import tkinter as tk
from datetime import datetime, timedelta, timezone
from tkinter import filedialog, messagebox, ttk
import uuid

SHANGHAI = timezone(timedelta(hours=8))
BASE_DIR = pathlib.Path(__file__).resolve().parent
STATE_DIR = BASE_DIR / "state"
SNAPSHOT_DIR = BASE_DIR / "snapshot"
CACHE_DIR = BASE_DIR / "cache"
RECEIVED_DIR = BASE_DIR / "received"

STATE_FILE = STATE_DIR / "chat-server-state.json"
EXPORT_FILE = SNAPSHOT_DIR / "demo-wechat-export.json"
RECEIVER_FILE = "walkthrough-receiver.json"

ACCOUNTS = [
    {"id": "demo_student_chen", "name": "陈同学", "avatar": "陈", "color": "#07C160"},
    {"id": "demo_teacher_zhang", "name": "张老师", "avatar": "张", "color": "#2563EB"},
    {"id": "demo_ta_lin", "name": "林助教", "avatar": "林", "color": "#7C3AED"},
    {"id": "demo_student_li", "name": "李同学", "avatar": "李", "color": "#D97706"},
    {"id": "demo_student_wang", "name": "王明", "avatar": "王", "color": "#0284C7"},
]
ACCOUNT_BY_ID = {a["id"]: a for a in ACCOUNTS}

GROUP_COLORS = {
    "demo-group-se-class@chatroom": "#2563EB",
    "demo-group-kaixu-team@chatroom": "#07C160",
    "demo-group-badminton@chatroom": "#F59E0B",
    "demo-group-faculty@chatroom": "#7C3AED",
}


def now_shanghai_iso() -> str:
    return datetime.now(SHANGHAI).replace(microsecond=0).isoformat()


def ensure_dirs() -> None:
    for d in (STATE_DIR, SNAPSHOT_DIR, CACHE_DIR, RECEIVED_DIR):
        d.mkdir(parents=True, exist_ok=True)


def clear_received_dir() -> None:
    if not RECEIVED_DIR.exists():
        return
    for p in RECEIVED_DIR.iterdir():
        if p.is_file():
            p.unlink(missing_ok=True)


def ensure_seed_attachments() -> tuple[dict, dict]:
    ensure_dirs()
    file1 = CACHE_DIR / "软工终稿提交清单.md"
    if not file1.exists():
        file1.write_bytes(
            (
                "# 软件工程课程设计终稿提交清单\n\n"
                "1. 系统设计文档（含架构图、数据库设计与 ADR 决策记录）\n"
                "2. 可运行演示包与测试验收报告\n"
                "3. AI 使用声明与小组分工台账\n"
                "4. 截止时间：下周二 23:59（上海时间）\n"
            ).encode("utf-8")
        )
    b1 = file1.read_bytes()
    att1 = {
        "sourceAttachmentId": "demo-att-se-001",
        "fileName": file1.name,
        "sizeBytes": len(b1),
        "contentType": "text/markdown",
        "sha256": hashlib.sha256(b1).hexdigest(),
    }

    file2 = CACHE_DIR / "答辩演示分工表.txt"
    if not file2.exists():
        file2.write_bytes(
            (
                "KaiXu 课设终期答辩分工\n"
                "- 需求与架构讲解：王明（3 分钟）\n"
                "- 核心功能实机演示：陈同学（5 分钟）\n"
                "- 测试与安全边界说明：李同学（2 分钟）\n"
            ).encode("utf-8")
        )
    b2 = file2.read_bytes()
    att2 = {
        "sourceAttachmentId": "demo-att-team-001",
        "fileName": file2.name,
        "sizeBytes": len(b2),
        "contentType": "text/plain",
        "sha256": hashlib.sha256(b2).hexdigest(),
    }
    return att1, att2


def build_initial_server_state() -> dict:
    att1, att2 = ensure_seed_attachments()
    base_day = (datetime.now(SHANGHAI) - timedelta(days=1)).strftime("%Y-%m-%d")
    today = datetime.now(SHANGHAI).strftime("%Y-%m-%d")
    return {
        "currentAccountId": "demo_student_chen",
        "groups": [
            {
                "groupId": "demo-group-se-class@chatroom",
                "groupName": "软工课程设计2班",
                "members": [
                    {"username": "demo_teacher_zhang", "nickname": "张老师", "remark": "软工主讲老师", "card": "张老师"},
                    {"username": "demo_ta_lin", "nickname": "林助教", "remark": "课程助教", "card": "林助教"},
                    {"username": "demo_student_chen", "nickname": "陈同学", "remark": "", "card": "2450001-陈同学"},
                    {"username": "demo_student_li", "nickname": "李同学", "remark": "", "card": "2450002-李同学"},
                    {"username": "demo_student_wang", "nickname": "王明", "remark": "", "card": "2450003-王明"},
                ],
                "messages": [
                    {
                        "messageId": "demo-msg-se-001",
                        "senderId": "demo_teacher_zhang",
                        "senderName": "张老师",
                        "occurredAt": f"{base_day}T10:15:00+08:00",
                        "text": "各位同学注意：下周二上午 10:00 在济事楼 430 进行软件工程课程设计终期答辩，请按附件清单核对终稿材料。",
                        "attachments": [att1],
                    },
                    {
                        "messageId": "demo-msg-se-002",
                        "senderId": "demo_ta_lin",
                        "senderName": "林助教",
                        "occurredAt": f"{base_day}T15:30:00+08:00",
                        "text": "提醒：请各组在周一下午 18:00 前把终期汇报 PPT 和测试验证记录上传到课程平台。",
                        "attachments": [],
                    },
                    {
                        "messageId": "demo-msg-se-003",
                        "senderId": "demo_student_li",
                        "senderName": "李同学",
                        "occurredAt": f"{base_day}T16:05:00+08:00",
                        "text": "收到，谢谢老师和助教！",
                        "attachments": [],
                    },
                ],
            },
            {
                "groupId": "demo-group-kaixu-team@chatroom",
                "groupName": "KaiXu项目开发小组",
                "members": [
                    {"username": "demo_student_wang", "nickname": "王明", "remark": "", "card": "王明"},
                    {"username": "demo_ta_lin", "nickname": "林助教", "remark": "", "card": "林助教"},
                    {"username": "demo_student_chen", "nickname": "陈同学", "remark": "", "card": "陈同学"},
                    {"username": "demo_student_li", "nickname": "李同学", "remark": "", "card": "李同学"},
                ],
                "messages": [
                    {
                        "messageId": "demo-msg-team-001",
                        "senderId": "demo_student_wang",
                        "senderName": "王明",
                        "occurredAt": f"{base_day}T20:00:00+08:00",
                        "text": "明晚 20:00 线上彩排下周二终期答辩，大家先看附件分工表确认讲解时长。",
                        "attachments": [att2],
                    }
                ],
            },
            {
                "groupId": "demo-group-badminton@chatroom",
                "groupName": "周末羽毛球兴趣群",
                "members": [
                    {"username": "demo_student_chen", "nickname": "陈同学", "remark": "", "card": "陈同学"},
                    {"username": "demo_student_li", "nickname": "李同学", "remark": "", "card": "李同学"},
                    {"username": "demo_student_wang", "nickname": "王明", "remark": "", "card": "王明"},
                ],
                "messages": [
                    {
                        "messageId": "demo-msg-badminton-001",
                        "senderId": "demo_student_li",
                        "senderName": "李同学",
                        "occurredAt": f"{today}T09:00:00+08:00",
                        "text": "周六下午 3 点体育馆 4 号场打羽毛球，有空的一起报名。",
                        "attachments": [],
                    }
                ],
            },
            {
                "groupId": "demo-group-faculty@chatroom",
                "groupName": "教研室内部群",
                "members": [
                    {"username": "demo_teacher_zhang", "nickname": "张老师", "remark": "", "card": "张老师"},
                    {"username": "demo_ta_lin", "nickname": "林助教", "remark": "", "card": "林助教"},
                ],
                "messages": [
                    {
                        "messageId": "demo-msg-faculty-001",
                        "senderId": "demo_teacher_zhang",
                        "senderName": "张老师",
                        "occurredAt": f"{today}T08:30:00+08:00",
                        "text": "本学期终期答辩评分细则已定稿，下周一统一发给各班助教。",
                        "attachments": [],
                    }
                ],
            },
        ],
    }


def atomic_write_json(path: pathlib.Path, payload: dict) -> str:
    path.parent.mkdir(parents=True, exist_ok=True)
    raw = (json.dumps(payload, ensure_ascii=False, indent=2) + "\n").encode("utf-8")
    tmp = path.parent / f"{path.name}.{uuid.uuid4().hex[:8]}.tmp"
    try:
        tmp.write_bytes(raw)
        os.replace(tmp, path)
    finally:
        if tmp.exists():
            tmp.unlink(missing_ok=True)
    return hashlib.sha256(raw).hexdigest()


class MockChatModel:
    def __init__(self, receiver: str | None = None) -> None:
        if receiver is not None and receiver not in ACCOUNT_BY_ID:
            raise ValueError("未知的模拟接收账号")
        self.receiver = receiver
        ensure_dirs()
        if STATE_FILE.exists():
            self.state = json.loads(STATE_FILE.read_text(encoding="utf-8"))
        else:
            self.state = build_initial_server_state()
            self.save_and_export()
        if receiver or not EXPORT_FILE.exists():
            self.export_for_current_account()

    @property
    def current_account_id(self) -> str | None:
        return self.state.get("currentAccountId")

    def visible_groups(self, account_id: str | None = None) -> list[dict]:
        uid = self.current_account_id if account_id is None else account_id
        if not uid:
            return []
        return [
            g for g in self.state["groups"]
            if any(m["username"] == uid for m in g["members"])
        ]

    def export_for_current_account(self) -> str:
        current = self.current_account_id
        digest = self.export_snapshot(current, EXPORT_FILE)
        if self.receiver:
            # The sender window and the simulated receiver see different group memberships.
            return self.export_snapshot(self.receiver if current else None, SNAPSHOT_DIR / RECEIVER_FILE)
        return digest

    def export_snapshot(self, uid: str | None, path: pathlib.Path) -> str:
        if not uid:
            payload = {
                "format": "kaixu-wechat-v1",
                "accountId": "logged-out",
                "loggedIn": False,
                "groups": [],
            }
        else:
            groups_out = [
                {
                    "groupId": g["groupId"],
                    "groupName": g["groupName"],
                    "members": g["members"],
                    "messages": g["messages"],
                }
                for g in self.visible_groups(uid)
            ]
            payload = {
                "format": "kaixu-wechat-v1",
                "accountId": uid,
                "loggedIn": True,
                "groups": groups_out,
            }
        return atomic_write_json(path, payload)

    def save_and_export(self) -> str:
        atomic_write_json(STATE_FILE, self.state)
        return self.export_for_current_account()

    def switch_account(self, account_id: str | None) -> str:
        self.state["currentAccountId"] = account_id
        return self.save_and_export()

    def reset_demo(self) -> str:
        clear_received_dir()
        self.state = build_initial_server_state()
        return self.save_and_export()

    def send_message(self, group_id: str, text: str, attachment_src: pathlib.Path | None = None) -> dict:
        uid = self.current_account_id
        if not uid:
            raise ValueError("当前未登录账号")
        group = next((g for g in self.state["groups"] if g["groupId"] == group_id), None)
        if not group or not any(m["username"] == uid for m in group["members"]):
            raise ValueError("当前账号不在该群聊中")

        attachments = []
        if attachment_src is not None:
            raw = attachment_src.read_bytes()
            if len(raw) > 20 * 1024 * 1024:
                raise ValueError("附件不能超过 20 MiB")
            existing_names = {
                a.get("fileName")
                for g in self.state["groups"]
                for m in g.get("messages", [])
                for a in m.get("attachments", [])
            }
            safe_name = attachment_src.name
            if safe_name in existing_names or (RECEIVED_DIR / safe_name).exists():
                stamp = datetime.now(SHANGHAI).strftime("%H%M%S")
                stem, suffix = attachment_src.stem, attachment_src.suffix
                candidate = f"{stem}_{stamp}{suffix}"
                idx = 1
                while (
                    candidate in existing_names
                    or (RECEIVED_DIR / candidate).exists()
                    or (CACHE_DIR / candidate).exists()
                ):
                    idx += 1
                    candidate = f"{stem}_{stamp}_{idx}{suffix}"
                safe_name = candidate
            dest = CACHE_DIR / safe_name
            if dest.resolve() != attachment_src.resolve():
                shutil.copy2(attachment_src, dest)
            mime, _ = mimetypes.guess_type(safe_name)
            attachments.append(
                {
                    "sourceAttachmentId": f"demo-att-{uuid.uuid4().hex[:10]}",
                    "fileName": safe_name,
                    "sizeBytes": len(raw),
                    "contentType": mime or "application/octet-stream",
                    "sha256": hashlib.sha256(raw).hexdigest(),
                }
            )

        acct = ACCOUNT_BY_ID[uid]
        msg = {
            "messageId": f"demo-live-{uuid.uuid4().hex[:12]}",
            "senderId": uid,
            "senderName": acct["name"],
            "occurredAt": now_shanghai_iso(),
            "text": text.strip(),
            "attachments": attachments,
        }
        group["messages"].append(msg)
        self.save_and_export()
        return msg


class MockWeChatApp(tk.Tk):
    def __init__(self, receiver: str | None = None) -> None:
        super().__init__()
        self.title("微信")
        self.geometry("920x640")
        self.minsize(760, 520)
        self.configure(bg="#F5F5F5")

        self.model = MockChatModel(receiver)
        self.selected_group_id: str | None = None
        self.pending_file: pathlib.Path | None = None

        self._build_ui()
        self._refresh_all()

    def _build_ui(self) -> None:
        # 顶部极简账号栏
        top = tk.Frame(self, bg="#2E2E2E", padx=12, pady=8)
        top.pack(fill=tk.X)

        self.account_buttons: dict[str | None, tk.Button] = {}
        for acct in ACCOUNTS:
            btn = tk.Button(
                top, text=acct["name"], relief=tk.FLAT, padx=11, pady=4,
                cursor="hand2", font=("Microsoft YaHei UI", 9, "bold"),
                command=lambda aid=acct["id"]: self._on_switch_account(aid),
            )
            btn.pack(side=tk.LEFT, padx=(0, 6))
            self.account_buttons[acct["id"]] = btn

        btn_out = tk.Button(
            top, text="退出", relief=tk.FLAT, padx=10, pady=4,
            cursor="hand2", font=("Microsoft YaHei UI", 9),
            command=lambda: self._on_switch_account(None),
        )
        btn_out.pack(side=tk.LEFT, padx=(6, 0))
        self.account_buttons[None] = btn_out

        tk.Button(
            top, text="重置", relief=tk.FLAT, bg="#404040", fg="#D4D4D4",
            activebackground="#525252", activeforeground="#FFFFFF",
            padx=10, pady=4, cursor="hand2", font=("Microsoft YaHei UI", 9),
            command=self._on_reset_demo,
        ).pack(side=tk.RIGHT)

        # 主体分栏
        body = tk.Frame(self, bg="#E5E5E5")
        body.pack(fill=tk.BOTH, expand=True)

        # 左侧：极简会话列表
        left = tk.Frame(body, width=230, bg="#EAEAEA")
        left.pack(side=tk.LEFT, fill=tk.Y)
        left.pack_propagate(False)

        self.group_list_frame = tk.Frame(left, bg="#EAEAEA")
        self.group_list_frame.pack(fill=tk.BOTH, expand=True, pady=(6, 0))

        # 竖向细分割线
        tk.Frame(body, width=1, bg="#DCDCDC").pack(side=tk.LEFT, fill=tk.Y)

        # 右侧：群标题 + 聊天区 + 输入区
        right = tk.Frame(body, bg="#F5F5F5")
        right.pack(side=tk.LEFT, fill=tk.BOTH, expand=True)

        header = tk.Frame(right, bg="#F5F5F5", padx=18, pady=12)
        header.pack(fill=tk.X)
        self.chat_title_lbl = tk.Label(
            header, text="", bg="#F5F5F5", fg="#111111",
            font=("Microsoft YaHei UI", 12, "bold"), anchor="w",
        )
        self.chat_title_lbl.pack(side=tk.LEFT)
        tk.Frame(right, height=1, bg="#E5E5E5").pack(fill=tk.X)

        # 滚动消息区
        msg_wrap = tk.Frame(right, bg="#F5F5F5")
        msg_wrap.pack(fill=tk.BOTH, expand=True)
        self.canvas = tk.Canvas(msg_wrap, bg="#F5F5F5", highlightthickness=0)
        self.scrollbar = ttk.Scrollbar(msg_wrap, orient="vertical", command=self.canvas.yview)
        self.msg_container = tk.Frame(self.canvas, bg="#F5F5F5")
        self.msg_container.bind(
            "<Configure>",
            lambda _e: self.canvas.configure(scrollregion=self.canvas.bbox("all")),
        )
        self.canvas_win = self.canvas.create_window((0, 0), window=self.msg_container, anchor="nw")
        self.canvas.bind(
            "<Configure>",
            lambda e: self.canvas.itemconfigure(self.canvas_win, width=e.width),
        )
        self.canvas.configure(yscrollcommand=self.scrollbar.set)
        self.canvas.pack(side=tk.LEFT, fill=tk.BOTH, expand=True)
        self.scrollbar.pack(side=tk.RIGHT, fill=tk.Y)
        self.canvas.bind_all("<MouseWheel>", lambda e: self.canvas.yview_scroll(int(-1 * (e.delta / 120)), "units"))

        # 底部输入区（固定发送按钮，绝不裁切）
        tk.Frame(right, height=1, bg="#E5E5E5").pack(fill=tk.X)
        composer = tk.Frame(right, bg="#F5F5F5", padx=16, pady=8)
        composer.pack(fill=tk.X)

        tool_row = tk.Frame(composer, bg="#F5F5F5")
        tool_row.pack(fill=tk.X, pady=(0, 6))

        self.attach_btn = tk.Button(
            tool_row, text="📎 附件", relief=tk.FLAT, bg="#F5F5F5", fg="#4B5563",
            activebackground="#E5E7EB", padx=6, pady=2, cursor="hand2",
            font=("Microsoft YaHei UI", 9), command=self._on_pick_file,
        )
        self.attach_btn.pack(side=tk.LEFT)

        self.attach_lbl = tk.Label(tool_row, text="", bg="#F5F5F5", fg="#059669", font=("Microsoft YaHei UI", 9))
        self.attach_lbl.pack(side=tk.LEFT, padx=(8, 4))

        self.clear_att_btn = tk.Button(
            tool_row, text="×", relief=tk.FLAT, bg="#E5E7EB", fg="#374151",
            padx=5, pady=0, cursor="hand2", font=("Microsoft YaHei UI", 9),
            command=self._clear_attachment,
        )

        # 使用 grid 保证发送按钮永不被挤压裁切
        input_row = tk.Frame(composer, bg="#F5F5F5")
        input_row.pack(fill=tk.X)
        input_row.columnconfigure(0, weight=1)
        input_row.columnconfigure(1, weight=0)

        self.input_box = tk.Text(
            input_row, height=3, font=("Microsoft YaHei UI", 10),
            bg="#FFFFFF", fg="#111111", relief=tk.FLAT,
            highlightbackground="#D4D4D4", highlightthickness=1,
            wrap=tk.WORD, padx=10, pady=6,
        )
        self.input_box.grid(row=0, column=0, sticky="nsew")
        self.input_box.bind("<Return>", self._on_enter_key)

        self.send_btn = tk.Button(
            input_row, text="发送", width=8, relief=tk.FLAT,
            bg="#07C160", fg="#FFFFFF", activebackground="#06AD56", activeforeground="#FFFFFF",
            pady=8, cursor="hand2", font=("Microsoft YaHei UI", 10, "bold"),
            command=self._on_send,
        )
        self.send_btn.grid(row=0, column=1, sticky="se", padx=(10, 0))

    def _on_pick_file(self) -> None:
        if not self.model.current_account_id:
            return
        picked = filedialog.askopenfilename(title="选择附件", initialdir=str(CACHE_DIR))
        if not picked:
            return
        self.pending_file = pathlib.Path(picked)
        self.attach_lbl.configure(text=self.pending_file.name)
        self.clear_att_btn.pack(side=tk.LEFT)

    def _clear_attachment(self) -> None:
        self.pending_file = None
        self.attach_lbl.configure(text="")
        self.clear_att_btn.pack_forget()

    def _on_enter_key(self, event: tk.Event) -> str | None:
        if event.state & 0x0001:
            return None
        self._on_send()
        return "break"

    def _on_switch_account(self, account_id: str | None) -> None:
        self.model.switch_account(account_id)
        self._clear_attachment()
        vis = self.model.visible_groups()
        if not any(g["groupId"] == self.selected_group_id for g in vis):
            self.selected_group_id = vis[0]["groupId"] if vis else None
        self._refresh_all()

    def _on_reset_demo(self) -> None:
        if not messagebox.askyesno("重置演示数据", "确认重置全部群聊消息与已接收附件，并切回「陈同学」？"):
            return
        self.model.reset_demo()
        self._clear_attachment()
        vis = self.model.visible_groups()
        self.selected_group_id = vis[0]["groupId"] if vis else None
        self._refresh_all()

    def _on_send(self) -> None:
        if not self.model.current_account_id or not self.selected_group_id:
            return
        text = self.input_box.get("1.0", tk.END).strip()
        if not text and self.pending_file is None:
            return
        try:
            self.model.send_message(
                self.selected_group_id,
                text or f"[文件] {self.pending_file.name}",
                self.pending_file,
            )
        except Exception as exc:
            messagebox.showerror("发送失败", str(exc))
            return
        self.input_box.delete("1.0", tk.END)
        self._clear_attachment()
        self._refresh_all()

    def _refresh_all(self) -> None:
        uid = self.model.current_account_id
        if self.model.receiver:
            receiver = ACCOUNT_BY_ID[self.model.receiver]["name"]
            self.title(f"模拟微信 · 发言：{ACCOUNT_BY_ID[uid]['name']} · KaiXu 接收：{receiver}" if uid
                       else "模拟微信 · 已退出，请选择发言账号恢复桥接")
        for aid, btn in self.account_buttons.items():
            active = aid == uid
            if aid is None:
                btn.configure(bg="#DC2626" if active else "#404040", fg="#FFFFFF" if active else "#D4D4D4")
            else:
                btn.configure(
                    bg=ACCOUNT_BY_ID[aid]["color"] if active else "#404040",
                    fg="#FFFFFF" if active else "#D4D4D4",
                )

        # 左侧会话列表
        for child in self.group_list_frame.winfo_children():
            child.destroy()

        vis = self.model.visible_groups()
        if not vis:
            tk.Label(
                self.group_list_frame, text="未登录", bg="#EAEAEA", fg="#9CA3AF",
                font=("Microsoft YaHei UI", 10), pady=40,
            ).pack(fill=tk.X)
            self.selected_group_id = None
        else:
            if not any(g["groupId"] == self.selected_group_id for g in vis):
                self.selected_group_id = vis[0]["groupId"]
            for g in vis:
                selected = g["groupId"] == self.selected_group_id
                bg = "#D5D5D5" if selected else "#EAEAEA"
                row = tk.Frame(self.group_list_frame, bg=bg, padx=10, pady=10, cursor="hand2")
                row.pack(fill=tk.X)

                badge_color = GROUP_COLORS.get(g["groupId"], "#6B7280")
                icon = tk.Label(
                    row, text=g["groupName"][0], width=3, height=1,
                    bg=badge_color, fg="#FFFFFF", font=("Microsoft YaHei UI", 10, "bold"),
                    pady=4,
                )
                icon.pack(side=tk.LEFT, padx=(0, 10))

                info = tk.Frame(row, bg=bg)
                info.pack(side=tk.LEFT, fill=tk.BOTH, expand=True)

                last_msg = g["messages"][-1] if g["messages"] else None
                preview = f"{last_msg['senderName']}: {last_msg['text']}" if last_msg else ""
                if len(preview) > 15:
                    preview = preview[:15] + "…"

                l1 = tk.Label(
                    info, text=g["groupName"], bg=bg, fg="#111111",
                    font=("Microsoft YaHei UI", 10), anchor="w",
                )
                l1.pack(fill=tk.X)
                l2 = tk.Label(
                    info, text=preview, bg=bg, fg="#7A7A7A",
                    font=("Microsoft YaHei UI", 8), anchor="w",
                )
                l2.pack(fill=tk.X, pady=(2, 0))

                for w in (row, icon, info, l1, l2):
                    w.bind("<Button-1>", lambda _e, gid=g["groupId"]: self._select_group(gid))

        # 右侧聊天内容
        for child in self.msg_container.winfo_children():
            child.destroy()

        group = next((g for g in vis if g["groupId"] == self.selected_group_id), None)
        can_send = uid is not None and group is not None
        self.input_box.configure(state=tk.NORMAL if can_send else tk.DISABLED)
        self.send_btn.configure(state=tk.NORMAL if can_send else tk.DISABLED)
        self.attach_btn.configure(state=tk.NORMAL if can_send else tk.DISABLED)

        if not group:
            self.chat_title_lbl.configure(text="未登录")
            return

        self.chat_title_lbl.configure(text=f"{group['groupName']} ({len(group['members'])})")

        for msg in group["messages"]:
            mine = msg["senderId"] == uid
            acct = ACCOUNT_BY_ID.get(msg["senderId"], {"avatar": msg["senderName"][:1], "color": "#6B7280"})
            row = tk.Frame(self.msg_container, bg="#F5F5F5", padx=16, pady=7)
            row.pack(fill=tk.X)

            avatar = tk.Label(
                row, text=acct["avatar"], width=3, height=1, pady=4,
                bg=acct["color"], fg="#FFFFFF", font=("Microsoft YaHei UI", 9, "bold"),
            )
            col = tk.Frame(row, bg="#F5F5F5")
            if mine:
                avatar.pack(side=tk.RIGHT, anchor="n", padx=(8, 0))
                col.pack(side=tk.RIGHT, anchor="e")
            else:
                avatar.pack(side=tk.LEFT, anchor="n", padx=(0, 8))
                col.pack(side=tk.LEFT, anchor="w")

            short_time = msg["occurredAt"].replace("T", " ")[11:16]
            header_text = f"{short_time}" if mine else f"{msg['senderName']}  {short_time}"
            tk.Label(
                col, text=header_text, bg="#F5F5F5", fg="#9CA3AF",
                font=("Microsoft YaHei UI", 8), anchor="e" if mine else "w",
            ).pack(fill=tk.X, pady=(0, 2))

            bubble_bg = "#95EC69" if mine else "#FFFFFF"
            bubble = tk.Frame(col, bg=bubble_bg, padx=11, pady=7)
            bubble.pack(anchor="e" if mine else "w")
            tk.Label(
                bubble, text=msg["text"], bg=bubble_bg, fg="#111111",
                font=("Microsoft YaHei UI", 10), justify=tk.LEFT, wraplength=420,
            ).pack(anchor="w")

            for att in msg.get("attachments", []):
                tk.Label(
                    bubble, text=f"📄 {att['fileName']}",
                    bg="#EBF5FF" if not mine else "#DCFCE7", fg="#1F2937",
                    font=("Microsoft YaHei UI", 9), padx=8, pady=3,
                ).pack(anchor="w", pady=(5, 0))

        self.update_idletasks()
        self.canvas.yview_moveto(1.0)

    def _select_group(self, group_id: str) -> None:
        self.selected_group_id = group_id
        self._refresh_all()


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--receiver", choices=ACCOUNT_BY_ID, help="固定 KaiXu 的模拟接收账号")
    app = MockWeChatApp(parser.parse_args().receiver)
    app.mainloop()
