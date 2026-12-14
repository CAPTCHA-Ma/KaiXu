# KaiXu 首轮联调接口文档

> **契约来源**：[openapi-first-integration.yaml](./openapi-first-integration.yaml)  
> **OpenAPI 版本**：`3.1.0` ｜ **接口版本**：`0.1.0` ｜ **Base URL**：`/api/v1`  
> **说明**：待评审的设计契约；实际实现以 FastAPI 导出 OpenAPI 后逐项核对为准。

---

## 1. 全局约定

### 1.1 鉴权方式

- 默认所有接口均需携带 Bearer Token：
  ```http
  Authorization: Bearer <accessToken>
  ```
- **免鉴权接口**：`GET /healthz`、`GET /readyz`、`POST /auth/register`、`POST /auth/login`、`POST /auth/refresh`。

### 1.2 通用参数

| 名称 | 位置 | 必填 | 类型 / 约束 | 说明 |
| :--- | :--- | :---: | :--- | :--- |
| `Idempotency-Key` | Header | 是（标注接口） | `string` (UUID) | 写操作幂等键 |
| `workspaceId` | Path | 是 | `string` (UUID) | 工作区 ID |
| `cursor` | Query | 否 | `string` (`minLength: 1`) | 服务端签发的分页游标，继续查询时原样传回 |
| `limit` | Query | 否 | `integer` (`1..200`, 默认 `50`) | 单页返回条数上限 |

### 1.3 基础标量与值类型

| 类型名 | 定义与校验规则 | 说明 |
| :--- | :--- | :--- |
| `Uuid` | `string`, `format: uuid` | 标准 UUID |
| `NullableUuid` | `string \| null`, `format: uuid` | 可为空的 UUID |
| `Version` | `integer`, `1..9007199254740991` | 乐观锁版本号（JS 安全整数范围） |
| `Revision` | `string`, 正则 `^(0\|[1-9][0-9]*)$` | 同步范围版本，客户端按字符串做相等比较 |
| `ScopeKey` | `string`, 正则 `^(me\|workspace:[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$` | `me` 为本人范围；`workspace:<小写UUID>` 为工作区范围 |
| `WorkspaceScopeKey` | `string`, 正则 `^workspace:[0-9a-f]{8}-...-[0-9a-f]{12}$` | 仅工作区范围键 |
| `NextCursor` | `string \| null`, 非空时 `minLength: 1` | 下一页游标，无更多数据时为 `null` |

### 1.4 请求严格性约束

- 所有标注 `additionalProperties: false` 或 `unevaluatedProperties: false` 的请求体均**禁止携带未定义字段**。
- 标有 `writeOnly: true` 的敏感字段（`password`、`refreshToken`）仅用于请求，永不出现在响应中。

### 1.5 统一错误响应（`application/problem+json`）

所有非 2xx 错误均返回 RFC 7807 风格的 `Problem` 对象：

| 字段 | 类型 | 必填 | 说明 |
| :--- | :--- | :---: | :--- |
| `type` | `string` (URI) | 是 | 错误类型 URI（如 `https://kaixu.example/errors/unauthenticated`） |
| `title` | `string` | 是 | 简短错误标题 |
| `status` | `integer` (`400..599`) | 是 | HTTP 状态码 |
| `code` | `string` | 是 | 业务错误码（如 `UNAUTHENTICATED`、`MEMBERSHIP_REVOKED`、`SNAPSHOT_CHANGED`） |
| `detail` | `string` | 是 | 面向调用方的可读错误描述 |
| `instance` | `string` (URI Reference) | 是 | 触发错误的请求路径（如 `/api/v1/me`） |
| `requestId` | `string` | 是 | 服务端请求追踪 ID |
| `scopeKey` | `ScopeKey` | 否 | 涉及同步范围的错误上下文 |
| `currentVersion` | `Version` | 否 | 版本冲突时的服务端当前版本号 |
| `errors` | `FieldError[]` | 否 | 字段级校验错误列表（每项含必填 `field`、`message`） |

**常见特殊错误响应与响应头**：

