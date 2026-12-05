# 项目逐课讲解：从跑通到能独立解释

适合做过 Java 课程项目、第一次读完整 AI 应用后端的同学。不要背术语，先做一次操作，再沿请求查代码，最后用断言证明你理解的结果。按 01–08 顺序，每次学一课。讲义是学习材料，不代表你已经掌握或做过这些练习。

## 开学前：项目验收到哪一步

这是**本地可复现的实习作品集项目**：用户能查自己的订单并申报少件，客服可处理，用户可查进度；AI 可建议草稿，但不能代替用户建单。离线套件覆盖权限、事务、超时和并发；真实 DeepSeek 工具往返另有测试。它**不是**生产售后服务：只有虚构种子数据、演示账户和一种申报类型，不包含真实退款、补寄、生产账户管理、压测或部署验收。

| 要证明什么 | 做法 | 合格证据 |
| --- | --- | --- |
| 可以运行 | 按 [README](../README.md) 启动 Mock 演示 | 浏览器能登录，看到订单及商品 |
| 手动业务闭环 | 按 [演示脚本](06-demo-script.md) 从申报走到结案 | 工单号能在用户和客服界面对应，进度有三条，不显示他人记录 |
| 安全边界与并发 | 跑临时 MySQL 离线套件 | 越权不返回数据、旧版本不创建工单、8 路同版本确认只生成一条工单及一条初始历史 |
| 真模型可用 | 另跑真模型冒烟 | 工具的随机校验码可被模型复述；样例订单查到、草稿合法、工单数量没变 |
| 模型效果有实测 | 查看 [评测记录](04-demo-evaluation.md) | DeepSeek 全量 8/11、轻量 9/11，有失败样例和评分口径；不把样本分数当线上准确率 |

先用 Mock 跑课，不需要 API Key。打开浏览器开发者工具的「网络」，过滤 `/api/`，观察请求路径、请求体和响应。**不要截图 Cookie、CSRF token、演示口令或 API Key**。临时数据库退出后会清理，请先保存你自己的实验记录。以下命令均在项目根目录 PowerShell 运行；实测结果和“预期看到什么”不要混写。

## 01｜先跑通手动建单：浏览器点提交后发生了什么

**先做。** 启动演示脚本后用 `customer-a` 登录，选已签收的订单 `1001`、明细 `101`，申报少 1 件。记录回执里的工单 ID；在「我的工单」打开同一条记录。先不点 AI。

```powershell
$env:AFTERSALES_DEMO_PASSWORD = Read-Host '设置本机演示口令（至少 12 字符）' -MaskInput
$env:AFTERSALES_ASSISTANT_MODE = 'mock'
.\scripts\Test-LocalMySql.ps1 -Demo
```

**沿代码找。** 打开 [app.js](../src/main/resources/static/app.js)：`submission` 组装订单、明细、少件数量和描述，`api` 发 `POST /api/tickets`；[CustomerController.java](../src/main/java/dev/aftersales/ticket/CustomerController.java) 的 `createTicket` 从 `Principal` 拿当前用户，用 `@Valid` 做入参校验；[TicketService.java](../src/main/java/dev/aftersales/ticket/TicketService.java) 的 `create` 开启事务，复用 `createFromDraft` 做业务校验；[TicketMapper.java](../src/main/java/dev/aftersales/ticket/TicketMapper.java) 分别写工单和初始历史。成功返回 HTTP 201 和回执，浏览器再查工单。

```text
点击提交
  → POST /api/tickets {订单, 明细, 数量, 描述}
  → Controller 取登录人，检查字段形状
  → Service 查本人已签收订单，检查商品归属和购买数量
  → 同一事务写工单 + SUBMITTED 历史
  → 201 + ticketId → 浏览器查详情
```

**讲透。** `@Positive` 能识别数量不是正数，却不知道买了几件。上限属于业务规则，必须去查订单数据。前端控件只是提醒，不能作为数据正确性的证据。

**过关。** 用自己的话回答：“买了 3 件，申报 4 件，哪一层有足够信息拒绝？成功后工单 ID 从哪来的？”提示：不是按钮、也不是模型。

