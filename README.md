# 订单售后工单系统（含受控 AI 助手）

面向 Java 后端实习的独立作品集项目。首版只处理已签收订单的少件申报：用户提交、客服处理、用户查进度。AI 可查本人订单、引用条款、追问信息并建议草稿；它不能建单、改状态、承诺退款。关闭模型后，手动流程应独立可用。

- Java 21 · Maven · Spring Boot 4.1.2 · MyBatis-Plus Boot 4 starter 3.5.18.1 · MySQL 8.0 · LangChain4j 1.23.0。
- Java 单体。首版不依赖 Python 服务、Redis、MQ、MCP、向量库或多 Agent。
- 默认用 Mock 演示；DeepSeek 官方 API 的 `deepseek-flash`（非思考模式）已通过浏览器闭环验收。演示只用虚构数据。

## 一键演示

[桌面工作台截图](docs/demo-workspace.png) · [客服处理台](docs/demo-support.png) · [手机界面](docs/demo-mobile.png)

安装 JDK 21、Maven 和 MySQL Server 8.0 后，在项目目录的 PowerShell 运行：

```powershell
$env:AFTERSALES_DEMO_PASSWORD = Read-Host '设置本次演示口令（至少 12 字符）' -MaskInput
.\scripts\Test-LocalMySql.ps1 -Demo
```

打开 [本机演示页](http://127.0.0.1:8080/)。使用 `customer-a`、`customer-b` 或 `support` 登录，三者共用刚设置的**仅本机演示口令**。按 `Ctrl+C` 结束演示；临时实例不保留业务数据。默认使用 Mock，将 `AFTERSALES_ASSISTANT_MODE` 设为 `off` 可演示纯手动流程。需要保留订单时，先自行创建专用 MySQL 库与账号，按样例配置设置环境变量，再运行 `mvn spring-boot:run`（样例文件不会自动加载）。不要用个人真实资料、课程数据库或公网环境运行演示账户。

## 本地验证

Windows 下安装 JDK 21、Maven 和 MySQL Server 8.0，将 `mvn.cmd`、`mysql.exe` 加入 PATH。PowerShell 进入项目根目录：

```powershell
mvn -B -ntp test
.\scripts\Test-LocalMySql.ps1
```

普通 Maven 测试默认跳过真实数据库测试。脚本用 MySQL 安装目录中的 `mysqld.exe` 启动临时本地实例并运行集成测试，不使用已运行的课程数据库，无需提供 root 密码。应用运行配置通过 `AFTERSALES_DB_URL`、`AFTERSALES_DB_USER`、`AFTERSALES_DB_PASSWORD` 提供，不提交密码或模型 Key。

## 工作台实时进度与复跑

工作台以 SSE 展示「正在核对 → 已核对本人订单 → 本轮结果」，使用 AG-UI 的运行事件和一个订单核对扩展事件。模型只查询和提出草稿建议；保存草稿不建单，只有用户点击确认才调用原有版本化确认接口。手动申报不依赖助手。

在有 Node.js 24 和 Chrome 的 Windows 上，从项目根目录执行。每条命令各起一个空的临时 MySQL 实例，由 Flyway 建表并装载虚构订单；浏览器检查结束后清理临时环境。非默认浏览器安装位置可传 `-ChromiumPath`。

```powershell
.\scripts\Test-LocalMySql.ps1 -BrowserCheck mock
.\scripts\Test-LocalMySql.ps1 -BrowserCheck deepseek  # 需要新终端继承 DEEPSEEK_API_KEY；可能产生费用
```

- **Mock 实测**：临时 MySQL 套件 16 项全通过。客户端在 Mock 最终答复前收到进度；他人订单返回 404；超时后手动申报成功。Chrome 验证保存草稿前后都是 0 张，点击后 1 张，同版本重放仍为 1 张且工单号相同。
- **DeepSeek 实测**：真实 Chrome 访问本机工作台，模型查本人订单 1001 并返回明细 101、少 1 件的草稿。确认前 0 张，点击后 1 张；同一请求重放返回 HTTP 200 和相同工单号。MySQL 最终 1 张工单、1 条初始历史。
- **未验范围**：未对异常流的 `RUN_ERROR` 做故障注入，未做公网代理/负载测试；不宣称兼容完整 AG-UI SDK。脱敏证据、事件与边界见[工作台验收记录](docs/08-ag-ui-acceptance.md)。

**亲手复跑一条**：按「一键演示」启动空库 Mock，以 `customer-a` 登录，选订单 `1001` →「填入示例」→「发送给助手」→「保存草稿」。此时下方仍无工单；点击「确认并建单」后应只出现一张。要检查同版本重放，用上面的 Mock 浏览器命令；它会重放实际捕获的确认请求并核对 MySQL。

## 当前进度

已在 Windows 的 JDK 21.0.4、Maven 3.9.11、MySQL 8.0.43 上验证：应用启动、Mapper 查询与事务回滚；手动闭环、权限和状态校验；Mock 工具往返、跨订单会话隔离、超时降级；8 路并发确认仅创建一张工单。真实 DeepSeek 也已通过「查询样例订单 → 回传工具结果 → 返回合法草稿」的冒烟验证，未写入工单。

## 真模型与评测

将 `DEEPSEEK_API_KEY` 配到 Windows 用户环境变量后，重新打开 PowerShell；不要写入仓库或聊天。按顺序执行以下命令。冒烟测试使用临时 MySQL 和种子订单；第二组命令只在冒烟成功后运行。

```powershell
$env:AFTERSALES_LIVE_TEST = '1'
try { .\scripts\Test-LocalMySql.ps1 -Test DeepSeekToolSmokeTest }
finally { Remove-Item Env:AFTERSALES_LIVE_TEST }
```

```powershell
$env:AFTERSALES_LIVE_EVAL = '1'
try { mvn '-Dtest=PolicyComparisonTest' test }
finally { Remove-Item Env:AFTERSALES_LIVE_EVAL }
```

真实调用可能产生费用。将 `AFTERSALES_ASSISTANT_MODE` 设为 `deepseek` 可用真模型启动演示。无 Key 时，`mvn '-Dtest=DeepSeekWireContractTest' test` 仅验证本地模拟端点的 HTTP 协议，不替代真模型验收。实测分数和失分原因见[验收清单](docs/04-demo-evaluation.md)。

## 设计文档

1. [架构与范围](docs/01-architecture.md)
2. [接口与事务契约](docs/02-contracts.md)
3. [分段实施路线](docs/03-roadmap.md)
4. [演示与验收清单](docs/04-demo-evaluation.md)
5. [界面规范](docs/05-interface.md)
6. [3–5 分钟演示脚本](docs/06-demo-script.md)
7. [8 课逐步讲解：按请求读代码、动手验收和面试复述](docs/07-project-walkthrough.md)
8. [最小 AG-UI 事件、验收步骤和脱敏输出](docs/08-ag-ui-acceptance.md)