| 状态码 | 场景 | 额外响应头 / 典型 `code` |
| :---: | :--- | :--- |
| `401` | 凭据缺失、失效或无效 | 响应头 `WWW-Authenticate: Bearer`，`code: UNAUTHENTICATED` |
| `403` | 无权限或工作区访问权已撤销 | 撤权时 `code: MEMBERSHIP_REVOKED`，附带 `scopeKey` |
| `409` | 版本冲突或快照版本已变化 | 拉取快照过期时 `code: SNAPSHOT_CHANGED`，附带 `scopeKey` |
| `429` | 请求过于频繁 | 响应头 `Retry-After`（整数秒，`>= 1`） |
| `503` | 依赖服务不可用（数据库/Redis 等） | `Problem` |

---

## 2. 接口总览（共 20 个）

| 模块 | 方法 | 路径 | `operationId` | 鉴权 | 幂等键 | 说明 |
| :--- | :---: | :--- | :--- | :---: | :---: | :--- |
| 健康检查 | `GET` | `/healthz` | `getLiveness` | 否 | 否 | 存活探针 |
| 健康检查 | `GET` | `/readyz` | `getReadiness` | 否 | 否 | 就绪探针（DB + Redis） |
| 认证账号 | `POST` | `/auth/register` | `register` | 否 | 否 | 注册并建立会话 |
| 认证账号 | `POST` | `/auth/login` | `login` | 否 | 否 | 登录获取令牌 |
| 认证账号 | `POST` | `/auth/refresh` | `refreshSession` | 否 | 否 | 刷新会话令牌 |
| 认证账号 | `POST` | `/auth/logout` | `logout` | 是 | 否 | 撤销当前会话 |
| 认证账号 | `GET` | `/me` | `getMe` | 是 | 否 | 获取当前账号信息 |
| 工作区 | `GET` | `/workspaces` | `listWorkspaces` | 是 | 否 | 分页查询授权工作区 |
| 工作区 | `POST` | `/workspaces` | `createWorkspace` | 是 | 是 | 创建工作区 |
| 工作区 | `GET` | `/workspaces/{workspaceId}` | `getWorkspace` | 是 | 否 | 获取单个工作区 |
| 工作区 | `PATCH` | `/workspaces/{workspaceId}` | `updateWorkspace` | 是 | 是 | 更新工作区 |
| 工作区 | `POST` | `/workspaces/{workspaceId}:archive` | `archiveWorkspace` | 是 | 是 | 归档工作区 |
| 工作区 | `POST` | `/workspaces/{workspaceId}:restore` | `restoreWorkspace` | 是 | 是 | 恢复工作区 |
| 任务 | `GET` | `/tasks` | `listTasks` | 是 | 否 | 分页查询授权任务 |
| 任务 | `POST` | `/tasks` | `createTask` | 是 | 是 | 创建任务 |
| 任务 | `GET` | `/tasks/{taskId}` | `getTask` | 是 | 否 | 获取单个任务 |
| 离线同步 | `POST` | `/sync/scopes` | `reconcileSyncScopes` | 是 | 否 | 同步范围与撤权对账 |
| 离线同步 | `POST` | `/sync/push` | `pushOperations` | 是 | 否 | 批量推送离线操作 |
| 离线同步 | `GET` | `/sync/operations/{operationId}` | `getOperationReceipt` | 是 | 否 | 查询操作终态回执 |
| 离线同步 | `GET` | `/sync/pull` | `pullScopeSnapshot` | 是 | 否 | 分页拉取范围快照 |

---

## 3. 健康检查模块

### 3.1 存活探针

- **端点**：`GET /healthz`
- **`operationId`**：`getLiveness`
- **鉴权**：无
- **响应 `200 OK`**（`application/json`）：

| 字段 | 类型 / 固定值 | 必填 | 说明 |
| :--- | :--- | :---: | :--- |
| `status` | `const: "ok"` | 是 | 固定 `"ok"` |
| `service` | `const: "kaixu-api"` | 是 | 固定 `"kaixu-api"` |
| `env` | `string` | 是 | 运行环境标识 |
| `timezone` | `const: "Asia/Shanghai"` | 是 | 固定 `"Asia/Shanghai"` |

---

### 3.2 就绪探针