## 02｜登录态、角色和订单归属有什么区别

**先做。** 分别登录两个客户，观察订单列表：`customer-a` 能看到 1001、1003，`customer-b` 能看到 1002。按第 01 课建单后，用另一个客户账号确认该工单不在列表内。角色、查单与越权的严格验证用自动化测试，不以界面是否隐藏按钮为准。

**沿代码找。** [SecurityConfiguration](../src/main/java/dev/aftersales/config/SecurityConfiguration.java) 定义了客户、客服路径的角色权限；[SessionController](../src/main/java/dev/aftersales/config/SessionController.java) 返回当前账号与请求所需的 CSRF 信息；[OrderQuery](../src/main/java/dev/aftersales/ticket/OrderQuery.java) 和 [OrderMapper](../src/main/java/dev/aftersales/ticket/OrderMapper.java) 用 `orderId + customer` 查订单，查不到返回 404；[TicketMapper](../src/main/java/dev/aftersales/ticket/TicketMapper.java) 对客户工单也用归属条件。

**讲透。** 登录回答“你是谁”；角色回答“你能不能用客服入口”；归属回答“你能不能看这一笔”。此项目是表单登录与会话，不是 JWT；CSRF 校验也不能替代归属校验。请求里给编号不等于给权限。

**过关。** 在 [ManualOrderIntegrationTest](../src/test/java/dev/aftersales/ManualOrderIntegrationTest.java) 的 `enforcesOwnershipAndCreatesOnlyTheValidReport` 找一条角色拒绝、一条归属拒绝。预期：客服走客户查单入口是 403；另一客户查该订单是 404。解释两者为什么不同。

## 03｜事务与状态：工单和状态历史为何一起写

**先做。** 在客服会话找到待受理工单，依次“开始处理”“标记结案”；回客户会话刷新查详情。预期历史为 `SUBMITTED → IN_PROGRESS → RESOLVED`。结案不是退款。然后看 `handlesTheManualTicketWithRoleAndStatusChecks`，找出“不允许跳步且历史不变”的断言。

**沿代码找。** [SupportController](../src/main/java/dev/aftersales/ticket/SupportController.java) 把目标状态交给 `TicketService.transition`；Service 按旧状态决定唯一合法下一步；`TicketMapper.transition` 的更新条件带旧状态，更新不为一行就拒绝；成功后同一事务写入历史。表从 [V1 迁移](../src/main/resources/db/migration/V1__orders_and_tickets.sql) 建立；样例单在 [种子 SQL](../src/main/resources/db/demo/R__seed_demo_orders.sql) 中。

**讲透。** 判断“下一步合法的吗”解决业务问题；更新 SQL 仍要求旧状态匹配，避免用过期状态写一遍历史；事务保证更新和历史要么一起提交、要么一起回滚。冒烟测试证明事务回滚能工作，**并不等同于**这里已专门模拟每一个 SQL 写失败的分支。

**过关。** 如果客服读取到“待受理”，但另一条请求先更新成“处理中”，这次带旧状态的更新会影响几行？为什么它不能再写一条“处理中”历史？

## 04｜Agent 循环：工具是谁执行的，模型拿到了什么

**先做。** 选订单 1001，在助手输入「我想申报少件，明细101，少了1件，情况：盒子只有两件」。预期看到条款引用与草稿建议，还没有新工单回执。再看单测 `roundTripReturnsOnlyDraftAndVerifiedCitations`，观察第二轮请求确实包含工具结果。

**沿代码找。** [AssistantController](../src/main/java/dev/aftersales/assistant/AssistantController.java) 先查归属，按会话、账号、订单保留最多四条用户输入，换订单清空旧上下文；[AgentLoop](../src/main/java/dev/aftersales/assistant/AgentLoop.java) 的 `exchange` 把条款和已选订单号交给模型；模型返回 `lookup_current_order` 请求；Java 检查白名单、参数和订单号，再通过当前账号的查询函数取摘要，带原调用 ID 回传；最后 `interpret` 校验输出。实现最多三轮模型调用、两次工具请求，重复查同一订单可复用已取得的摘要。

