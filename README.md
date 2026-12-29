# CaseDelta

面向接口变更的大模型辅助测试用例增量生成系统。输入是两份 OpenAPI 3.0.x JSON 和一组旧用例，输出是可复核的增量建议、实际执行记录与审核后的 JSON 数组。

## 从 GitHub 获取源码

安装 JDK 21 和 Maven 3.9 后，使用有仓库访问权限的 GitHub 账号执行以下命令。也可以用 IntelliJ IDEA 打开克隆后的 `pom.xml`，通过内置 Maven 执行 `package`。

```powershell
git clone https://github.com/321Yeager/case-delta.git
cd case-delta
mvn package
java '-Dfile.encoding=UTF-8' Launch.java
```

A 组仅修订历史用例，B 组在修订基础上按规则补充用例，两组均可直接运行。C 组在修订基础上调用模型补充用例，配置步骤见下方“本地模型和兼容接口”。

## 在这台电脑上运行

1. Windows 下已有 `target/case-delta.jar` 时，可双击项目根目录的 `start.cmd` 启动。等待出现 `Started CaseDeltaApplication`。
2. 打开 [本地工作台](http://127.0.0.1:18086/)。若已有工作台在运行，直接访问该地址。在启动窗口按 Ctrl+C 退出。
3. 在“变更分析”中选择“校园图书馆系统 · 独立评测批次（同一系统 V1→V2）”。这里的开发验证批次和独立评测批次都描述同一个校园图书馆目标系统的 V1→V2 变化，区别只在于是否用于调试。分别运行 A、B、C，通过“实验记录”查看每次结果。选择 C 后会提示确认调用。
4. 在“用例审核”中查看修订和新增项。审核前可编辑、采纳或驳回。确认后下载或复制 V2 的 JSON。一个实验编号对应一次审核定稿，需另作选择时新建一轮。
5. 选择“导出实验记录”可下载包含原始候选、提示词、拦截原因和命中编号的报告。本地下载地址分别为 `/api/runs/{id}/cases.json`（完成审核后）和 `/api/runs/{id}/report.json`。

启动入口 `Launch.java` 依次检查端口、可选的本地推理工具和 Java 服务。默认 Web 端口为 18086，可通过环境变量 `CASE_PORT` 调整。持久化数据保存在当前项目的 `data/`。

运行 `mvn test` 可单独执行自动化测试。只需运行 A、B 时，可以直接执行 `java -jar target/case-delta.jar`。本项目使用 Spring Boot 3.4.4、MyBatis、Jackson、原生 HTML/CSS/JavaScript。前端由 Spring Boot 同源提供。

## 本地模型和兼容接口

本机的 `.runtime/` 含便携推理服务与模型，共约 691 MB。它和个人数据库均由 Git 忽略。轻量项目包只附源码、JAR、样本、测试与原始报告。需要在另一台 Windows x64 电脑离线演示 C 时，可将本机整个 `.runtime` 文件夹复制到该项目根目录，或按下表从官方发布页准备文件。

| 文件 | 本机验证的版本与放置位置 |
| --- | --- |
| [llama.cpp Windows CPU x64](https://github.com/ggml-org/llama.cpp/releases/tag/b13689) | b13689，把包含 `llama-server.exe` 与相应 DLL 的文件放入 `.runtime/bin/` |
| [Qwen3-0.6B-GGUF](https://modelscope.cn/models/Qwen/Qwen3-0.6B-GGUF) | `.runtime/Qwen3-0.6B-Q8_0.gguf` |

模型采用本机推理。服务绑定 127.0.0.1，使用 4 个 CPU 线程、单并发、6144 上下文和关闭思考的设置。程序设置温度为 0。在启动脚本中使用临时端口，端口由启动器传给 Java。训练与微调均未纳入项目。

如已使用其他兼容服务，在启动前设置 `CASE_LLM_URL`（完整的 `/v1/chat/completions` 地址）、`CASE_LLM_MODEL` 和服务要求的 `CASE_LLM_KEY`。环境配置优先。支持本机 HTTP 和远端 HTTPS，默认超时 45 秒。调用 C 会发送变更字段及已测取值。模型不可用时可直接选择 A 或 B，调用失败的记录按失败保存。

## 数据边界

- 两组样本位于 samples。dev 和 eval 都是同一校园图书馆目标系统的 V1、V2 接口快照与历史用例。dev 用于程序调试，eval 用于固定程序后的独立评测。它们不是两个业务系统。各含 v1.json、v2.json、cases-v1.json。评分答案单放在 reference，仅由评测端读取。
- 支持固定路径、GET 查询参数、POST 单层 JSON 对象。输入类型为整型或字符串，声明 200 和 400 响应。比较已有整数上限降低、选填转必填、字符串枚举集合变化。遇到结构变更、外部引用或不支持的约束，会返回具体原因。
- 每个旧用例包含 `caseId`、`method`、`path`、`expectedStatus`，以及 `query` 或 `body`。缺失字段用省略键表示。负向请求应给出符合原契约的 400 预期。相同请求需先去重。
- 本机自动执行仅针对 8 个已实现的端点。导入与内置三份文件完全一致的样本会匹配内置组。其他文件可做静态分析、增量生成与审核导出，执行和评分留给相应测试环境。
- 默认使用 H2 文件库。需要 MySQL 8 时，先准备项目专用的空库 `case_delta`，设置 `SPRING_PROFILES_ACTIVE=mysql`、`CASE_DB_USER`、`CASE_DB_PASSWORD`。可用 `CASE_DB_URL` 指定其他连接地址。建表语句在 [schema.sql](src/main/resources/schema.sql)。

## 阅读与复现实验

先看 [分析服务](src/main/java/cn/casedelta/AnalysisService.java) 对旧请求的处理，再看 [模型请求](src/main/java/cn/casedelta/ModelClient.java) 与 [候选筛选](src/main/java/cn/casedelta/GenerationService.java)。[被测端点](src/main/java/cn/casedelta/LibraryController.java) 和 [执行评分](src/main/java/cn/casedelta/EvaluationService.java) 各自实现。测试使用临时内存库和本机 HTTP，模型通信的单元验证使用本地替身，另存了真实模型的 [预实验记录](evidence/README.md)。

本项目是 AI 辅助的教学原型。课堂报告中的个人贡献应按实际复核、修改、独立运行和分析情况填写。
