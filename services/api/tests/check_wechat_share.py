"""Windows 手动回归。隐藏窗口，注入合成输入，不使用系统剪贴板或真实账号。"""

import hashlib
import json
import tempfile
import tkinter as tk
from pathlib import Path
from unittest.mock import patch

from kaixu_api.local_bridge.wechat_share import window


def verify(root, directory):
    path = directory / "shares.json"
    cache = directory / "cache"
    cache.mkdir()
    selected = cache / "demo.txt"
    selected.write_bytes(b"demo")
    env = {"KAIXU_WECHAT_EXPORT": str(path), "KAIXU_WECHAT_CACHE": str(cache)}
    window(root, env, selected)
    root.update_idletasks()
    frame = root.winfo_children()[0]

    def at(row, column=1):
        return frame.grid_slaves(row=row, column=column)[0]

    for i, value in {
        1: "demo-account",
        2: "demo-group",
        3: "示例群",
        4: "demo-member",
        5: "甲",
        8: "2026-12-16 08:00:00",
        13: "4",
        14: hashlib.sha256(b"demo").hexdigest(),
    }.items():
        at(i).insert(0, value)
    at(10, 0).insert("1.0", "合成输入")
    with patch("tkinter.messagebox.askokcancel", side_effect=[False, True]):
        at(16, 0).invoke()
        assert not path.exists()
        at(16, 0).invoke()
    (message,) = json.loads(path.read_text(encoding="utf-8"))["groups"][0]["messages"]
    assert message["text"] == "合成输入" and message["attachments"][0]["sizeBytes"] == 4
    assert at(10, 0).get("1.0", "end-1c") == "" and not at(13).get() and not at(14).get()
    print("Synthetic import form: cancel, confirm, attachment and clear passed")


if __name__ == "__main__":
    app = tk.Tk()
    app.withdraw()
    try:
        with tempfile.TemporaryDirectory() as tmp:
            verify(app, Path(tmp))
    finally:
        app.destroy()