- **端点**：`GET /readyz`
- **`operationId`**：`getReadiness`
- **鉴权**：无
- **响应 `200 OK`**（数据库与 Redis 均就绪）：

```json
{
  "status": "ready",
  "checks": {
    "database": "ok",
    "redis": "ok"
  }
}
```

- **错误响应**：`503`（`Problem`）

---

## 4. 认证与账号模块

### 4.1 注册账号

- **端点**：`POST /auth/register`
- **`operationId`**：`register`
- **鉴权**：无
- **请求体**（`Register`，禁止未知字段）：

| 字段 | 类型 | 必填 | 约束 |
| :--- | :--- | :---: | :--- |
| `email` | `string` (`email`) | 是 | `maxLength: 254` |
| `password` | `string` (`writeOnly`) | 是 | `minLength: 8`, `maxLength: 128` |
| `displayName` | `string` | 是 | `minLength: 1`, `maxLength: 80` |
| `deviceId` | `Uuid` | 是 | 客户端设备标识 |

- **响应**：
  - `201 Created`：[`AuthTokens`](#81-account-与-authtokens)
  - 错误：`400`、`409`、`429`（含 `Retry-After`）、`503`

---

### 4.2 登录

- **端点**：`POST /auth/login`
- **`operationId`**：`login`
- **鉴权**：无
- **请求体**（`Login`，禁止未知字段）：

| 字段 | 类型 | 必填 | 约束 |
| :--- | :--- | :---: | :--- |
| `email` | `string` (`email`) | 是 | `maxLength: 254` |
| `password` | `string` (`writeOnly`) | 是 | `minLength: 1`, `maxLength: 128` |
| `deviceId` | `Uuid` | 是 | 客户端设备标识 |

- **响应**：
  - `200 OK`：[`AuthTokens`](#81-account-与-authtokens)
  - 错误：`400`、`401`、`429`、`503`

---

### 4.3 刷新会话令牌

- **端点**：`POST /auth/refresh`
- **`operationId`**：`refreshSession`
- **鉴权**：无
- **请求体**（禁止未知字段）：

| 字段 | 类型 | 必填 | 约束 |
| :--- | :--- | :---: | :--- |
| `refreshToken` | `string` (`writeOnly`) | 是 | `minLength: 1` |

- **响应**：
  - `200 OK`：[`AuthTokens`](#81-account-与-authtokens)
  - 错误：`400`、`401`、`429`、`503`

---

### 4.4 退出登录

- **端点**：`POST /auth/logout`
- **`operationId`**：`logout`
- **鉴权**：Bearer Token
- **请求体**：无
- **响应**：
  - `204 No Content`：当前会话已撤销（无响应体）
  - 错误：`401`、`503`

---

### 4.5 获取当前账号

- **端点**：`GET /me`
- **`operationId`**：`getMe`
- **鉴权**：Bearer Token
- **响应**：
  - `200 OK`：[`Account`](#81-account-与-authtokens)
  - 错误：`401`、`503`

---

## 5. 工作区模块

### 5.1 查询工作区列表

- **端点**：`GET /workspaces`
- **`operationId`**：`listWorkspaces`
- **鉴权**：Bearer Token
- **说明**：返回当前账号有权读取的工作区；省略 `status` 时默认只返回 `ACTIVE`。
- **Query 参数**：

| 参数 | 类型 | 必填 | 约束 |
| :--- | :--- | :---: | :--- |
| `kind` | `WorkspaceKind` | 否 | `COURSE \| PROJECT` |
| `status` | `WorkspaceStatus` | 否 | `ACTIVE \| ARCHIVED` |
| `q` | `string` | 否 | `minLength: 1`, `maxLength: 120` |
| `cursor` | `string` | 否 | `minLength: 1` |
| `limit` | `integer` | 否 | `1..200`，默认 `50` |

- **响应 `200 OK`**：

| 字段 | 类型 | 必填 | 说明 |
| :--- | :--- | :---: | :--- |
| `items` | [`Workspace[]`](#82-workspace-与-courserelation) | 是 | 当前页工作区列表 |
| `nextCursor` | `NextCursor` | 是 | 下一页游标，无更多数据时为 `null` |

- **错误响应**：`400`、`401`、`503`

---

### 5.2 创建工作区

- **端点**：`POST /workspaces`
- **`operationId`**：`createWorkspace`
- **鉴权**：Bearer Token
- **Header 参数**：`Idempotency-Key`（必填，UUID）
- **请求体**（`WorkspaceCreate`，展开 `allOf` 后禁止未知字段）：

| 字段 | 类型 | 必填 | 约束 |
| :--- | :--- | :---: | :--- |
| `id` | `Uuid` | 是 | 客户端生成的工作区 UUID |
| `kind` | `WorkspaceKind` | 是 | `COURSE \| PROJECT` |
| `name` | `string` | 是 | `minLength: 1`, `maxLength: 120` |
| `description` | `string \| null` | 否 | 描述文本 |
| `linkedCourseId` | `NullableUuid` | 否 | 关联课程工作区 ID |

- **响应**：
  - `201 Created`：[`Workspace`](#82-workspace-与-courserelation)
  - 错误：`400`、`401`、`404`、`409`、`503`

---

### 5.3 获取单个工作区

- **端点**：`GET /workspaces/{workspaceId}`
- **`operationId`**：`getWorkspace`
- **鉴权**：Bearer Token
- **Path 参数**：`workspaceId`（必填，UUID）
- **响应**：
  - `200 OK`：[`Workspace`](#82-workspace-与-courserelation)
  - 错误：`401`、`404`、`503`

---

### 5.4 更新工作区

- **端点**：`PATCH /workspaces/{workspaceId}`
- **`operationId`**：`updateWorkspace`
- **鉴权**：Bearer Token
- **Path 参数**：`workspaceId`（必填，UUID）
- **Header 参数**：`Idempotency-Key`（必填，UUID）
- **请求体**（`WorkspaceUpdate`，展开 `allOf` 后禁止未知字段）：

| 字段 | 类型 | 必填 | 约束 |
| :--- | :--- | :---: | :--- |
| `baseVersion` | `Version` | 是 | 乐观锁期望版本（`>= 1`） |
| `name` | `string` | 条件 | `minLength: 1`, `maxLength: 120` |
| `description` | `string \| null` | 条件 | 传 `null` 可清空，省略则不修改 |
| `courseRelation` | [`CourseRelationWrite`](#83-courserelationwrite请求用联合类型) | 条件 | 课程关联写操作 |

> [!IMPORTANT]
> **跨字段校验（`anyOf`）**：`name`、`description`、`courseRelation` 三者**至少必须提供其中一个**。

- **响应**：
  - `200 OK`：[`Workspace`](#82-workspace-与-courserelation)
  - 错误：`400`、`401`、`403`、`404`、`409`、`503`

---

### 5.5 归档工作区

- **端点**：`POST /workspaces/{workspaceId}:archive`
- **`operationId`**：`archiveWorkspace`
- **鉴权**：Bearer Token
- **Path 参数**：`workspaceId`（必填，UUID）
- **Header 参数**：`Idempotency-Key`（必填，UUID）
- **请求体**（`Version` RequestBody，禁止未知字段）：
  ```json
  { "baseVersion": 1 }
  ```
- **响应**：
  - `200 OK`：[`Workspace`](#82-workspace-与-courserelation)
  - 错误：`400`、`401`、`403`、`404`、`409`、`503`

---

### 5.6 恢复工作区

- **端点**：`POST /workspaces/{workspaceId}:restore`
- **`operationId`**：`restoreWorkspace`
- **鉴权**：Bearer Token
- **Path 参数**：`workspaceId`（必填，UUID）
- **Header 参数**：`Idempotency-Key`（必填，UUID）
- **请求体**（`Version` RequestBody，禁止未知字段）：
  ```json
  { "baseVersion": 2 }
  ```
- **响应**：
  - `200 OK`：[`Workspace`](#82-workspace-与-courserelation)
  - 错误：`400`、`401`、`403`、`404`、`409`、`503`

---

## 6. 任务模块

### 6.1 查询任务列表

- **端点**：`GET /tasks`
- **`operationId`**：`listTasks`
- **鉴权**：Bearer Token
- **说明**：返回有权读取的任务；省略 `workspaceId` 时返回全局授权结果。
- **Query 参数**：

| 参数 | 类型 | 必填 | 约束 |
| :--- | :--- | :---: | :--- |
| `workspaceId` | `Uuid` | 否 | 按所属工作区筛选 |
| `status` | `TaskStatus` | 否 | `TODO \| IN_PROGRESS \| COMPLETED` |
| `cursor` | `string` | 否 | `minLength: 1` |
| `limit` | `integer` | 否 | `1..200`，默认 `50` |

- **响应 `200 OK`**：

| 字段 | 类型 | 必填 | 说明 |
| :--- | :--- | :---: | :--- |
| `items` | [`Task[]`](#84-task) | 是 | 当前页任务列表 |
| `nextCursor` | `NextCursor` | 是 | 下一页游标 |

- **错误响应**：`400`、`401`、`404`、`503`

---

### 6.2 创建任务

- **端点**：`POST /tasks`
- **`operationId`**：`createTask`
- **鉴权**：Bearer Token
- **Header 参数**：`Idempotency-Key`（必填，UUID）
- **请求体**（`TaskCreate`，展开 `allOf` 后禁止未知字段）：

| 字段 | 类型 | 必填 | 约束 |
| :--- | :--- | :---: | :--- |
| `id` | `Uuid` | 是 | 客户端生成的任务 UUID |
| `title` | `string` | 是 | `minLength: 1`（去首尾空白后按共享规则校验 1~120 字符） |
| `workspaceId` | `NullableUuid` | 否 | 所属工作区 ID，`null` 表示收件箱/无工作区 |
| `description` | `string \| null` | 否 | 任务描述 |
| `priority` | `TaskPriority` | 否 | `LOW \| MEDIUM \| HIGH \| URGENT`，默认 `MEDIUM` |
| `deadlineDate` | `string \| null` (`date`) | 否 | 截止日期（如 `2026-12-20`） |
| `deadlineAt` | `string \| null` (`date-time`) | 否 | 精确截止时间戳 |

> [!IMPORTANT]
> **互斥校验（`TaskDates`）**：`deadlineDate` 与 `deadlineAt` **不能同时为非空字符串**（最多二选一）。

- **响应**：
  - `201 Created`：[`Task`](#84-task)
  - 错误：`400`、`401`、`403`、`404`、`409`、`503`

---

### 6.3 获取单个任务

- **端点**：`GET /tasks/{taskId}`
- **`operationId`**：`getTask`
- **鉴权**：Bearer Token
- **Path 参数**：`taskId`（必填，UUID）
- **响应**：
  - `200 OK`：[`Task`](#84-task)
  - 错误：`401`、`404`、`503`

---

## 7. 离线同步模块

典型同步顺序：`POST /sync/scopes`（对账与撤权检查）→ `GET /sync/operations/{operationId}`（补查不确定回执）→ `POST /sync/push`（批量提交离线操作）→ `GET /sync/pull`（按目标 `revision` 拉取快照）。

### 7.1 范围对账与撤权检查

- **端点**：`POST /sync/scopes`
- **`operationId`**：`reconcileSyncScopes`
- **鉴权**：Bearer Token
- **说明**：在回执查询和补传前对账。仅对该账号**历史确曾拥有访问权且当前失权**的已知范围返回 `revokedScopeKeys`；`scopes` 目录中未出现某项本身不代表需要本地清理。
- **请求体**（禁止未知字段）：

| 字段 | 类型 | 必填 | 约束 |
| :--- | :--- | :---: | :--- |
| `knownScopeKeys` | `ScopeKey[]` | 是 | 元素唯一（`uniqueItems: true`） |

- **响应 `200 OK`**：

| 字段 | 类型 | 必填 | 说明 |
| :--- | :--- | :---: | :--- |
| `scopes` | `Array<{ scopeKey: ScopeKey, revision: Revision }>` | 是 | 当前全部授权范围及最新版本号 |
| `revokedScopeKeys` | `WorkspaceScopeKey[]` | 是 | 明确撤权的工作区范围键列表（元素唯一） |

- **响应示例**：
  ```json
  {
    "scopes": [{ "scopeKey": "me", "revision": "12" }],
    "revokedScopeKeys": ["workspace:49041be1-29ea-4ebb-9b4d-65acefb2dbac"]
  }
  ```
- **错误响应**：`400`、`401`、`429`、`503`

---

### 7.2 批量推送离线操作

- **端点**：`POST /sync/push`
- **`operationId`**：`pushOperations`
- **鉴权**：Bearer Token
- **请求体**（禁止未知字段）：

| 字段 | 类型 | 必填 | 约束 |
| :--- | :--- | :---: | :--- |
| `operations` | [`SyncOperation[]`](#85-syncoperation) | 是 | `minItems: 1`, `maxItems: 100` |

- **请求示例**：
  ```json
  {
    "operations": [
      {
        "operationId": "71cd8145-3f19-4b9b-b8a6-5a7e1941f6d9",
        "type": "TASK_CREATE",
        "entityId": "b7b6e6c5-6081-4b4c-b939-89164b8e1a02",
        "payload": { "title": "准备项目汇报" }
      }
    ]
  }
  ```
- **响应 `200 OK`**：
  - 返回 `{ "results": OperationResult[] }`，严格按请求顺序排列；单项失败可与其他项成功并存。
  - 首次提交与同内容重试均返回同一确认版本。
  - 详见 [`OperationResult`](#86-operationresult-与-finaloperationresult)。
- **错误响应**：`400`、`401`、`413`（请求体过大）、`429`、`503`

---

### 7.3 查询操作终态回执

- **端点**：`GET /sync/operations/{operationId}`
- **`operationId`**：`getOperationReceipt`
- **鉴权**：Bearer Token
- **Path 参数**：`operationId`（必填，UUID）
- **响应**：
  - `200 OK`：[`FinalOperationResult`](#86-operationresult-与-finaloperationresult)（仅包含终态：`APPLIED` / `CONFLICT` / `REJECTED`）
  - 错误：`401`、`403`、`404`、`503`

---

### 7.4 分页拉取范围快照

- **端点**：`GET /sync/pull`
- **`operationId`**：`pullScopeSnapshot`
- **鉴权**：Bearer Token
- **Query 参数**：

| 参数 | 类型 | 必填 | 说明 |
| :--- | :--- | :---: | :--- |
| `scopeKey` | `ScopeKey` | 是 | 要拉取的同步范围 |
| `revision` | `Revision` | 是 | 对账返回的目标版本号 |
| `cursor` | `string` | 否 | 翻页游标（`minLength: 1`） |
| `limit` | `integer` | 否 | `1..200`，默认 `50` |

- **响应 `200 OK`**：[`SnapshotPage`](#87-snapshotpage)
- **错误响应**：
  - `400`、`401`、`404`、`429`、`503`
  - `403`：`MembershipRevoked`（`code: MEMBERSHIP_REVOKED`，附 `scopeKey`）
  - `409`：`SnapshotChanged`（`code: SNAPSHOT_CHANGED`，说明快照版本已变化，需重新调用 `/sync/scopes` 对账并从第一页重拉）

---

## 8. 核心数据模型（DTO / Schema）字典

### 8.1 `Account` 与 `AuthTokens`

**`Account`**（全部必填）：

| 字段 | 类型 | 说明 |
| :--- | :--- | :--- |
| `id` | `Uuid` | 账号 ID |
| `email` | `string` (`email`) | 邮箱 |
| `displayName` | `string` | 显示名称 |

**`AuthTokens`**（全部必填）：

| 字段 | 类型 | 说明 |
| :--- | :--- | :--- |
| `user` | `Account` | 当前账号信息 |
| `accessToken` | `string` (`minLength: 1`) | 访问令牌 |
| `refreshToken` | `string` (`minLength: 1`) | 刷新令牌 |
| `expiresIn` | `integer` (`>= 1`) | `accessToken` 过期前的秒数 |

---

### 8.2 `Workspace` 与 `CourseRelation`

- `WorkspaceKind` 枚举：`COURSE` | `PROJECT`
- `WorkspaceStatus` 枚举：`ACTIVE` | `ARCHIVED`
- `visibility` 枚举：`PERSONAL` | `SHARED`

**`Workspace`**（全部 13 个字段必填）：

| 字段 | 类型 | 说明 |
| :--- | :--- | :--- |
| `id` | `Uuid` | 工作区 ID |
| `ownerUserId` | `Uuid` | 所有者用户 ID |
| `kind` | `WorkspaceKind` | 类型 |
| `name` | `string` | 名称 |
| `description` | `string \| null` | 描述 |
| `status` | `WorkspaceStatus` | 状态 |
| `visibility` | `PERSONAL \| SHARED` | 可见性 |
| `courseRelation` | `CourseRelation` | 课程关联状态投影（见下表） |
| `allowedActions` | `string[]`（元素唯一） | 当前用户可执行的操作权限集合 |
| `version` | `Version` | 乐观锁版本号 |
| `createdAt` | `string` (`date-time`) | 创建时间 |
| `updatedAt` | `string` (`date-time`) | 更新时间 |
| `archivedAt` | `string \| null` (`date-time`) | 归档时间 |

**`CourseRelation`**（按 `state` 判别的 `oneOf` 联合类型，禁止未知字段）：

| `state` | 其他必填字段 | 说明 |
| :--- | :--- | :--- |
| `"NONE"` | 无 | 未关联课程 |
| `"PRIVATE"` | `label`: 固定 `"私人课程"` | 已关联课程，但当前用户无权访问该课程 |
| `"ACCESSIBLE"` | `courseId`: `Uuid`、`name`: `string`、`status`: `WorkspaceStatus` | 已关联课程且当前用户有权访问 |

---

### 8.3 `CourseRelationWrite`（请求用联合类型）

按 `action` 判别的 `oneOf` 联合类型，禁止未知字段：

| `action` | 其他必填字段 | 说明 |
| :--- | :--- | :--- |
| `"KEEP"` / `"CLEAR"` | 无 | 保持不变或清除关联课程 |
| `"SET"` | `courseId`: `Uuid` | 设置关联课程为指定课程 ID |

根据 [#45](https://github.com/CAPTCHA-Ma/KaiXu/issues/45) 和 [ADR-011 D2](https://github.com/CAPTCHA-Ma/KaiXu/issues/11#issuecomment-7646944631)，共享项目仅 `OWNER` 可显式 `CLEAR` 或 `SET`，目标课程须可读且为 `ACTIVE`。普通成员改名或修改说明时可省略 `courseRelation` 或传 `KEEP`，保留已归档或不可见的关联。交接后，无法读取原课程的新所有者和成员仍仅见 `PRIVATE` 和“私人课程”。

普通成员显式改绑或解除时，`PATCH` 返回 403 `FORBIDDEN`，不含 `scopeKey`。合法同步批次返回 200，对应的 `WORKSPACE_UPDATE` 项为 `REJECTED / FORBIDDEN`。这类拒绝不触发撤权清理，项目关联、业务版本和范围版本均保留。见 [W11-08/09 样例](examples/workspace-sync/README.md)。

---

### 8.4 `Task`

- `TaskStatus` 枚举：`TODO` | `IN_PROGRESS` | `COMPLETED`
- `TaskPriority` 枚举：`LOW` | `MEDIUM` | `HIGH` | `URGENT`

**`Task`**（全部 11 个字段必填，禁止未知字段，`deadlineDate` 与 `deadlineAt` 不同时非空）：

| 字段 | 类型 | 说明 |
| :--- | :--- | :--- |
| `id` | `Uuid` | 任务 ID |
| `title` | `string` | 标题 |
| `description` | `string \| null` | 描述 |
| `workspaceId` | `NullableUuid` | 所属工作区 ID |
| `status` | `TaskStatus` | 任务状态 |
| `priority` | `TaskPriority` | 优先级 |
| `deadlineDate` | `string \| null` (`date`) | 截止日期 |
| `deadlineAt` | `string \| null` (`date-time`) | 精确截止时间 |
| `version` | `Version` | 乐观锁版本号 |
| `createdAt` | `string` (`date-time`) | 创建时间 |
| `updatedAt` | `string` (`date-time`) | 更新时间 |

---

### 8.5 `SyncOperation`

通用外壳（禁止未知字段）：

| 字段 | 类型 | 必填 | 说明 |
| :--- | :--- | :---: | :--- |
| `operationId` | `Uuid` | 是 | 操作唯一 ID（幂等键） |
| `type` | 枚举（见下表） | 是 | 操作类型 |
| `entityId` | `Uuid` | 是 | 目标实体 ID |
| `baseVersion` | `Version` | 依 `type` 而定 | 乐观锁基线版本 |
| `dependsOn` | `Uuid[]`（元素唯一） | 否 | 前置依赖的 `operationId` 列表 |
| `payload` | `object` | 是 | 操作载荷（随 `type` 变化） |

**按 `type` 区分的 `oneOf` 变体约束**：

| `type` | `baseVersion` 要求 | `payload` 结构（均禁止未知字段） |
| :--- | :--- | :--- |
| `WORKSPACE_CREATE` | **禁止传递** | `WorkspaceCreateFields`（`kind`、`name` 必填；`description`、`linkedCourseId` 可选） |
| `WORKSPACE_UPDATE` | **必填** | `WorkspacePatchFields`（`name`、`description`、`courseRelation` 至少传一个） |
| `WORKSPACE_ARCHIVE` | **必填** | 空对象 `{}`（`maxProperties: 0`） |
| `WORKSPACE_RESTORE` | **必填** | 空对象 `{}`（`maxProperties: 0`） |
| `TASK_CREATE` | **禁止传递** | `TaskCreateFields`（`title` 必填；`workspaceId`、`description`、`priority`、`deadlineDate`/`deadlineAt` 可选且日期互斥） |

---

### 8.6 `OperationResult` 与 `FinalOperationResult`

**成功应用（`Applied`，禁止未知字段）**：

| 字段 | 类型 | 必填 | 说明 |
| :--- | :--- | :---: | :--- |
| `operationId` | `Uuid` | 是 | 对应操作 ID |
| `status` | `const: "APPLIED"` | 是 | 已应用 |
| `entityId` | `Uuid` | 是 | 实体 ID |
| `entityVersion` | `Version` | 是 | 确认后的新版本号 |

**失败 / 未应用（`OperationError`，禁止未知字段）**：

| 字段 | 类型 | 必填 | 说明 |
| :--- | :--- | :---: | :--- |
| `operationId` | `Uuid` | 是 | 对应操作 ID |
| `status` | `CONFLICT \| REJECTED \| SKIPPED \| RETRYABLE` | 是 | 见下方终态区分 |
| `code` | `string` | 是 | 错误码（如 `VERSION_CONFLICT`、`VALIDATION_FAILED`） |
| `scopeKey` | `ScopeKey` | 否 | 相关同步范围 |
| `currentVersion` | `Version` | 否 | 冲突时的当前版本 |
| `errors` | `FieldError[]` | 否 | 字段级校验错误 |

- **`FinalOperationResult`**（用于 `GET /sync/operations/{operationId}`）：仅包含 `APPLIED`、`CONFLICT`、`REJECTED`。
- **`OperationResult`**（用于 `POST /sync/push`）：包含 `FinalOperationResult` 外加非终态 `SKIPPED`、`RETRYABLE`。

---

### 8.7 `SnapshotPage`

| 字段 | 类型 | 必填 | 说明 |
| :--- | :--- | :---: | :--- |
| `scopeKey` | `ScopeKey` | 是 | 同步范围键 |
| `revision` | `Revision` | 是 | 快照版本号 |
| `complete` | `boolean` | 是 | 是否已是最后一页 |
| `nextCursor` | `NextCursor` | 是 | `complete == true` 时必须为 `null`；`complete == false` 时必须为非空字符串 |
| `items` | `Array<{ entityType, record }>` | 是 | 快照条目列表（每项禁止未知字段） |

**`items[]` 变体约束（`oneOf`）**：
- `entityType == "WORKSPACE"` → `record` 为 `Workspace`
- `entityType == "TASK"` → `record` 为 `Task`
