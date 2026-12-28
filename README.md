<p align="center">
  <img src="assets/logo.png" width="120" height="120" alt="iCodeAI" />
</p>

<h1 align="center">iCodeAI</h1>

<p align="center"><b>一句话描述需求，AI 直接生成可运行、可迭代、可部署的网页应用</b></p>

<p align="center">
  <b>简体中文</b> ·
  <a href="README.en.md">English</a> ·
  <a href="http://www.icodeplay.site">在线体验</a> ·
  <a href="#快速开始">快速开始</a> ·
  <a href="#桌面端">桌面端</a> ·
  <a href="https://github.com/20223309-zhou/ai-code-platform-frontend">前端仓库</a> ·
  <a href="https://github.com/20223309-zhou/ai-code-platform-backend-microservice">微服务版</a>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Java-21-ED8B00?logo=openjdk&logoColor=white" alt="Java" />
  <img src="https://img.shields.io/badge/Spring_Boot-3.5.4-6DB33F?logo=springboot&logoColor=white" alt="Spring Boot" />
  <img src="https://img.shields.io/badge/LangChain4j-1.15-000000?logo=langchain" alt="LangChain4j" />
  <img src="https://img.shields.io/badge/MyBatis--Flex-1.11-FF6A00" alt="MyBatis-Flex" />
  <img src="https://img.shields.io/badge/ShardingSphere-5.5-1F6FEB" alt="ShardingSphere" />
  <img src="https://img.shields.io/badge/Qdrant-1.17-EE3664?logo=qdrant" alt="Qdrant" />
  <img src="https://img.shields.io/badge/MySQL-8-4479A1?logo=mysql&logoColor=white" alt="MySQL" />
  <img src="https://img.shields.io/badge/Redis-7.2-DC382D?logo=redis&logoColor=white" alt="Redis" />
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Vue-3.5-4FC08D?logo=vuedotjs&logoColor=white" alt="Vue" />
  <img src="https://img.shields.io/badge/React-18-61DAFB?logo=react&logoColor=black" alt="React" />
  <img src="https://img.shields.io/badge/TypeScript-5.8-3178C6?logo=typescript&logoColor=white" alt="TypeScript" />
  <img src="https://img.shields.io/badge/Vite-7-646CFF?logo=vite&logoColor=white" alt="Vite" />
  <img src="https://img.shields.io/badge/Electron-33-47848F?logo=electron&logoColor=white" alt="Electron" />
  <img src="https://img.shields.io/badge/Windows-x64-0078D6?logo=windows&logoColor=white" alt="Windows" />
</p>

<p align="center">
  <img src="https://img.shields.io/github/last-commit/20223309-zhou/ai-code-platform-backend?color=6DB33F" alt="Last commit" />
  <img src="https://img.shields.io/github/stars/20223309-zhou/ai-code-platform-backend?style=flat&color=FFB300" alt="GitHub stars" />
</p>

---