```text
用户描述 → Java 检查当前订单 → 模型请求查单
         ← Java 执行只读查询并回传工具结果
         → 模型返回结构化建议 → Java 复核引用、商品与数量
```

**讲透。** “模型用了工具”不等于“模型直连数据库”。模型只能返回请求；工具、身份与读写权限由 Java 决定。建议是一个待用户检查的对象，不是数据库中的工单。看 `unknownToolsAndMismatchedOrderNeverReachLookup`：断言不只是“返回拒绝”，还有查询执行次数为零。

**过关。** 解释为什么用 Mock 验证边界、用本地 HTTP 契约测试看序列化、再用真模型验收。三个测试层分别能证明什么、不能证明什么？

## 05｜条款检索、引用验证和模型降级

**先做。** 换订单清空对话后，分别问「工单进度怎么看？」和「盒子是什么颜色？」。前者参考进度条款，后者在干净上下文里应无命中并提示手动。用 `off` 重新启动演示，验证关闭助手后仍能走第 01、03 课的链路。

**沿代码找。** [PolicyCatalog](../src/main/java/dev/aftersales/assistant/PolicyCatalog.java) 对 [版本化条款](../src/main/resources/policies/aftersales-1.json) 做关键词匹配；全量评测则把全部条款给模型。回到 `AgentLoop.interpret`：只接受当轮可用条款的 ID 和版本，显示程序找到的条款原文，不把模型随意写的政策当事实。**引用存在不等于引用相关**，所以评测还对照预期引用集合。

**讲透。** [ModelConfiguration](../src/main/java/dev/aftersales/assistant/ModelConfiguration.java) 的 DeepSeek 单次请求上限是 8 秒且受剩余预算约束，`AgentLoop.run` 另有整体等待预算（默认 12 秒），到期尝试取消并降级。普通手动入口不依赖模型。没有依据只提示用户改用手动表单，**不是已经自动转给客服**。

**过关。** 在 [AgentLoopTest](../src/test/java/dev/aftersales/assistant/AgentLoopTest.java) 中找到伪造引用和模型卡住的断言。说清“提示手动申报”与“实际创建工单”的区别。

## 06｜草稿版本与幂等：为什么八次确认还是一张单

**先做。** 用 Mock 生成建议，先保存第 1 版；把数量从 1 改为 2 并更新到第 2 版。确认前没有工单；确认后出现工单回执。旧版和并发不要靠双击界面验证，跑对应集成测试：

```powershell
.\scripts\Test-LocalMySql.ps1 -Test 'ManualOrderIntegrationTest#rejectsStaleDraftAndConcurrentConfirmationReturnsOneReceipt'
```

**沿代码找。** [DraftController](../src/main/java/dev/aftersales/ticket/DraftController.java) 区分保存、修改、确认三条接口；[DraftService.confirm](../src/main/java/dev/aftersales/ticket/DraftService.java) 的事务里，[DraftMapper.lockOwned](../src/main/java/dev/aftersales/ticket/DraftMapper.java) 按“草稿 ID + 当前用户”锁住记录，再判断是否已确认、版本是否匹配。通过后调用同一建单逻辑。[V2 迁移](../src/main/resources/db/migration/V2__ticket_drafts.sql) 的唯一约束绑定 `draft_id + draft_version`。

**讲透。** 请求 A 先拿锁，成功后写工单；请求 B 等 A 提交，发现同一版本已确认，直接返回 A 的工单号。版本解决“确认的是不是你看到的内容”；行锁解决“多个确认怎么排序”；唯一约束兜底“不重复落库”。这里保证的是**同一草稿版本的确认幂等**，不是同一订单永久只能申报一次，也不是手动接口自动幂等。

**过关。** 去测试中找四个证据：旧版 409、八个回执同号、数据库只有一条工单、初始历史也只有一条。想一想：如果 A 已提交但客户端没收到响应，如何安全重试？

## 07｜读测试报告并解释真模型实测

**先做。** 跑完整离线套件，再用 [验收记录](04-demo-evaluation.md) 对照真实结果。真模型测试会调用付费 API，学习走读不必重复烧额度；若要复测，按 README 先冒烟再评测。

