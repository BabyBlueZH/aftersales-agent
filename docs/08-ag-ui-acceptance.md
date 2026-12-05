# 工作台最小 AG-UI 接入和验收

## 阶段一：主工程核对

| 已有且复用 | 主工程路径 | 接入前尚缺 |
| --- | --- | --- |
| 空库迁移、演示账号及虚构订单、既有离线与真模型测试说明 | [README](../README.md)、[既有验收](04-demo-evaluation.md)、[MySQL 验证脚本](../scripts/Test-LocalMySql.ps1) | 本轮工作台流式验收和浏览器点击证据；既有真模型结果是工具冒烟，不是流式浏览器闭环 |
| 静态工作台、手动申报、保存/编辑、点击确认 | [界面](../src/main/resources/static/index.html)、[交互](../src/main/resources/static/app.js) | 工作台此前只等待一次 JSON 响应 |
| 归属校验、会话隔离、LangChain4j 只读工具调用、超时预算 | [会话入口](../src/main/java/dev/aftersales/assistant/AssistantController.java)、[工具循环](../src/main/java/dev/aftersales/assistant/AgentLoop.java)、[DeepSeek 适配](../src/main/java/dev/aftersales/assistant/ModelConfiguration.java)、[归属校验](../src/main/java/dev/aftersales/ticket/OrderQuery.java) | 真实工具查询完成后向浏览器报进度，超时终止本轮 |
| 草稿版本检查和确认事务 | [接口契约](02-contracts.md)、[确认入口](../src/main/java/dev/aftersales/ticket/DraftController.java)、[事务服务](../src/main/java/dev/aftersales/ticket/DraftService.java) | 本轮流式建议前后零工单，以及实际点击、同版本重放与最终行数的组合证据 |

主工程是本地非 Git 目录。开始写入前核对了活动会话和本机相关进程，未发现另一会话正在写该目录的迹象。未使用或改动练习版与发布仓库。

## 阶段二：实现范围

沿用同源登录、CUSTOMER 角色与 CSRF。以 `POST /api/assistant/events` 请求 SSE：

```json
{
  "threadId": "workbench-thread",
  "runId": "this-turn",
  "turn": {
    "orderId": 1001,
    "message": "我想申报少件，明细101，少了1件，情况：收到的商品比订单少一件",
    "resetContext": true
  }
}
```

