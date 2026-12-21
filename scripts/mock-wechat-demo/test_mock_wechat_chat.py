"""无头单元测试：覆盖 mock_wechat_chat 的多账号隔离、原子快照导出、附件防撞名与重置逻辑。"""

from __future__ import annotations

import hashlib
import json
import pathlib
import re
import sys
import tempfile
import unittest
from unittest import mock

DEMO_DIR = pathlib.Path(__file__).resolve().parent
if str(DEMO_DIR) not in sys.path:
    sys.path.insert(0, str(DEMO_DIR))

import mock_wechat_chat as mwc  # noqa: E402


class MockWeChatChatTests(unittest.TestCase):
    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory(prefix="kaixu-mock-wechat-")
        self.root = pathlib.Path(self._tmp.name)
        self.state_dir = self.root / "state"
        self.snapshot_dir = self.root / "snapshot"
        self.cache_dir = self.root / "cache"
        self.received_dir = self.root / "received"
        self.state_file = self.state_dir / "chat-server-state.json"
        self.export_file = self.snapshot_dir / "demo-wechat-export.json"

        self._patcher = mock.patch.multiple(
            mwc,
            BASE_DIR=self.root,
            STATE_DIR=self.state_dir,
            SNAPSHOT_DIR=self.snapshot_dir,
            CACHE_DIR=self.cache_dir,
            RECEIVED_DIR=self.received_dir,
            STATE_FILE=self.state_file,
            EXPORT_FILE=self.export_file,
        )
        self._patcher.start()
        self.addCleanup(self._patcher.stop)
        self.addCleanup(self._tmp.cleanup)

    def _read_export(self) -> tuple[dict, str]:
        raw = self.export_file.read_bytes()
        return json.loads(raw.decode("utf-8")), hashlib.sha256(raw).hexdigest()

    def test_fixed_receiver_has_independent_membership_and_logout(self):
        model = mwc.MockChatModel("demo_student_chen")
        path = self.snapshot_dir / mwc.RECEIVER_FILE
        def snapshot():
            return json.loads(path.read_text(encoding="utf-8"))

        model.switch_account("demo_teacher_zhang")
        sent = model.send_message("demo-group-se-class@chatroom", "新通知")
        self.assertEqual(self._read_export()[0]["accountId"], "demo_teacher_zhang")
        self.assertEqual(snapshot()["accountId"], "demo_student_chen")
        self.assertIn(sent, snapshot()["groups"][0]["messages"])
        before = snapshot()
        model.send_message("demo-group-faculty@chatroom", "仅教师可见")
        self.assertEqual(snapshot(), before)
        model.switch_account(None)
        self.assertFalse(snapshot()["loggedIn"])
        model.switch_account("demo_student_li")
        self.assertEqual(snapshot(), before)

    def test_initial_state_and_chen_snapshot_isolation(self) -> None:
        model = mwc.MockChatModel()

        self.assertEqual(model.current_account_id, "demo_student_chen")
        self.assertTrue(self.state_file.exists())
        self.assertTrue(self.export_file.exists())

        # 内部状态包含 4 个演示群（含教研室内部群）
        state_data = json.loads(self.state_file.read_text(encoding="utf-8"))
        self.assertEqual(len(state_data["groups"]), 4)

        # 陈同学快照严格符合 kaixu-wechat-v1，仅包含其所在的 3 个群，严禁泄露教研室内部群
        export_data, file_sha = self._read_export()
        self.assertEqual(export_data["format"], "kaixu-wechat-v1")
        self.assertEqual(export_data["accountId"], "demo_student_chen")
        self.assertTrue(export_data["loggedIn"])
        self.assertEqual(len(file_sha), 64)

        group_ids = [g["groupId"] for g in export_data["groups"]]
        self.assertEqual(
            group_ids,
            [
                "demo-group-se-class@chatroom",
                "demo-group-kaixu-team@chatroom",
                "demo-group-badminton@chatroom",
            ],
        )
        self.assertNotIn("demo-group-faculty@chatroom", group_ids)
        self.assertNotIn("教研室内部群", json.dumps(export_data, ensure_ascii=False))

        # 种子附件已落盘并具备正确 sizeBytes 与 sha256
        se_att = export_data["groups"][0]["messages"][0]["attachments"][0]
        seed_path = self.cache_dir / se_att["fileName"]
        self.assertTrue(seed_path.is_file())
        seed_bytes = seed_path.read_bytes()
        self.assertEqual(se_att["sizeBytes"], len(seed_bytes))
        self.assertEqual(se_att["sha256"], hashlib.sha256(seed_bytes).hexdigest())

    def test_account_switch_and_logout_projection_and_snapshot_version(self) -> None:
        model = mwc.MockChatModel()
        _, v_chen = self._read_export()

        # 切换至张老师：可见软工课程设计2班与教研室内部群，不含开发小组与羽毛球群
        v_zhang = model.switch_account("demo_teacher_zhang")
        export_zhang, file_sha_zhang = self._read_export()
        self.assertEqual(v_zhang, file_sha_zhang)
        self.assertNotEqual(v_zhang, v_chen)
        self.assertEqual(export_zhang["accountId"], "demo_teacher_zhang")
        self.assertTrue(export_zhang["loggedIn"])
        self.assertEqual(
            [g["groupId"] for g in export_zhang["groups"]],
            [
                "demo-group-se-class@chatroom",
                "demo-group-faculty@chatroom",
            ],
        )

        # 切换至李同学：可见 3 个学生群，不可见教研室内部群
        v_li = model.switch_account("demo_student_li")
        export_li, file_sha_li = self._read_export()
        self.assertEqual(v_li, file_sha_li)
        self.assertNotIn(v_li, {v_chen, v_zhang})
        self.assertEqual(export_li["accountId"], "demo_student_li")
        self.assertTrue(export_li["loggedIn"])
        self.assertNotIn(
            "demo-group-faculty@chatroom",
            [g["groupId"] for g in export_li["groups"]],
        )

        # 退出登录：loggedIn=False 且 groups 为空，snapshotVersion 变化
        v_out = model.switch_account(None)
        export_out, file_sha_out = self._read_export()
        self.assertEqual(v_out, file_sha_out)
        self.assertNotIn(v_out, {v_chen, v_zhang, v_li})
        self.assertEqual(export_out["format"], "kaixu-wechat-v1")
        self.assertEqual(export_out["accountId"], "logged-out")
        self.assertFalse(export_out["loggedIn"])
        self.assertEqual(export_out["groups"], [])

        # 未登录与越权群发送均抛出 ValueError
        with self.assertRaises(ValueError):
            model.send_message("demo-group-se-class@chatroom", "不应发送")
        model.switch_account("demo_student_chen")
        with self.assertRaises(ValueError):
            model.send_message("demo-group-faculty@chatroom", "越权群不应发送")

    def test_send_message_with_attachment_writes_cache_and_hashes(self) -> None:
        model = mwc.MockChatModel()
        external_dir = self.root / "external"
        external_dir.mkdir()
        src_file = external_dir / "答辩补充材料.txt"
        payload = "答辩顺序与评分维度演示附件\n".encode("utf-8")
        src_file.write_bytes(payload)

        model.switch_account("demo_teacher_zhang")
        msg = model.send_message(
            "demo-group-se-class@chatroom",
            "请查收终期答辩补充材料。",
            src_file,
        )

        self.assertEqual(msg["senderId"], "demo_teacher_zhang")
        self.assertEqual(msg["senderName"], "张老师")
        self.assertTrue(msg["occurredAt"].endswith("+08:00"))
        self.assertEqual(len(msg["attachments"]), 1)

        att = msg["attachments"][0]
        self.assertEqual(att["fileName"], "答辩补充材料.txt")
        self.assertEqual(att["sizeBytes"], len(payload))
        self.assertEqual(att["sha256"], hashlib.sha256(payload).hexdigest())
        self.assertTrue((self.cache_dir / "答辩补充材料.txt").is_file())
        self.assertEqual((self.cache_dir / "答辩补充材料.txt").read_bytes(), payload)

        # 切回陈同学后，快照中可见张老师刚发的消息与附件
        model.switch_account("demo_student_chen")
        export_chen, _ = self._read_export()
        se_msgs = export_chen["groups"][0]["messages"]
        self.assertEqual(se_msgs[-1]["messageId"], msg["messageId"])
        self.assertEqual(se_msgs[-1]["attachments"][0]["sha256"], att["sha256"])

    def test_duplicate_attachment_gets_unique_timestamp_suffix(self) -> None:
        model = mwc.MockChatModel()
        model.switch_account("demo_teacher_zhang")

        # 场景 1：重复发送历史消息中已存在的同名种子附件
        seed_file = self.cache_dir / "软工终稿提交清单.md"
        msg1 = model.send_message("demo-group-se-class@chatroom", "重发清单 1", seed_file)
        msg2 = model.send_message("demo-group-se-class@chatroom", "重发清单 2", seed_file)

        name1 = msg1["attachments"][0]["fileName"]
        name2 = msg2["attachments"][0]["fileName"]
        self.assertNotEqual(name1, seed_file.name)
        self.assertNotEqual(name2, seed_file.name)
        self.assertNotEqual(name1, name2)
        self.assertRegex(name1, r"^软工终稿提交清单_\d{6}(_\d+)?\.md$")
        self.assertRegex(name2, r"^软工终稿提交清单_\d{6}(_\d+)?\.md$")
        self.assertTrue((self.cache_dir / name1).is_file())
        self.assertTrue((self.cache_dir / name2).is_file())

        # 场景 2：消息历史无该文件名，但 received/ 已存在同名文件（防 FILE_EXISTS）
        external_dir = self.root / "ext2"
        external_dir.mkdir()
        fresh_src = external_dir / "会议纪要.txt"
        fresh_src.write_text("演示纪要内容", encoding="utf-8")
        (self.received_dir / "会议纪要.txt").write_text("已存在接收文件", encoding="utf-8")

        msg3 = model.send_message("demo-group-se-class@chatroom", "发送会议纪要", fresh_src)
        name3 = msg3["attachments"][0]["fileName"]
        self.assertNotEqual(name3, "会议纪要.txt")
        self.assertTrue(re.match(r"^会议纪要_\d{6}(_\d+)?\.txt$", name3))
        self.assertTrue((self.cache_dir / name3).is_file())

    def test_reset_demo_restores_initial_state_and_clears_received(self) -> None:
        model = mwc.MockChatModel()
        model.switch_account("demo_teacher_zhang")
        model.send_message("demo-group-se-class@chatroom", "临时演示消息")

        dummy_received = self.received_dir / "软工终稿提交清单.md"
        dummy_received.write_text("received copy", encoding="utf-8")
        self.assertTrue(dummy_received.exists())

        v_after_reset = model.reset_demo()
        export_data, file_sha = self._read_export()

        self.assertEqual(v_after_reset, file_sha)
        self.assertEqual(model.current_account_id, "demo_student_chen")
        self.assertEqual(export_data["accountId"], "demo_student_chen")
        self.assertTrue(export_data["loggedIn"])
        self.assertEqual(len(export_data["groups"][0]["messages"]), 3)
        self.assertEqual(list(self.received_dir.iterdir()), [])


if __name__ == "__main__":
    unittest.main()
