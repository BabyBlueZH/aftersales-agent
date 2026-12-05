# 接口与事务契约

## 手动闭环

- 客户从登录态查本人订单、工单列表或详情；不是本人的订单或工单一律按不存在处理。
- 少件申报必须对应本人已签收订单的一条明细，数量是 1 到购买数量之间的整数，描述非空。手动提交与草稿确认共用建单服务。
- 客服只能按 `SUBMITTED → IN_PROGRESS → RESOLVED` 处理；状态更新与历史记录同事务，禁止跳步。客户不能修改状态，工单状态不表示退款已完成。

## 助手与确认

- 助手只能请求查本人当前订单、读取售后条款；工具校验白名单、参数和归属。调用与等待都有预算，超时后的结果不能再推进会话。
- 工单草稿由 Java 校验并保存；内容含订单明细、少件数量、问题描述、版本。编辑后版本递增，旧版本不可首次确认。
- 确认从已登录用户发起，事务内锁定草稿、检查已创建的同版本工单或校验当前版本和所有业务字段，然后写工单与初始历史；唯一约束绑定草稿与确认版本。并发重复确认返回同一工单号。
- 已确认草稿不再编辑；如确需重新申报，另建草稿。防重复确认不等于按订单号禁止后续申报。

## 业务条款与引用

采用可版本化的演示政策，以条款编号和版本定位原文。引用必须来自本轮实际提供的条款；没有可靠依据就不输出政策结论。后端验收用同一批问题分别输入全量条款和轻量检索结果，记录答案、引用与无依据降级，不预设检索一定更好。

## 首版 HTTP 接口

登录由 Spring Security 处理。`GET /api/session` 返回当前账号和 CSRF 请求头信息；所有修改请求都须带上该请求头。

| 接口 | 输入与用途 |
| --- | --- |
| `GET /api/orders`、`GET /api/orders/{id}` | 本人订单与明细 |
| `POST /api/tickets` | 手动建单：`orderId`、`itemId`、`missingQuantity`、`description` |
| `GET /api/tickets`、`GET /api/tickets/{id}` | 本人工单和状态历史 |
| `GET /api/support/tickets`、`GET /api/support/tickets/{id}` | 客服队列及工单详情 |
| `PATCH /api/support/tickets/{id}/status` | 客服提交下一步 `status` |
| `POST /api/assistant/chat` | 当前订单 `orderId`、用户 `message`，可用 `resetContext` 清除同订单历史；返回引用、追问、建议或降级 |
| `POST /api/assistant/events` | 工作台使用的 SSE 入口，沿用原会话和角色规则；事件与请求详见 [AG-UI 接入和验收](08-ag-ui-acceptance.md) |
| `POST /api/tickets/drafts` | 用户保存草稿，字段与手动建单相同，不写工单 |
| `PUT /api/tickets/drafts/{id}` | 发送当前 `version` 和编辑后的 `submission` |
| `POST /api/tickets/drafts/{id}/confirm` | 确认指定 `version`；同版本重试返回原工单号 |
