"""Windows 系统分享入口。仅接收主动粘贴的文字和用户选择的附件。"""

import os
import sys
from pathlib import Path

from .protocol import Failure
from .share import Share, save_share


def window(root, env, selected=None):
    from tkinter import StringVar, Text, filedialog, messagebox, ttk

    root.title("KaiXu · 微信本机分享")
    frame = ttk.Frame(root, padding=16)
    frame.grid(sticky="nsew")
    root.columnconfigure(0, weight=1)
    root.rowconfigure(0, weight=1)
    frame.columnconfigure(1, weight=1)
    frame.rowconfigure(10, weight=1)
    ttk.Label(
        frame,
        text="只保存你主动分享的内容。账号、群和成员可填写固定本机别名。\n"
        "请逐条核对。仅添加群或成员时留空消息和附件。",
    ).grid(row=0, columnspan=2, sticky="w", pady=(0, 8))
    entries = {}
    for i, (key, label) in enumerate(
        (
            ("account", "账号标识 *"),
            ("group", "群标识 *"),
            ("group_name", "群名称 *"),
            ("sender", "成员标识"),
            ("nickname", "昵称"),
            ("remark", "备注"),
            ("message", "消息标识（可留空）"),
            ("occurred", "时间（默认上海）"),
        ),
        1,
    ):
        ttk.Label(frame, text=label).grid(row=i, column=0, sticky="w", padx=(0, 12))
        field = ttk.Entry(frame, width=48)
        field.grid(row=i, column=1, sticky="ew", pady=2)
        entries[key] = field
    ttk.Label(frame, text="消息时间示例  2026-12-16 09:30:00   ·   在下方粘贴一条可见消息").grid(
        row=9, columnspan=2, sticky="w", pady=(8, 4)
    )
    text = Text(frame, width=56, height=5, wrap="word", undo=False)
    text.grid(row=10, columnspan=2, sticky="nsew")
    file = StringVar(root, str(selected or ""))

    def choose():
        path = filedialog.askopenfilename(
            parent=root,
            initialdir=env.get("KAIXU_WECHAT_CACHE"),
            title="选择已另存到专用目录的附件",
        )
        if path:
            file.set(path)

    ttk.Button(frame, text="选择附件", command=choose).grid(row=11, column=0, sticky="w", pady=6)
    ttk.Button(frame, text="移除附件", command=lambda: file.set("")).grid(
        row=11, column=1, sticky="w"
    )
    ttk.Entry(frame, textvariable=file, state="readonly").grid(row=12, columnspan=2, sticky="ew")
    size, digest = ttk.Entry(frame), ttk.Entry(frame)
    for i, (field, label) in enumerate(((size, "可信字节数"), (digest, "SHA-256 或 MD5")), 13):
        ttk.Label(frame, text=label).grid(row=i, column=0, sticky="w")
        field.grid(row=i, column=1, sticky="ew", pady=2)

    def clear_file(*args):
        size.delete(0, "end")
        digest.delete(0, "end")

    file.trace_add("write", clear_file)
    status = StringVar(root, "")
    ttk.Label(frame, textvariable=status, wraplength=460).grid(row=15, columnspan=2, sticky="w")

    def save():
        status.set("")
        try:
            share = Share(
                **{k: v.get().strip() or None for k, v in entries.items()},
                text=text.get("1.0", "end-1c"),
            )
            if not messagebox.askokcancel(
                "确认本机分享",
                "确认有权保存所选内容？相同标识会刷新该记录，消息会连同附件一起替换。",
                parent=root,
            ):
                return
            save_share(
                env,
                share,
                selected=Path(file.get()) if file.get() else None,
                size=int(size.get()) if size.get() else None,
                digest=digest.get().strip(),
            )
        except Failure as error:
            status.set(error.body["detail"])
        except (ValueError, TypeError, KeyError, AttributeError, RecursionError):
            status.set("请核对必填项、成员、消息时间、附件信息及专用快照格式。")
        except OSError:
            status.set("无法更新。请检查本机目录、写入权限和其他导入窗口。")
        else:
            text.delete("1.0", "end")
            file.set("")
            entries["message"].delete(0, "end")
            entries["occurred"].delete(0, "end")
            status.set("已保存到本机。可继续添加，或回到来源管理刷新微信状态。")

    ttk.Button(frame, text="确认并刷新本机快照", command=save).grid(
        row=16, columnspan=2, sticky="ew", pady=(8, 0)
    )


def main():
    import tkinter as tk
    from tkinter import messagebox

    root = tk.Tk()
    root.withdraw()
    if len(sys.argv) > 2 or not os.environ.get("KAIXU_WECHAT_EXPORT"):
        messagebox.showerror("KaiXu", "请先配置专用快照路径，每次最多分享一个附件。", parent=root)
    else:
        window(root, os.environ, sys.argv[1] if len(sys.argv) == 2 else None)
        root.deiconify()
        root.mainloop()


if __name__ == "__main__":
    main()