请求是工作台自有封装，**不是** AG-UI SDK 的通用 `RunAgentInput`；响应采用 [AG-UI 事件结构](https://docs.ag-ui.com/sdk/js/core/events) 与 SSE `data: <JSON>\n\n`。不宣称 SDK 全量兼容。响应不缓存，每个阶段单独刷新：

| 实现事件 | 何时发出 |
| --- | --- |
| `RUN_STARTED`（`threadId`、`runId`） | 归属和请求校验通过后。非本人订单返回 HTTP 404，不开启 SSE。 |
| `CUSTOM`（`name: "aftersales.order_checked"`、`value: {"status":"checked"}`） | 模型实际请求且后端完成只读本人订单查询；不包含订单详情、提示词或工具参数。无需查单的追问不会发送这帧。 |
| `RUN_FINISHED`（`threadId`、`runId`、`result`） | 返回现有安全答复；超时、禁用等可预期降级仍返回同一结构，建议为空。 |
| `RUN_ERROR`（`code`、`message`） | 已开始流式响应但遇到未预期的应用错误；不输出异常详情。浏览器在断流时同样提示手动申报。 |

没有模型 token 流、通用客户端工具、流重连或事件重放。浏览器更换订单会中止旧流，忽略旧轮结果。流仅提供建议，不保存草稿、不建单。用户保存后，必须点击「确认并建单」；入口仍是 `POST /api/tickets/drafts/{id}/confirm`，使用已保存版本。手动入口不依赖 SSE。

## 阶段三：Mock 实测

2026-11-19，Windows / JDK 21.0.4 / Maven 3.9.11 / 独立 MySQL 8.0.43。项目根目录执行：

```powershell
.\scripts\Test-LocalMySql.ps1
```

实际结果：`Tests run: 16, Failures: 0, Errors: 0, Skipped: 0`，`BUILD SUCCESS`。

- [流式 Mock 集成测试](../src/test/java/dev/aftersales/ManualOrderIntegrationTest.java)用门闩阻止第二次模型响应；HTTP 客户端先读到 `RUN_STARTED` 和订单核对事件，才允许 Mock 返回草稿。曾测出 Spring 的流包装忽略普通 `OutputStream.flush()`；改用 Servlet `flushBuffer()` 后原断言通过。
- 客户 A 的订单 1002 属于客户 B：返回 404，无进度或订单详情；客服角色及缺 CSRF 的请求返回 403。
- 草稿建议和保存都不建单；确认后恰好新增一张。同草稿第 1 版重放返回同一工单号。既有测试另覆盖 8 路并发确认和旧版本拒绝。
- 注入超时的仅为测试配置：Mock 不响应，收到 `RUN_FINISHED.result.kind=TIMEOUT` 且没有建议、不建单，随后手动接口返回 201 并实际新增一张。
- 本机重跑后的测试报告在 `target/surefire-reports/dev.aftersales.ManualOrderIntegrationTest.txt`。此文档为保留的脱敏摘要，不留原始请求头、账号口令、提示词或凭证。

另用本机 Chrome（独立无头浏览器配置）执行 `.\scripts\Test-LocalMySql.ps1 -BrowserCheck mock`，对最终实现再次验证。浏览器使用工作台表单和按钮；重放使用浏览器实际捕获的确认路径和请求体。脱敏输出：

```jsonl
{"mode":"mock","events":["RUN_STARTED","aftersales.order_checked","RUN_FINISHED"],"result":"DRAFT"}
{"mode":"mock","orderId":1001,"itemId":101,"quantity":1,"progressVisible":true,"ticketsBeforeSuggestion":0,"ticketsAfterSuggestion":0,"ticketsAfterSave":0,"version":1,"status":200,"afterClick":1,"afterReplay":1,"sameTicket":true,"sameAsUi":true}
{"mode":"mock","mysqlBefore":0,"mysqlAfterReplay":1,"linkedDraft":1,"history":1}
```

## 阶段四：DeepSeek 浏览器实测

2026-11-19，本机 Chrome 157（无头、临时配置）+ 独立空 MySQL 8.0.43。启动一个从 Windows 用户环境继承现有配置的子进程，仅检查变量名是否存在，不检查密钥值：

```powershell
.\scripts\Test-LocalMySql.ps1 -BrowserCheck deepseek
```

使用现有 LangChain4j 适配器请求 DeepSeek 官方 API 的 `deepseek-flash`（关闭思考模式）。浏览器以虚构账号登录，真实提交工作台表单并操作保存、确认按钮。模型发出查单工具请求，后端在确认订单归属并完成工具查询后发送核对事件；前端显示明细 101、少件 1 的建议。点击前没有工单，确认后只出现一张；重放浏览器捕获的同草稿第 1 版请求返回原工单号，未增加工单或初始历史。实际进程退出码为 0。脱敏输出：

```jsonl
{"mode":"deepseek","events":["RUN_STARTED","aftersales.order_checked","RUN_FINISHED"],"result":"DRAFT"}
{"mode":"deepseek","orderId":1001,"itemId":101,"quantity":1,"progressVisible":true,"ticketsBeforeSuggestion":0,"ticketsAfterSuggestion":0,"ticketsAfterSave":0,"version":1,"status":200,"afterClick":1,"afterReplay":1,"sameTicket":true,"sameAsUi":true}
{"mode":"deepseek","mysqlBefore":0,"mysqlAfterReplay":1,"linkedDraft":1,"history":1}
```

以上是一次真模型闭环，不是准确率或稳定性评估。未对异常流的 `RUN_ERROR` 做故障注入，也未验公网代理或负载。没有改动发布仓库、推送或发布。
