# 订单售后工单系统（含受控 AI 助手）

一个面向电商售后的 Java 单体应用，覆盖「少件申报 → 客服受理 → 用户查进度」。AI 可查本人订单、引用条款并生成草稿；**用户确认后，Java 后端才正式建单**。关闭模型后，手动流程仍可运行。

**技术栈：** Java 21 · Spring Boot 4.1.2 · Spring Security · MyBatis-Plus · MySQL 8.0 · Flyway · LangChain4j

## 工程亮点

| 能力 | 实现与验证 |
| --- | --- |
| 防止重复建单 | 草稿版本校验、事务行锁与数据库唯一约束。真实 MySQL 上 8 路并发确认只落一单，均返回同一单号。 |
| 订单归属与状态流转 | 从登录态取得身份，用户只能查询自己的订单和工单；客服按顺序变更状态，同事务记录状态历史。 |
| 受控工具调用 | Java 执行经校验的只读工具，限制轮次与总时长；超时提示手动申报，模型不能建单或修改工单状态。 |

## 演示

![演示：引用售后条款并保存草稿，等待用户确认](docs/demo-draft.png)

截图使用 Mock 和虚构订单，展示草稿已保存、尚未建单。

## 一键演示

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

## 验证结果

已在 Windows 的 JDK 21.0.4、Maven 3.9.11、MySQL 8.0.43 上验证：应用启动、Mapper 查询与事务回滚；手动闭环、权限和状态校验；Mock 工具往返、跨订单会话隔离、超时降级；8 路并发确认仅创建一张工单。真实 DeepSeek 也已通过「查询样例订单 → 回传工具结果 → 返回合法草稿」的冒烟验证，未写入工单。

同一模型、同一组 11 题，各跑一轮：全量条款 **8/11**，轻量检索 **9/11**。累计传入条款数为 **33 对 14**，不是 token 用量；小样本结果不代表通用准确率。见[验收记录](docs/04-demo-evaluation.md)。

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

## 技术文档

1. [架构与范围](docs/01-architecture.md)
2. [接口与事务契约](docs/02-contracts.md)
3. [测试验收与模型评测](docs/04-demo-evaluation.md)
