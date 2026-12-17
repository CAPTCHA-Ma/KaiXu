# ADR-080 资料引用保护与持久化版本

2026-12-16 · [#80 定稿](https://github.com/CAPTCHA-Ma/KaiXu/issues/80#issuecomment-7762353193) · [变更 #82](https://github.com/CAPTCHA-Ma/KaiXu/issues/82) · [PR #83](https://github.com/CAPTCHA-Ma/KaiXu/pull/83)

## 背景与选择

#75 要求先处理引用再删除资料。原方案自动解绑会让任务失去资料。在同一写事务内检查全部有效任务引用，遇到引用就拒删。已授权资料与同工作区任务共享读权限，返回的标识仅包含这个范围内的有效任务。回执重放取原标识与当前可读引用的交集。任务删除时同步清理该任务的引用，保留资料和其他任务的引用。

## 附件版本

在现有 resource_attachment 中保留已分配的编号。新建另一套文件仓库需要搬迁旧数据和协调两个存储的写入。复用现有表可让文件、元数据、当前指针与范围 revision 在同一个数据库内提交。沿用 0008_online 表结构，无需 0011。createdAt 使用版本确认时间，显示名从创建账号当前资料读取，稳定身份以 uploadedByUserId 为准。

持有工作区和资料写锁时预分配版本，同一用户的幂等键在 online_receipt 记录请求摘要和附件 ID。只持久化标识，每次重试都重新授权和签发短时票据。超时未确认的预留编号可能形成空号，历史仅返回已确认版本。新请求清理过期的临时内容，保留预留行以便原操作重试。恢复复制历史内容并新建版本，失败时版本、指针、范围 revision 和回执一并回滚。

## 验证

[联调样例](../../contracts/examples/resource-sync.md) 与 [双账户、故障和跨重启记录](../04-testing/80-resource-versions.md)。待非作者复核。

## 2026-12-16 · [恢复来源确认](https://github.com/CAPTCHA-Ma/KaiXu/issues/80#issuecomment-7793236226)

附件上传可能产生与旧版相同的摘要，无法据此判断是否发生恢复。将所选行的版本号与复制内容同事务写入新行的可空整数 restored_from_version_no。再次恢复时仅记录本次直接选择的版本。旧行和普通上传均为空。视图、历史及回执重放读取同一列，沿用 #82 的引用保护和逐次鉴权。

主线 [#92](https://github.com/CAPTCHA-Ma/KaiXu/pull/92) 已将 0013_private_session_state 接在 0012_source_warnings 之后，故新增 0014_attachment_restored_from 顺接 0013，避免双头。降级至 0013 会丢失新记录的恢复来源，保留文件与版本。详见[迁移验证](../04-testing/81-80-round-two.md)。