```powershell
.\scripts\Test-LocalMySql.ps1
```

**沿代码找。** [DatabaseSmokeTest](../src/test/java/dev/aftersales/DatabaseSmokeTest.java) 查 MySQL 版本及库名、验证回滚；[ManualOrderIntegrationTest](../src/test/java/dev/aftersales/ManualOrderIntegrationTest.java) 走真实 HTTP 与数据库；[DeepSeekWireContractTest](../src/test/java/dev/aftersales/assistant/DeepSeekWireContractTest.java) 验证实际请求体与回传 ID，但对端是本地模拟；[DeepSeekToolSmokeTest](../src/test/java/dev/aftersales/assistant/DeepSeekToolSmokeTest.java) 才调用官方 `deepseek-flash`；[PolicyComparisonTest](../src/test/java/dev/aftersales/assistant/PolicyComparisonTest.java) 对比同一批题。

**讲透。** 测试通过表示评测跑全、评分器工作，**不是模型 11 题都对**。真实一轮对照：全量 8/11、轻量 9/11，累计条款 33 比 14。轻量组仍有过度引用；条款条数不是 token 或响应时间。接口不可用归为 `UNAVAILABLE`，草稿数量错是 `MISS`。

**过关。** 用三句话说清“改了什么、没改什么、能得出什么”：只换输入条款选法，模型、题集和评分口径相同；样本只有 11 条各跑一轮；不能推断通用收益。

## 08｜把项目讲给面试官：能改一个规则才算理解

**口述练习。** 先讲业务，再讲一个你能验证的问题，不背技术栈名单：

> 这是一个订单少件申报作品集。手动流程不依赖 AI；AI 只读查单、给引用和草稿，用户确认才建单。同一草稿版本并发提交时，后端锁住草稿并复用已生成的工单号；我可以用真实 MySQL 测试解释为什么八个回执最终只对应一条工单。

这是一段练习口径。面试时只说自己实际跑过、改过、能解释的部分，不把辅助搭建写成独立从零完成，不写虚构实习或提效数据。

**小改动练习。** 在练习副本里加一条需求：“每次少件申报最多 2 件，同时仍不能超过购买数量。”先在 `ManualOrderIntegrationTest` 设计一条案例：订单 1001 明细 101 买了 3 件，申报 3 应被拒且没有新增工单，申报 2 应通过；跑出预期失败，再改 `TicketService.validate`，复跑。检查手动、草稿保存和确认是否走同一规则；进一步思考 AI 草稿及时提示和前端上限怎样与后端对齐。**练习不是当前产品规则，不要直接改正式演示目录。**

**最终验收你自己。** 能演示两条链路、能定位 Controller/Service/Mapper、能说明拒绝和并发为什么发生、能改一个小规则并用测试证明。每学完一课写三行：我做了什么、证据是什么、我还解释不清什么。

## 自测参考：先口述，再对答案

| 课 | 关键答案 |
| --- | --- |
| 01 | 申报 4 件违反购买数量上限，由 Service 查订单并拒绝；正常单号由 Service 生成 UUID，随服务器回执返回。 |
| 02 | 客服触达仅客户可用的路径被角色规则拒绝，返回 403；客户访问他人的记录时，归属查询匹配不到，返回 404。 |
| 03 | 旧状态已经变了，条件更新影响 0 行；Service 在写历史前就拒绝请求。 |
| 04 | Mock 可复现工具越权、伪造引用和超时；本地 HTTP 对端能检查实际请求格式；真实调用才证明提供方能请求工具并使用返回结果。 |
| 05 | 手动提示没有工单号、没有入库；用户主动提交且收到服务器回执时，才算申报成功。 |
| 06 | 用原草稿 ID 和确认版本重试，不另建草稿。已确认分支返回原单号；旧版与修改后的新版不混用。 |
| 07 | 只改变输入条款选法；一次 11 题的小样本显示本轮输入更少、严格正确多一题，不能证明普遍领先。 |
| 08 | 把数量规则放在公共业务校验；既验证 2 件放行与 3 件拒绝，也检查草稿入口复用规则。不要用前端禁用作为后端验收证据。 |
