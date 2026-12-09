# OpenCode Go (opencodego) 订阅支持 — 设计

- 日期：2026-12-09
- 状态：待批准
- 关联需求：新增 opencodego 订阅服务商；OpenAI API 兼容；每个请求自动附加 `x-opencode-session` 头；默认 URL `https://opencode.ai/zen/go/v1/chat/completions`

## 意图

用户订阅了 OpenCode Go，希望能在插件里像使用 OpenAI API 一样生成提交信息。服务端要求请求携带
`x-opencode-session` 头用于标识请求来源/会话，值为
`idea-git-commit-gen-{时间戳}-{3 位随机数}`。

## 目标

1. 设置页的 LLM client 下拉框新增 “OpenCode Go” 选项。
2. 默认 URL 为 `https://opencode.ai/zen/go/v1/chat/completions`，可在 Module 配置对话框中修改。
3. 复用 OpenAI chat-completions 协议：相同的 JSON 请求体、SSE 流式解析、可选的 `reasoning_effort`；
   认证按 OpenAI 规范使用 `Authorization: Bearer {apiKey}`。
4. 每个发往该服务商的 HTTP 请求（包括 “Check Config” 校验请求）自动附加：
   `x-opencode-session: idea-git-commit-gen-{epoch 毫秒}-{3 位随机数}`。

## 更新（2026-12-09，实测修正）

最初按 `x-api-key: {apiKey}` 实现。实测 `https://opencode.ai/zen/go/v1/chat/completions`：

- 缺少 `x-opencode-session` → 400 `MissingSessionID`；
- 带 session、无认证 → 401 `OpenCode Go requires an API key`；
- 带 session + `x-api-key` → 仍为 401 `OpenCode Go requires an API key`（该头被忽略）；
- 带 session + `Authorization: Bearer sk-test` → 401 `Invalid credential`（认证头被识别）。

官方文档 `https://opencode.ai/docs/console/go/` 也使用 `Authorization: Bearer $OPENCODE_API_KEY`。
因此认证改为标准 Bearer，`x-api-key` 方案废弃。
5. 模型 ID 不预置，Module 下拉框留空、可编辑，由用户自行填写（与 OpenAI API 选项一致）。

## 非目标

- 不预置 OpenCode Go 的模型 ID 列表。
- 不修改其他服务商的请求头或行为。
- 不为 OpenCode Go 增加特殊的响应解析或错误处理。

## 方案对比

1. **在 `OpenAIUtil` 内按 client 常量特判**：改动最少，但把通用 HTTP 工具与服务商耦合，且
   `AIService.validateConfig` 拿不到 client，校验路径仍要另行处理。不采用。
2. **给 `OpenAIUtil` / `AIService` 增加通用的额外 header 通道**（采用）：生成与校验共用同一条
   构造连接的路径；其他服务商传空 Map，行为完全不变；header 生成逻辑可单元测试。
3. **复用 “OpenAI Compatible” 客户端，只改默认 URL**：无法只为该服务商附加 header（除非按 URL
   嗅探），也无法让默认 URL 随服务商切换。不采用。

## 设计细节

### 1. 服务商注册（`Constants`）

- 新增常量：`OpenCodeGo = "OpenCode Go"`。
- `LLM_CLIENTS` 中加在 `OpenAI_Compatible` 之后。
- `CLIENT_MODULES`：`new String[]{""}`（可编辑下拉框，用户自填模型 ID）。
- `moduleConfigs`：默认 `new ModuleConfig("https://opencode.ai/zen/go/v1/chat/completions", "")`。
- `CLIENT_HELP_URLS`：`https://opencode.ai/zen`（帮助文案中的可点击链接）。
- `getHelpText` 增加 case：说明这是 OpenAI 兼容端点、粘贴 OpenCode Zen 的 API Key、模型 ID 需自行填写。
- `supportsReasoningEffort`：OpenCode Go 使用 OpenAI 格式，默认支持，无需加入排除列表。

### 2. 新服务实现 `OpenCodeGoService`

- `generateCommitMessageStream` → 调用 `OpenAIUtil.getAIResponseStream(Constants.OpenCodeGo, ..., requestHeaders(""), true)`。
- `checkNecessaryModuleConfigIsRight` → `OpenAIUtil.checkNecessaryModuleConfigIsRight(Constants.OpenCodeGo)`。
- `requestHeaders(apiKey)` → 返回 `Map.of("x-opencode-session", newSessionId())`；
  **每次调用生成新的 session 值**（用户已确认）。
- 不覆盖 `addBearerAuthorization()`，沿用接口默认值 `true`，由 OpenAIUtil 发送 `Authorization: Bearer {apiKey}`。
- `newSessionId()`：`idea-git-commit-gen-{System.currentTimeMillis()}-{String.format(Locale.ROOT, "%03d", ThreadLocalRandom.current().nextInt(1000))}`。
  随机数为 000–999，始终 3 位。

### 3. 通用额外 header 通道

- `AIService` 增加：
  - `default Map<String, String> requestHeaders(String apiKey) { return Map.of(); }`；
  - `default boolean addBearerAuthorization() { return true; }`。
  默认 `validateConfig` 用这两个方法构造请求，使 “Check Config” 请求也带认证与 session 头。
- `OpenAIUtil`：
  - `getHttpURLConnection(..., reasoningEffort, extraHeaders, addBearerAuthorization)` 新重载；
    旧重载以空 Map + `true` 委托，现有调用方不变。
  - `getAIResponseStream(..., extraHeaders, addBearerAuthorization)` 新重载；旧重载以空 Map + `true` 委托。
  - `addBearerAuthorization` 为 `true` 时设置 `Authorization: Bearer {apiKey}`，为 `false` 时跳过；
    额外 header 在标准请求头之后逐个 `setRequestProperty`。

### 4. 分发与文档

- `CommitMessageService.getAIService` 增加 `case Constants.OpenCodeGo -> new OpenCodeGoService()`。
- `README.md` 支持的服务商列表、`plugin.xml` 的 description 服务商列表各加一项。

## 测试

- `OpenCodeGoServiceTest`（纯 JUnit）：
  - `newSessionId()` 匹配 `idea-git-commit-gen-\d+-\d{3}`；
  - `requestHeaders(apiKey)` 只含 `x-opencode-session`（不含 `x-api-key`），且值匹配上述格式；
  - 连续两次调用的值不同（时间戳毫秒相同的情况下随机数也有 1/1000 碰撞概率，测试只断言格式与 header 存在性，避免偶发失败）。
- `OpenCodeGoIntegrationTest`（`BasePlatformTestCase` + 本地 `HttpServer`，参考 `RequestTimeoutIntegrationTest`）：
  - `validateConfig` 请求携带 `Authorization: Bearer {apiKey}` 与 `x-opencode-session`，且不带 `x-api-key`；
  - `generateCommitMessageStream` 请求携带相同 header，且能正确解析 SSE 内容；
  - 两次请求的 session 值不同。
- 现有测试必须全部通过。

## 我的自行决定（可纠正）

- 显示名用 `OpenCode Go`（复数列表里不写 “opencodego”）。
- 帮助链接用 `https://opencode.ai/zen`。
- 时间戳使用 epoch 毫秒（13 位）。
- 随机数使用 `%03d`，即允许前导零（000–999）。
