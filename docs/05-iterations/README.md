# 迭代总结

开序最初在单机上保存任务，随后支持小组协作和跨设备使用。最后两轮解决了一个具体问题：小组知道报告要写到哪一步，成员也能在自己的日历上看出今天该写哪一段。

## 交付过程

| 阶段 | 解决的问题 | 交付结果 | 记录 |
| --- | --- | --- | --- |
| 本地记录 | 关闭窗口后如何继续工作 | 用 Room 保存任务、日程和工作区，保留旧库迁移路径 | [#7](https://github.com/CAPTCHA-Ma/KaiXu/pull/7) · [#12](https://github.com/CAPTCHA-Ma/KaiXu/pull/12) |
| 项目协作 | 同组成员需要共用任务，又各有自己的时间表 | 按账号分库，按项目授予访问权。个人时段与共享任务分开同步 | [#51](https://github.com/CAPTCHA-Ma/KaiXu/pull/51) · [#72](https://github.com/CAPTCHA-Ma/KaiXu/pull/72) |
| 来源和资料 | 课程通知、文件版本分散 | 将来源内容交给用户确认，保留附件历史版本。QQ 停止新增接入 | [附件版本](../04-testing/80-resource-versions.md) · [来源调整](../04-testing/115-windows-retire-qq/README.md) |
| 周计划 | 多门课的任务争用同一段时间 | 根据课表、可用时间和截止时间生成草案，支持跨天拖动和确认保存 | [#134](https://github.com/CAPTCHA-Ma/KaiXu/pull/134) · [#142](https://github.com/CAPTCHA-Ma/KaiXu/pull/142) |
| 任务拆解 | 手机上能看到任务名，却不知道这个时段要做什么 | 在电脑上拆分阶段和步骤，把时段关联同步到本人手机 | [#160](https://github.com/CAPTCHA-Ma/KaiXu/pull/160) |
| 分阶段排期 | 一个时段涉及多个阶段，容易重复计算工时 | 分摊时长、检查先后顺序，支持单个阶段直接排期 | [#162](https://github.com/CAPTCHA-Ma/KaiXu/pull/162) |

## 一次排期调整

访谈预计 30 分钟，整理预计 60 分钟，整理依赖访谈。两项原本安排在同一时段。如果在侧栏把这段时间全部改给整理，访谈就失去了原有的 30 分钟。此前预览仍把旧安排计入，直到应用修改后才报错。

```mermaid
flowchart LR
    A["原安排<br/>访谈 30 分钟＋整理 60 分钟"] --> B["改为只做整理<br/>90 分钟"]
    B --> C{另有足够的访谈时间吗}
    C -->|有，且在整理之前| D[允许应用]
    C -->|没有| E[提示先安排前置阶段]
```

[#163](https://github.com/CAPTCHA-Ma/KaiXu/issues/163) 调整了预览计算。检查时先移除同一编号的旧时段，再计入当前编辑值。[周排程测试](../../apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/WeeklyPlanTest.kt)同时验证原安排可用、改绑后立即提示。

## 升级影响

| 变更 | 存储变化 | 升级后保留的内容 |
| --- | --- | --- |
| V44、V45 | Room v14 → v16 | 固定事件和工作时段增加本机笔记，原有日程保留 |
| V46 | Room v16 → v17 | 未删除任务和时段的旧阶段关联转入关联表，保留备注、专注目标和历史状态 |
| V47 | 服务端 0019 → 0020，Room 仍为 v17 | 旧时段新增空的阶段列表，后续通过个人同步写入关联。旧客户端未上传的内容需单独核对 |

逐项变更见 [CHANGELOG](../../CHANGELOG.md)。发布验证和待测项目见 [M4 验收报告](../07-delivery/m4-verification.md)。