> 本仓库是**单体版**，一个进程跑完整业务。微服务拆分版（Spring Cloud Alibaba + Gateway + OpenFeign + Nacos + RabbitMQ）见
> [ai-code-platform-backend-microservice](https://github.com/20223309-zhou/ai-code-platform-backend-microservice)。

---

<table>
  <tr>
    <td align="center" width="25%">
      <b>自然语言生成</b><br />
      <sub>描述业务目标即可出完整页面<br />支持单页、多文件、Vue 与 React 工程</sub>
    </td>
    <td align="center" width="25%">
      <b>对话式迭代</b><br />
      <sub>多轮修改、局部改文件<br />不必每次推倒重来</sub>
    </td>
    <td align="center" width="25%">
      <b>RAG 知识库</b><br />
      <sub>已部署项目自动入库<br />按项目类型检索同类实现</sub>
    </td>
    <td align="center" width="25%">
      <b>桌面端可选</b><br />
      <sub>Electron 封装，托盘常驻<br />多窗口并行，长任务不中断</sub>
    </td>
  </tr>
</table>

---
## 目录

- [核心能力](#核心能力)
  - [AI 与生成](#ai-与生成)
  - [用户自定义模型](#用户自定义模型)
  - [RAG 知识库](#rag-知识库)
  - [Function Calling](#function-calling)
  - [平台能力](#平台能力)
- [技术栈](#技术栈)
- [项目结构](#项目结构)
- [生成链路概览](#生成链路概览)
- [快速开始](#快速开始)
  - [环境要求](#环境要求)
  - [1. 初始化数据库](#1-初始化数据库)
  - [2. 启动后端](#2-启动后端)
  - [3. 启动前端](#3-启动前端)
  - [必改配置](#必改配置)
  - [常见问题排查](#常见问题排查)
  - [构建](#构建)
- [部署](#部署)
- [桌面端](#桌面端)
- [主要接口模块](#主要接口模块)
- [License](#license)

---

## 界面预览

<p align="center">
  <img src="assets/首页-亮色.png" alt="首页：输入需求开始生成" width="100%" />
  <br />
  <img src="assets/首页-深色.png" alt="首页：输入需求开始生成" width="100%" />
  <sub>首页 —— 输入需求、上传参考资料，选择生成类型与模型；侧边栏常驻公告、签到积分与主题切换</sub>
</p>

<p align="center">
  <img src="assets/对话页-亮色.png" alt="应用对话页：左侧对话，右侧实时预览" width="100%" />
  <br />
  <img src="assets/对话页-深色.png" alt="应用对话页：左侧对话，右侧实时预览" width="100%" />
  <sub>对话页 —— 左侧与 AI 对话迭代，右侧实时预览生成结果</sub>
</p>

<p align="center">
  <img src="assets/模板广场-亮色.png" alt="模板广场" width="100%" />
  <br />
  <img src="assets/模板广场-深色.png" alt="模板广场" width="100%" />
  <sub>模板广场 —— 浏览精选模板并一键复用</sub>
</p>

---

## 核心能力

### AI 与生成

- **生成类型自动路由**：由路由模型判断该产出单文件 HTML、多文件页面、Vue 工程还是 React 工程，用户也可手动指定
- **多模态输入**：支持上传图片（识图取风格、按参考图配色）与 txt / md 文本作为参考资料，也支持直接粘贴截图
- **附件独立留痕**：图片与文本附件登记在 `app_attachment` 表，记录原始文件名、类型、大小与所属提示词；文本全文只存附件表，不塞进会话消息，历史行不会被撑大。上限：图片 5MB，文本 1MB（文本每轮随提示词发送，过大会撑爆上下文）
- **流式输出**：生成过程逐段返回前端，包含思考过程与工具调用消息；支持**停止生成**（`StreamingHandle.cancel()` 在源头截断，同时终止计费）
- **方案预选**：需求存在设计分歧时，先生成多套设计方案供选择，需求明确则直接进入生成；方案由独立的轻量模型产出，与代码生成主模型解耦，失败或超时自动降级，不阻断主流程
- **方案阶段也识图**：方案预选同样支持参考图与文档；换方案时按 `appId` 继承首条消息的附件，避免"按上传图片配色"变成悬空要求；方案阶段的临时图片落在 `plan_photo/`，由定时任务按对象年龄（默认 2 小时）清理
- **会话记忆**：基于 Redis 的多轮上下文，历史回放按 token 预算裁剪，压缩后仍保留关键约束；回放时用「会话历史 + 附件表」还原多模态消息
- **深度思考按轮次分段**：SSE 的 `thinking` / `ai_response` / `tool` 帧按真实到达顺序合并为有序 `blocks`，每段思考紧邻它触发的正文或工具动作，前端默认收起、可单段展开或一键展开全部；正文与分段结构以 `@@ICODE_BLOCKS@@` JSON 信封写入 `chat_history.message`（没有思考时仍存纯文本，兼容存量数据），**不写入 `chat_history_original`**，不污染模型记忆回放与 token 预算
- **检查点与失败处理**：生成中每 1.5 秒把已生成内容写回同一条 AI 记录（带 `⏳ 生成中…` 后缀），刷新后可看到断点并继续轮询快照；模型侧限流 / 超时 / 上游 5xx 等异常被脱敏后转成一条 `error` 帧并**正常结束流**，已生成内容与失败原因一并落库；用户停止或网络断开按中断落库并回填对话记忆
- **换方案重置上下文**：换方案时清理该应用的 `chat_history`、除首条 user 外的 `chat_history_original`、Redis 会话记忆与 AI Service 缓存，但**保留首条 user 锚点**，首轮附件继承链不断；`app.initPrompt` 与已部署版本不受影响

### 用户自定义模型

- 用户可在 `/user/models` 维护自己的 OpenAI 兼容模型配置：名称、Base URL、API Key、模型名，以及 `temperature / topP / maxTokens / timeoutSeconds / sendThinking / returnThinking / thinkingFieldName / reasoningEffort / parallelToolCalls / strictTools / accumulateToolCallId / customHeaders / customQueryParams` 等白名单选项（未知键直接拒绝）；每用户最多 10 条、名称唯一
- API Key 以 **AES-256-GCM** 加密存库，主密钥取 `app.model-config.secret-key` 或环境变量 `MODEL_CONFIG_SECRET`（都未配置时会在本地生成随机密钥写入 `tmp/.model_config_secret` 并告警，仅限单机开发）；接口只返回脱敏串（如 `sk-****abcd`），编辑时留空即不修改 Key
- **拉取模型列表**：后端代理 `GET {baseUrl}/models`，上游不支持或返回 404 时返回 `fallback=true`，前端降级为手动填写模型名
- **连通性测试与能力探测**：最小对话请求验证连通性并记录延迟 / 状态；可选深度探测发一条流式 + 带 tools 的请求，检测 `streaming / toolCalling / thinking / thinkingField / usage` 并回写配置
- **SSRF 防护**：默认只允许 `https`（本地开发可用 `app.model-config.allow-http=true` 放行 http），解析 DNS 后拒绝回环、私网、链路本地与云元数据地址，不跟随重定向，限制响应体大小与超时
- 生成接口 `/app/chat/gen/code` 支持 `modelRef`：`platform:<modelName>` 或 `custom:<configId>`（不传时继续兼容 `modelName`）；自定义配置必须归属当前用户。模型实例按 `configId + 模型 + 配置版本` 缓存，改动或删除配置自动失效；路由、方案预选、向量嵌入等平台能力模型始终走平台配置，不跟随用户模型

### RAG 知识库

- 已部署项目自动入库，按文件类型分开索引：Vue / React 走工程级分割（React 以文件为单位整块入库，并附加中文功能描述），HTML / JS / CSS 走文本分割
- 检索时按当前生成类型动态过滤（`dynamicFilter`），Vue 工程不会检索到 React 片段
- 嵌入模型 `bge-small-zh-v1.5`（512 维），向量库可选 Qdrant 或 InMemory（可持久化序列化）
- `ConditionalContentRetriever` 支持运行时开关，对话页可随时关闭模板参考

### Function Calling

| 工具名 | 作用 |
| --- | --- |
| `readFile` / `writeFile` / `modifyFile` / `deleteFile` / `readDir` | 读写、局部修改、删除代码文件与浏览目录，避免全量重新生成 |
| `buildVueProject` | 工程模式下执行 `npm install` + `npm run build` 校验可构建，失败日志回传模型自修复 |
| `fetchWebPage` | 抓取外部网页正文，参考其设计风格与布局 |
| `searchImage` | 按关键词搜索参考图片 |
| `generateLogoSvg` | 为站点生成专属 SVG Logo |
| `activate_skill` / `read_skill_resource` | 按需加载并阅读内置 Skills 的设计规范与最佳实践 |
| `exit` | 结束生成（HTML / 多文件模式） |

工具调用以结构化的 `tool` 帧 / `tool` 块返回（`toolName`、`status`、摘要与可折叠 `detail`），前端按工具类型渲染线性 SVG 图标而非 emoji；详情默认折叠，超长详情在推送与落库前截断到 4000 字符。历史数据里的旧纯文本（含 emoji）仍可正常展示。

### 平台能力

- 应用预览、源码下载、一键部署
- 模板广场与模板复用
- **公告中心**：进站弹最新未读，侧边栏常驻入口可回看全部可见公告并清红点；前端会话内共享一份数据（60 秒失效），后端可见公告走 Redis 缓存（30 分钟 TTL），发布 / 编辑 / 下线时主动失效
- **签到与积分**：每日签到累计积分并记录连续天数，积分商城可兑换生成额度，积分流水可查
- **数据级联**：删除应用或用户时级联清理对话历史、附件记录与 COS 对象（封面、聊天图片、用户头像）；
  数据库删除在事务内完成，文件与 COS 清理放在事务提交后，避免不可回滚的操作污染事务
- **主题系统**：4 套主题（石墨专业 / 终端青 / 温润中性 / 瑞士排版），CSS 变量数据驱动，圆角、阴影、过渡随主题一起变
- **对话页工作区**：桌面端支持「对话 / 分栏 / 预览」切换、拖拽调宽（双击复位）与全屏预览（`Esc` 退出），窄屏自动切为「对话 | 预览」Tab；生成期间保留上一版预览并叠加遮罩与阶段进度条（理解需求 → 分析项目 → 编写代码 → 构建校验），旧版仍可查看
- **可视化编辑**：预览页可开启编辑模式，悬浮高亮、点击选中元素，把元素信息带入对话指令让 AI 只改这一处
- **自定义模型配置页**：`/user/models` 管理自定义模型，首页与对话页的模型下拉合并展示「平台模型 / 我的模型」
- VIP 等级与使用额度控制
- 管理后台：用户、应用、对话、公告、日志管理与数据统计可视化；用户与应用支持勾选批量删除（逐条复用级联清理并返回失败明细）
- 输入安全护轨：Prompt 注入检测与过滤

---

## 技术栈

| 层次 | 技术 |
| --- | --- |
| 后端 | Java 21 · Spring Boot 3.5.4 · MyBatis-Flex 1.11 · ShardingSphere 5.5（主从读写分离）· Redisson · Hutool 5.8 · Knife4j 4.4 |
| AI | LangChain4j 1.15 · Qdrant 1.17 · bge-small-zh-v1.5 |
| 存储 | MySQL 8（主从）· Redis 7.2（Session / 缓存 / 会话记忆 / 分布式限流） |
| 前端 | Vue 3.5 · Vite 7 · Ant Design Vue 4.2 · TypeScript 5.8 · Pinia 3 · Vue Router 4 |
| 桌面端 | Electron 33 · electron-builder（NSIS 安装包） |
| 微服务版 | Spring Cloud Alibaba 2025 · Gateway · OpenFeign · Nacos · RabbitMQ |

模型分工：

| 用途 | 模型 |
| --- | --- |
| 代码生成 / 工具调用 | DeepSeek `deepseek-v4.1-flash`（可切 `grok-4.7` / `gpt-6.2-sol`） |
| 路由分类 / 意图识别 | Qwen `qwen-flash`（100 token 枚举值） |
| 方案预选 | DeepSeek `deepseek-v4.1-flash`（经 bblabu 网关，2000 token，输出结构化 JSON，与主模型解耦） |
| 向量嵌入 | BAAI `bge-small-zh-v1.5` |

> 平台模型走 OpenAI 兼容协议：DeepSeek 可用独立的 `deepseek-base-url`，ChatGPT / Grok 与方案预选共用 `bblabu-base-url` 网关。用户自定义模型（见上文）在生成时用 `modelRef` 选择，不改变上述平台分工。

---

## 项目结构

```text
ai-code-platform-backend/
├─ src/main/java/com/ai/codeplatform/
│  ├─ ai/           # AI Service、模型适配、方案生成、模型引用与动态实例（ModelRef / ModelInstanceResolver）、Tools、Skills
│  ├─ annotation/   # 自定义注解
│  ├─ aop/          # 切面（鉴权、日志）
│  ├─ common/       # 统一返回与公共类
│  ├─ config/       # 配置类（主模型 / 路由 / 方案模型、缓存、安全、邮件）
│  ├─ constant/     # 常量
│  ├─ controller/   # 控制器
│  ├─ core/         # 代码生成、解析、保存、构建
│  ├─ exception/    # 异常与错误码
│  ├─ generator/    # 代码生成器
│  ├─ manager/      # COS、生成任务取消、应用资源清理等
│  ├─ mapper/       # 数据访问层
│  ├─ model/        # DTO / Entity / VO（含自定义模型的请求 DTO 与探测 VO）
│  ├─ rag/          # 分割器（Vue / React / HTML / JS）、文档加载、检索器
│  ├─ ratelimiter/  # 限流
│  ├─ service/      # 业务服务（含自定义模型配置、连通性探测、对话历史与附件服务）
│  ├─ task/         # 定时任务（方案临时图片清理等）
│  └─ utils/        # 工具类（模型密钥加解密、出站 URL SSRF 校验、展示分段编解码等）
├─ src/main/resources/
│  ├─ application.yml / application-dev.yml / application-pro.yml
│  ├─ sharding-dev.yml / sharding-pro.yml   # 主从读写分离规则
│  ├─ prompt/       # HTML / 多文件 / Vue / React / 方案 / 路由系统提示词
│  └─ skills/       # 平台内置 AI Skills
├─ sql/             # 全量建表（核心 9 张表）+ 按日期命名的增量脚本（邮箱、公告、积分、token 用量、附件、自定义模型配置）
└─ tmp/             # 生成代码、构建输出、部署产物
```

---

## 生成链路概览

```mermaid
flowchart TD
    A["首页 / 对话页输入需求<br/>参考图、文档、模型选择"] --> B["POST /app/chat/plan<br/>方案预选（可选，失败自动降级）"]
    B --> C["POST /app/add<br/>创建应用 · 扣减额度 · 路由生成类型"]
    C --> D["POST /app/chat/gen/code<br/>multipart + modelRef"]
    D --> E["AiCodeGeneratorFacade<br/>TokenStream → Flux&lt;String&gt;"]
    E --> F["SSE 双层 JSON<br/>thinking / ai_response / tool / error"]
    F --> G["JsonMessageStreamHandler<br/>分段 blocks · 1.5s 检查点 · 落库"]
    E <--> H["Tools<br/>读写/修改/删除文件 · 构建 · 抓取 · Skills"]
    H --> I["tmp/code_output/{type}_{appId}"]
    G --> J["chat_history<br/>@@ICODE_BLOCKS@@ 信封"]
    I --> K["预览 iframe<br/>/static/{type}_{appId}/"]
    K --> L["POST /app/deploy<br/>/dist/{deployKey}/ + RAG 入库"]
    L --> M["Qdrant + bge-small-zh-v1.5"]
```

一句话概括：**方案预选 → 创建应用 → 流式生成（工具循环 + 检查点）→ 预览 → 部署 / RAG 入库**。前端全程用 `fetch + ReadableStream` 解析 SSE（不是 EventSource），任务取消走后端 `CancelGenerationManager` 双通道。

---

## 快速开始

### 环境要求

- JDK 21、Maven 3.9+
- Node.js 18+、npm
- MySQL 8.x（配置里是主从两实例，单机调试可先指向同一实例）
- Redis 6/7
- Qdrant 1.17（可选，可用 InMemory 回退）
- 完整跑通截图 / 部署 / 对象存储，另需大模型 API Key、腾讯云 COS、可运行 Selenium 的浏览器

### 1. 初始化数据库

```sql
CREATE DATABASE ai_code_platform DEFAULT CHARACTER SET utf8mb4;
```

新库先执行 `sql/create_table.sql`（核心 9 张表：`app`、`chat_history`、`chat_history_original`、`sys_operation_log`、`user`、`announcement`、`userPointAccount`、`userSignIn`、`pointRecord`），再按日期顺序执行 `sql/` 下的全部增量脚本（新库与已有库都走这一步，重复执行时建表语句带 `IF NOT EXISTS`，加列语句遇到 Duplicate column 忽略即可）：

```text
sql/2026-10-10_add_user_email.sql            # user 表 email / emailVerified
sql/2026-10-29_add_announcement.sql          # announcement
sql/2026-10-29_add_point_system.sql          # userPointAccount / userSignIn / pointRecord
sql/2026-11-22_add_token_usage.sql           # sys_operation_log 增加 token 用量字段
sql/2026-12-23_add_app_attachment.sql        # app_attachment（附件功能前置表）
sql/2026-12-27_add_user_model_config.sql     # user_model_config（用户自定义模型配置前置表）
```

其中 `2026-12-23_add_app_attachment.sql` 缺失会直接导致上传附件失败，`2026-12-27_add_user_model_config.sql` 缺失会让自定义模型接口报错。**DDL 只在主库执行**，主从环境下从库会自行同步。

### 2. 启动后端

```bash
mvn spring-boot:run
# Windows 可改用：.\mvnw.cmd spring-boot:run
```

- 接口根地址：`http://localhost:8082/api`
- 接口文档：`http://localhost:8082/api/doc.html`

### 3. 启动前端

```bash
cd ai-code-platform-frontend
npm install
npm run dev
```

访问 `http://localhost:5173`，开发环境由 Vite 把 `/api` 代理到 `http://localhost:8082`。

### 必改配置

数据源走 ShardingSphere 驱动，`application-dev.yml` 里只有规则文件路径，真实连接在 `sharding-*.yml`：

| 配置项 | 位置 | 示例 / 说明 |
| --- | --- | --- |
| MySQL 主库 / 从库连接 | `src/main/resources/sharding-dev.yml`（`master` / `slave`） | `jdbc:mysql://127.0.0.1:3308/ai_code_platform?...`，从库 3309；单机调试两段指向同一实例即可 |
| Redis 连接 | `src/main/resources/application-dev.yml` | `host: localhost`、`port: 6379`，有密码时补 `password` |
| 大模型地址、模型名、API Key | `application-dev.yml` 的 `langchain4j` 段 | 如 `deepseek-base-url: https://api.deepseek.com`；ChatGPT / Grok 与方案预选共用 `bblabu-base-url` |
| 邮箱授权码（注册验证码） | `application-dev.yml` 的 `spring.mail` | SMTP 主机、端口、账号与**授权码**（不是登录密码） |
| COS 对象存储 | `application-dev.yml` 的 `cos.client` 段 | `host / secretId / secretKey / region / bucket` |
| 应用部署域名 | `application-dev.yml` / `application-pro.yml` 的 `code.deploy-path` | 如 `https://your-domain.com/dist`，与 nginx 的 `/dist/` 托管目录对应 |
| 前端地址与 OAuth 回调 | `application-dev.yml` / `application-pro.yml` 的 `frontend` 段 | 本地 `http://localhost:5173`；生产为线上域名与 GitHub OAuth 回调地址 |

> dev 档位里是明文密钥，只用于本地，**不要提交到公开仓库**。生产用 `application-pro.yml`，敏感项全部走环境变量。

生产档位部署前至少检查这些环境变量（完整列表见 `application-pro.yml` 与 `sharding-pro.yml`）：

| 分组 | 环境变量 |
| --- | --- |
| MySQL 主从 / Redis | `SPRING_MYSQL_URL`、`SPRING_MYSQL_PORT`、`SPRING_MYSQL_PASSWORD`；`SPRING_REDIS_URL`、`SPRING_REDIS_PORT`、`SPRING_REDIS_PASSWORD`（主从连接在 `sharding-pro.yml`） |
| 邮件 | `MAIL_HOST`、`MAIL_PORT`、`MAIL_USERNAME`、`MAIL_PASSWORD`、`MAIL_FROM`（另有验证码有效期、发送限流等可选变量） |
| 平台模型 | `BBLABU_BASE_URL`；`AI_BASE_URL / AI_API_KEY / AI_MODEL_NAME`；`GROK_API_KEY / GROK_MODEL_NAME`；`CHATGPT_API_KEY / CHATGPT_MODEL_NAME`；`ROUTING_AI_*`；`PLAN_AI_*`；`DASHSCOPE_API_KEY`；`PEXELS_API_KEY` |
| 用户模型密钥 | **`MODEL_CONFIG_SECRET`（必填，无默认值，未设置会导致启动失败）** |
| COS 对象存储 | `COS_HOST`、`COS_SECRET_ID`、`COS_SECRET_KEY`、`COS_REGION`、`COS_BUCKET` |
| 向量库 / 前端 / OAuth | `QDRANT_URL`、`QDRANT_PORT`；`FRONTEND_HOME_PAGE_URL`、`FRONTEND_AUTH_URL`；`GITHUB_CLIENT_ID`、`GITHUB_CLIENT_SECRET` |

> `MODEL_CONFIG_SECRET` 用于加解密用户保存的 API Key：同一环境的所有实例必须一致，上线后不要随意更换——更换后存量密文无法解密，用户需要重新填写 Key。

### 常见问题排查

- **依赖下载失败 / 编译异常**：Maven 依赖需要联网解析，不要加 `-o` 离线参数；`mvn -DskipTests compile` 无输出即成功。
- **JDK 版本不匹配**：项目要求 JDK 21（虚拟线程、`Thread.ofVirtual()`）。本机装了多个 JDK 时显式设置 `JAVA_HOME` 再执行 Maven。
- **启动报 `Could not resolve placeholder 'MODEL_CONFIG_SECRET'`**：prod 档位该占位符没有默认值，启动前配置环境变量；本地用 dev 档会自动生成临时密钥并告警。
- **新增配置报 `系统错误` / 写后查不到刚插入的数据**：数据源走 ShardingSphere 读写分离，事务内「写后立刻读」可能被路由到从库。涉及写后读的服务需用 `HintManager.setWriteRouteOnly()` 强制走主库，或避免写后回查。
- **执行 SQL 报 `Duplicate column name`**：说明该增量脚本已执行过，忽略即可；**DDL 只在主库执行**。
- **自定义模型提示 SSRF 被拦截**：默认只允许 `https`，并拒绝回环、私网、链路本地与云元数据地址；本地调试内网模型服务可临时设置 `app.model-config.allow-http=true`，生产不要开启。
- **生成时没有深度思考内容**：`returnThinking(true)` 只负责解析上游响应的 `reasoning_content` 字段，并不会开启推理。上游不返回该字段，或字段名不同（`reasoning` / `thinking`），前端就不会有思考分段；可临时打开 `log-responses` 查看原始响应，或在自定义模型里配置 `thinkingFieldName` / `reasoningEffort`。
- **预览页刷新后资源被下载（如 `logo.svg`）**：检查响应 `Content-Type`；`StaticResourceController` 已按扩展名推导 MIME，若由 nginx 托管需确认 `mime.types` 包含 `svg` 为 `image/svg+xml`。

### 构建

```bash
# 后端
mvn clean package -DskipTests

# 前端
npm run build
```

---

## 部署

生产部署（数据库主从初始化、环境变量清单、systemd 启动、nginx 静态托管与 `/api` 反向代理、上线检查）见 **[DEPLOY.md](DEPLOY.md)**。要点：

- 后端以 `--spring.profiles.active=pro` 启动，敏感配置全部来自环境变量（`MODEL_CONFIG_SECRET` 必填）
- nginx 托管前端 `dist`、把 `/api` 代理到后端 `8082`、把 `/dist/` 指向后端部署产物目录
- 修改 nginx 配置后先用 `nginx -t` 校验再重载，避免语法错误导致循环重启
- **备份必须异地**：不要把备份和数据库放在同一台机器上

---

## 桌面端

同一套前端可直接封装为 Windows 桌面应用，**后端无需改动**：

- 壳内启动本地服务，同一端口托管静态资源并代理 `/api`，请求算同站，Session Cookie 与预览 iframe 都不需要额外配置
- 系统托盘常驻：关闭窗口只是隐藏，AI 生成长任务不会被打断
- **多窗口并行**：每个作品可以单独开一个窗口同时生成，重复点开同一作品会复用已有窗口，不会重复开壳
- 4 套主题（含深色）、应用式侧边栏布局

安装包见 [Releases](../../releases)，源码在 [ai-code-platform-frontend](https://github.com/20223309-zhou/ai-code-platform-frontend) 的 `desktop` 分支。

---

## 主要接口模块

| 控制器 | 职责 |
| --- | --- |
| `UserController` | 注册、登录（图形验证码 / GitHub OAuth）、个人信息、VIP 等级与额度；管理端用户批量删除（`/user/delete/batch`） |
| `AppController` | 应用创建、AI 对话生成（`useRag`、附件上传、`modelRef`）、取消生成、下载、部署、模板复用、方案预选（`/chat/plan`，支持 `appId` 继承附件）与换方案（`/chat/restart/{appId}`）、管理员应用批量删除（`/app/admin/delete/batch`） |
| `UserModelConfigController` | 用户自定义模型：配置列表 / 新增 / 更新 / 删除 / 设为默认（`/user/model/config/*`）、代理拉取模型列表（`/user/model/remote/list`）、连通性测试与能力探测（`/user/model/test`）；API Key 只回脱敏串 |
| `ChatHistoryController` | 对话历史查询（返回剥离附件全文、还原分段与工具块的 `ChatHistoryVO`）与单个附件详情 `GET /attachment/{id}/content` |
| `AnnouncementController` | 用户端可见公告（免登录）、管理端公告增删改查与发布 |
| `PointController` | 积分账户、每日签到、商城商品、兑换生成额度、积分流水 |
| `StatisticsController` | 创作趋势、成功率、活跃用户等统计数据 |
| `SysOperationLogController` | 操作日志（管理端） |
| `StaticResourceController` | 预览产物静态资源托管（`/static/{codeGenType}_{appId}/`），按扩展名推导 MIME、支持 ETag / Last-Modified 协商缓存与 `/assets/` 长缓存 |
| `HealthController` | 健康检查 |

---

## License

```text
This project is for learning, experimentation, and graduation design purposes.
```
