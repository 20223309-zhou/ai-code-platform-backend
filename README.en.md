<p align="center">
  <img src="assets/logo.png" width="120" height="120" alt="iCodeAI" />
</p>

<h1 align="center">iCodeAI</h1>

<p align="center"><b>Describe what you want in one sentence — AI generates a runnable, iterable, deployable web app</b></p>

<p align="center">
  <a href="README.md">简体中文</a> ·
  <b>English</b> ·
  <a href="http://www.icodeplay.site">Live Demo</a> ·
  <a href="#quick-start">Quick Start</a> ·
  <a href="#desktop-app">Desktop</a> ·
  <a href="https://github.com/20223309-zhou/ai-code-platform-frontend">Frontend Repo</a> ·
  <a href="https://github.com/20223309-zhou/ai-code-platform-backend-microservice">Microservices Edition</a>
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

> This repo is the **monolithic edition** — one process runs the whole business. For the service-split edition
> (Spring Cloud Alibaba + Gateway + OpenFeign + Nacos + RabbitMQ), see
> [ai-code-platform-backend-microservice](https://github.com/20223309-zhou/ai-code-platform-backend-microservice).

---

## Table of Contents

- [Core Capabilities](#core-capabilities)
  - [AI & Generation](#ai--generation)
  - [Custom Models](#custom-models)
  - [RAG Knowledge Base](#rag-knowledge-base)
  - [Function Calling](#function-calling)
  - [Platform](#platform)
- [Tech Stack](#tech-stack)
- [Project Structure](#project-structure)
- [Generation Pipeline](#generation-pipeline)
- [Quick Start](#quick-start)
  - [Requirements](#requirements)
  - [1. Initialize the database](#1-initialize-the-database)
  - [2. Start the backend](#2-start-the-backend)
  - [3. Start the frontend](#3-start-the-frontend)
  - [Required configuration](#required-configuration)
  - [Troubleshooting](#troubleshooting)
  - [Build](#build)
- [Deployment](#deployment)
- [Desktop App](#desktop-app)
- [Main API Modules](#main-api-modules)
- [License](#license)

---

<table>
  <tr>
    <td align="center" width="25%">
      <b>Natural Language In</b><br />
      <sub>Describe the goal, get a full page<br />Single-file, multi-file, Vue or React project</sub>
    </td>
    <td align="center" width="25%">
      <b>Iterate by Chat</b><br />
      <sub>Refine over multiple turns, patch files<br />No need to regenerate everything</sub>
    </td>
    <td align="center" width="25%">
      <b>RAG Knowledge Base</b><br />
      <sub>Deployed projects indexed automatically<br />Retrieval scoped to the project type</sub>
    </td>
    <td align="center" width="25%">
      <b>Optional Desktop App</b><br />
      <sub>Electron shell with tray support<br />Parallel windows, tasks never interrupted</sub>
    </td>
  </tr>
</table>

---

## Screenshots

<p align="center">
  <img src="assets/首页-亮色.png" alt="Home: describe your idea and start generating" width="100%" />
  <br />
  <img src="assets/首页-深色.png" alt="Home: describe your idea and start generating" width="100%" />
  <sub>Home — describe your idea, attach references, choose generation type and model; announcements, daily check-in and theme switching live in the sidebar</sub>
</p>

<p align="center">
  <img src="assets/对话页-亮色.png" alt="Chat page: conversation on the left, live preview on the right" width="100%" />
  <br />
  <img src="assets/对话页-深色.png" alt="Chat page: conversation on the left, live preview on the right" width="100%" />
  <br />
  <sub>Chat — iterate with the AI on the left, watch the result render on the right</sub>
</p>

<p align="center">
  <img src="assets/模板广场-亮色.png" alt="Template gallery" width="100%" />
  <br />
  <img src="assets/模板广场-深色.png" alt="Template gallery" width="100%" />
  <br />
  <sub>Template Gallery — browse curated templates and reuse one in a click</sub>
</p>

---

## Core Capabilities

### AI & Generation

- **Automatic routing**: a routing model decides whether to emit a single HTML file, a multi-file page, a Vue project, or a React project — or you can pin the type yourself
- **Multimodal input**: upload images (used as style reference and for palette matching) and txt / md files, or paste screenshots straight into the composer
- **Attachment persistence**: images and text attachments are recorded in the `app_attachment` table with original filename, type, size and the prompt they belong to; text bodies live only there rather than inside conversation rows, so history rows stay small. Limits: 5MB per image, 1MB per text file (text is sent with every turn, so oversized files would blow the context window)
- **Streaming output**: tokens are streamed as they arrive, including thinking process and tool-call messages; **stop generation** cuts the stream at its source (`StreamingHandle.cancel()`) and stops billing
- **Design plan presets**: when a request is open to interpretation, the model proposes several design directions first; unambiguous requests go straight to generation. Plans come from a separate lightweight model decoupled from the main code-generation model, and failures or timeouts degrade gracefully instead of blocking the flow
- **Vision in the plan stage**: plan presets also accept reference images and documents; when replanning, the app's first-message attachments are inherited by `appId`, so "match the colours in my image" is never a dangling reference. Temporary plan images land under `plan_photo/` and are swept by a scheduled task based on object age (2 hours by default)
- **Conversation memory**: multi-turn context backed by Redis, with replay trimmed to a token budget so key constraints survive compression; multimodal messages are rebuilt from conversation history plus the attachment table
- **Segmented thinking**: SSE `thinking` / `ai_response` / `tool` frames are merged in arrival order into ordered `blocks`, so each reasoning segment sits right next to the answer or tool action it triggered; collapsed by default on the frontend, expandable per segment or all at once. Text and block structure are stored in `chat_history.message` inside an `@@ICODE_BLOCKS@@` JSON envelope (plain text when there is no thinking, keeping legacy rows compatible) and are **never written to `chat_history_original`**, so memory replay and token budget stay clean
- **Checkpoints and failure handling**: every 1.5s during generation the partial answer is written back to the same AI row (with a `⏳ 生成中…` suffix), so refreshing shows the breakpoint and resumes snapshot polling; model-side rate limits / timeouts / upstream 5xx are sanitized into an `error` frame that **completes the stream normally**, persisting both partial content and failure reason; user stop or network drop is persisted as interrupted and appended back into conversation memory
- **Replan resets context**: replanning clears the app's `chat_history`, all `chat_history_original` rows except the first user row, Redis conversation memory and the AI Service cache, while **keeping the first user anchor** so attachment inheritance keeps working; `app.initPrompt` and deployed versions are untouched

### Custom Models

- Users manage their own OpenAI-compatible model configs on `/user/models`: name, Base URL, API Key, model name, plus whitelisted options such as `temperature / topP / maxTokens / timeoutSeconds / sendThinking / returnThinking / thinkingFieldName / reasoningEffort / parallelToolCalls / strictTools / accumulateToolCallId / customHeaders / customQueryParams` (unknown keys are rejected); up to 10 configs per user with unique names
- API Keys are encrypted at rest with **AES-256-GCM**; the master key comes from `app.model-config.secret-key` or the `MODEL_CONFIG_SECRET` environment variable (when neither is set, a random key is generated into `tmp/.model_config_secret` with a warning, for local single-node development only). APIs only return a masked value (e.g. `sk-****abcd`), and leaving the key blank on edit keeps it unchanged
- **Fetch model list**: the backend proxies `GET {baseUrl}/models`; when the upstream does not support it or returns 404, the response sets `fallback=true` and the frontend falls back to manual entry
- **Connectivity test and capability probe**: a minimal chat request verifies connectivity and records latency / status; an optional deep probe sends a streaming request with tools to detect `streaming / toolCalling / thinking / thinkingField / usage` and writes the result back to the config
- **SSRF protection**: `https` only by default (`app.model-config.allow-http=true` allows http for local development); after DNS resolution loopback, private, link-local and cloud-metadata addresses are rejected; redirects are not followed, and response size and timeout are capped
- `/app/chat/gen/code` accepts `modelRef`: `platform:<modelName>` or `custom:<configId>` (omitting it keeps the legacy `modelName` behavior); a custom config must belong to the current user. Model instances are cached by `configId + model + config revision` and invalidated on edit or delete; platform capability models (routing, design plans, embeddings) always stay on platform config and never follow user models

### RAG Knowledge Base

- Deployed projects are indexed automatically and split per file type: Vue / React go through project-level splitting (React indexes whole files and prepends a Chinese feature description), HTML / JS / CSS go through text splitting
- Retrieval is filtered by the current generation type (`dynamicFilter`), so a Vue project never pulls in React snippets
- Embedding model `bge-small-zh-v1.5` (512-dim); vector store can be Qdrant or InMemory (with serialized persistence)
- `ConditionalContentRetriever` toggles retrieval at runtime — template reference can be switched off from the chat page at any time

### Function Calling

| Tool | Purpose |
| --- | --- |
| `readFile` / `writeFile` / `modifyFile` / `deleteFile` / `readDir` | Read, write, patch and delete code files and browse directories, so edits don't require full regeneration |
| `buildVueProject` | Runs `npm install` + `npm run build` in project mode to verify buildability; failure logs are fed back to the model for self-repair |
| `fetchWebPage` | Fetch external page content to reference its design style and layout |
| `searchImage` | Search reference images by keyword |
| `generateLogoSvg` | Generate a dedicated SVG logo for the site |
| `activate_skill` / `read_skill_resource` | Load and read built-in Skills with design guidelines and best practices on demand |
| `exit` | End generation (HTML / multi-file mode) |

Tool calls are returned as structured `tool` frames / `tool` blocks (`toolName`, `status`, summary and a collapsible `detail`); the frontend renders per-tool linear SVG icons instead of emoji. Details are collapsed by default, and overly long details are truncated to 4000 characters before streaming and persistence. Legacy plain-text rows (including emoji) still render as before.

### Platform

- App preview, source download, one-click deployment
- Template gallery and template reuse
- **Announcement center**: the newest unread item pops up on entry, and a persistent sidebar entry lists every visible announcement and clears the badge; the frontend shares one copy per session (60-second staleness), while the backend caches visible announcements in Redis (30-minute TTL) and invalidates it on publish / edit / unpublish
- **Check-in & points**: daily check-in accrues points and tracks the streak, the points store redeems points for generation quota, and the points ledger is browsable
- **Cascade deletion**: deleting an app or a user also cleans up conversation history, attachment records and COS objects (cover, chat images, user avatar); database deletes run inside a transaction, while file and COS cleanup happens after commit so non-rollbackable work never pollutes it
- **Theme system**: 4 themes (Graphite Pro / Terminal Teal / Warm Neutral / Swiss Type) driven by CSS variables — radius, shadow and transition change together with the palette
- **Chat workspace**: on desktop switch between Chat / Split / Preview, drag the splitter to resize (double-click to reset) and go fullscreen (`Esc` to exit); on narrow screens it becomes a Chat | Preview tab bar. During generation the previous preview stays visible under an overlay with a stage progress bar (Understand → Analyze → Write code → Build), so the old version remains readable
- **Visual editing**: the preview can enter edit mode — hover to highlight and click to select an element, feeding its info into the chat instruction so the AI changes only that spot
- **Custom model page**: `/user/models` manages custom models; the model dropdown on the home and chat pages groups Platform Models / My Models
- VIP tiers with usage quota
- Admin console: user, app, conversation, announcement and log management plus statistics; users and apps support checkbox multi-select deletion (reusing per-item cascade cleanup and returning failure details)
- Input guardrails: prompt-injection detection and filtering

---

## Tech Stack

| Layer | Technology |
| --- | --- |
| Backend | Java 21 · Spring Boot 3.5.4 · MyBatis-Flex 1.11 · ShardingSphere 5.5 (primary/replica read-write splitting) · Redisson · Hutool 5.8 · Knife4j 4.4 |
| AI | LangChain4j 1.15 · Qdrant 1.17 · bge-small-zh-v1.5 |
| Storage | MySQL 8 (primary/replica) · Redis 7.2 (session / cache / conversation memory / distributed rate limiting) |
| Frontend | Vue 3.5 · Vite 7 · Ant Design Vue 4.2 · TypeScript 5.8 · Pinia 3 · Vue Router 4 |
| Desktop | Electron 33 · electron-builder (NSIS installer) |
| Microservices edition | Spring Cloud Alibaba 2025 · Gateway · OpenFeign · Nacos · RabbitMQ |

Model roles:

| Purpose | Model |
| --- | --- |
| Code generation / tool calls | DeepSeek `deepseek-v4.1-flash` (switchable to `grok-4.7` / `gpt-6.2-sol`) |
| Routing / intent classification | Qwen `qwen-flash` (100-token enum output) |
| Design plan presets | DeepSeek `deepseek-v4.1-flash` (via the bblabu gateway, 2000 tokens, structured JSON, decoupled from the main model) |
| Embeddings | BAAI `bge-small-zh-v1.5` |

> Platform models speak the OpenAI-compatible protocol: DeepSeek can use its own `deepseek-base-url`, while ChatGPT / Grok and design plans share the `bblabu-base-url` gateway. User-defined models are picked at generation time via `modelRef` and do not change the roles above.

---

## Project Structure

```text
ai-code-platform-backend/
├─ src/main/java/com/ai/codeplatform/
│  ├─ ai/           # AI services, model adapters, design plans, model refs & dynamic instances (ModelRef / ModelInstanceResolver), Tools, Skills
│  ├─ annotation/   # Custom annotations
│  ├─ aop/          # Aspects (auth, logging)
│  ├─ common/       # Unified responses and shared classes
│  ├─ config/       # Configuration (main / routing / plan models, cache, security, mail)
│  ├─ constant/     # Constants
│  ├─ controller/   # REST controllers
│  ├─ core/         # Code generation, parsing, persistence, build
│  ├─ exception/    # Exceptions and error codes
│  ├─ generator/    # Code generator
│  ├─ manager/      # COS storage, generation cancellation, app resource cleanup, etc.
│  ├─ mapper/       # Data access layer
│  ├─ model/        # DTO / Entity / VO (including custom model request DTOs and probe VOs)
│  ├─ rag/          # Splitters (Vue / React / HTML / JS), document loader, retriever
│  ├─ ratelimiter/  # Rate limiting
│  ├─ service/      # Business services (including custom model config, connectivity probe, chat history and attachments)
│  ├─ task/         # Scheduled tasks (e.g. plan image cleanup)
│  └─ utils/        # Utilities (model secret encryption, outbound URL SSRF guard, display block codec, etc.)
├─ src/main/resources/
│  ├─ application.yml / application-dev.yml / application-pro.yml
│  ├─ sharding-dev.yml / sharding-pro.yml   # Primary/replica read-write splitting rules
│  ├─ prompt/       # System prompts for HTML / multi-file / Vue / React / plan / routing
│  └─ skills/       # Built-in AI Skills
├─ sql/             # Full schema (9 core tables) plus dated incremental scripts (email, announcements, points, token usage, attachments, custom model configs)
└─ tmp/             # Generated code, build output, deployment artifacts
```

---

## Generation Pipeline

```mermaid
flowchart TD
    A["Home / chat input<br/>prompt, references, model choice"] --> B["POST /app/chat/plan<br/>plan presets (optional, degrades gracefully)"]
    B --> C["POST /app/add<br/>create app · deduct quota · route generation type"]
    C --> D["POST /app/chat/gen/code<br/>multipart + modelRef"]
    D --> E["AiCodeGeneratorFacade<br/>TokenStream → Flux&lt;String&gt;"]
    E --> F["SSE double-layered JSON<br/>thinking / ai_response / tool / error"]
    F --> G["JsonMessageStreamHandler<br/>segmented blocks · 1.5s checkpoints · persistence"]
    E <--> H["Tools<br/>read/write/patch/delete files · build · fetch · Skills"]
    H --> I["tmp/code_output/{type}_{appId}"]
    G --> J["chat_history<br/>@@ICODE_BLOCKS@@ envelope"]
    I --> K["Preview iframe<br/>/static/{type}_{appId}/"]
    K --> L["POST /app/deploy<br/>/dist/{deployKey}/ + RAG indexing"]
    L --> M["Qdrant + bge-small-zh-v1.5"]
```

In one line: **plan presets → create app → streaming generation (tool loop + checkpoints) → preview → deploy / RAG indexing**. The frontend parses SSE with `fetch + ReadableStream` (not EventSource), and cancellation uses the backend `CancelGenerationManager` on both channels.

---

## Quick Start

### Requirements

- JDK 21, Maven 3.9+
- Node.js 18+, npm
- MySQL 8.x (the config expects a primary and a replica; for local debugging both can point at one instance)
- Redis 6/7
- Qdrant 1.17 (optional — InMemory fallback is available)
- For screenshots / deployment / object storage you also need an LLM API key, Tencent COS, and a browser capable of running Selenium

### 1. Initialize the database

```sql
CREATE DATABASE ai_code_platform DEFAULT CHARACTER SET utf8mb4;
```

For a fresh database run `sql/create_table.sql` first (the 9 core tables: `app`, `chat_history`, `chat_history_original`, `sys_operation_log`, `user`, `announcement`, `userPointAccount`, `userSignIn`, `pointRecord`), then apply every dated incremental script under `sql/` in order — both fresh and existing databases need this step; `CREATE TABLE` statements use `IF NOT EXISTS`, and `ALTER` scripts can simply ignore "Duplicate column" errors when re-run:

```text
sql/2026-10-10_add_user_email.sql            # user.email / emailVerified
sql/2026-10-29_add_announcement.sql          # announcement
sql/2026-10-29_add_point_system.sql          # userPointAccount / userSignIn / pointRecord
sql/2026-11-22_add_token_usage.sql           # token usage columns on sys_operation_log
sql/2026-12-23_add_app_attachment.sql        # app_attachment (required by attachment upload)
sql/2026-12-27_add_user_model_config.sql     # user_model_config (required by custom model configs)
```

Missing `2026-12-23_add_app_attachment.sql` makes attachment uploads fail, and missing `2026-12-27_add_user_model_config.sql` makes the custom-model APIs error out. **Run DDL on the primary only** — the replica syncs automatically.

### 2. Start the backend

```bash
mvn spring-boot:run
# On Windows you can also use: .\mvnw.cmd spring-boot:run
```

- API root: `http://localhost:8082/api`
- API docs: `http://localhost:8082/api/doc.html`

### 3. Start the frontend

```bash
cd ai-code-platform-frontend
npm install
npm run dev
```

Open `http://localhost:5173`. In development, Vite proxies `/api` to `http://localhost:8082`.

### Required configuration

The datasource is driven by ShardingSphere: `application-dev.yml` only holds the rule-file path, and the real connections live in `sharding-*.yml`.

| Setting | Location | Example / notes |
| --- | --- | --- |
| MySQL primary / replica connections | `src/main/resources/sharding-dev.yml` (`master` / `slave`) | `jdbc:mysql://127.0.0.1:3308/ai_code_platform?...`, replica on 3309; for single-node debugging point both at one instance |
| Redis connection | `src/main/resources/application-dev.yml` | `host: localhost`, `port: 6379`, plus `password` when required |
| LLM endpoint, model name, API key | `langchain4j` block in `application-dev.yml` | e.g. `deepseek-base-url: https://api.deepseek.com`; ChatGPT / Grok and design plans share `bblabu-base-url` |
| Mail authorization code (sign-up captcha) | `spring.mail` in `application-dev.yml` | SMTP host, port, account and an **authorization code** (not the login password) |
| COS object storage | `cos.client` block in `application-dev.yml` | `host / secretId / secretKey / region / bucket` |
| App deployment domain | `code.deploy-path` in `application-dev.yml` / `application-pro.yml` | e.g. `https://your-domain.com/dist`, matching nginx's `/dist/` hosting directory |
| Frontend URL and OAuth callback | `frontend` block in `application-dev.yml` / `application-pro.yml` | `http://localhost:5173` locally; the live domain and GitHub OAuth callback in production |

> The `dev` profile contains plaintext secrets and is for local use only — **never commit them to a public repo**. Production runs `application-pro.yml`, where all sensitive values come from environment variables.

Before deploying the prod profile, at least check these environment variables (the full list lives in `application-pro.yml` and `sharding-pro.yml`):

| Group | Environment variables |
| --- | --- |
| MySQL primary/replica & Redis | `SPRING_MYSQL_URL`、`SPRING_MYSQL_PORT`、`SPRING_MYSQL_PASSWORD`; `SPRING_REDIS_URL`、`SPRING_REDIS_PORT`、`SPRING_REDIS_PASSWORD` (connections live in `sharding-pro.yml`) |
| Mail | `MAIL_HOST`、`MAIL_PORT`、`MAIL_USERNAME`、`MAIL_PASSWORD`、`MAIL_FROM` (plus optional code expiry / send rate-limit variables) |
| Platform models | `BBLABU_BASE_URL`; `AI_BASE_URL / AI_API_KEY / AI_MODEL_NAME`; `GROK_API_KEY / GROK_MODEL_NAME`; `CHATGPT_API_KEY / CHATGPT_MODEL_NAME`; `ROUTING_AI_*`; `PLAN_AI_*`; `DASHSCOPE_API_KEY`; `PEXELS_API_KEY` |
| User-model secret | **`MODEL_CONFIG_SECRET` (required, no default — the app fails to start without it)** |
| COS object storage | `COS_HOST`、`COS_SECRET_ID`、`COS_SECRET_KEY`、`COS_REGION`、`COS_BUCKET` |
| Vector store / frontend / OAuth | `QDRANT_URL`、`QDRANT_PORT`; `FRONTEND_HOME_PAGE_URL`、`FRONTEND_AUTH_URL`; `GITHUB_CLIENT_ID`、`GITHUB_CLIENT_SECRET` |

> `MODEL_CONFIG_SECRET` encrypts and decrypts the API Keys users save: every instance in the same environment must share the same value, and you should not rotate it casually — existing ciphertext cannot be decrypted after a change and users would have to re-enter their keys.

### Troubleshooting

- **Dependency download or build failures**: Maven resolves dependencies online — do not pass `-o`; `mvn -DskipTests compile` with no output means success.
- **JDK version mismatch**: the project requires JDK 21 (virtual threads, `Thread.ofVirtual()`). When multiple JDKs are installed, explicitly set `JAVA_HOME` before running Maven.
- **Startup fails with `Could not resolve placeholder 'MODEL_CONFIG_SECRET'`**: that placeholder has no default in the prod profile, so configure the environment variable first; the dev profile generates a temporary key automatically with a warning.
- **Creating a config returns a generic system error / a row written just now cannot be read**: the datasource uses ShardingSphere read-write splitting, so a "write then immediately read" inside a transaction may hit the replica. Services doing write-then-read need `HintManager.setWriteRouteOnly()` or should avoid reading back after writing.
- **SQL reports `Duplicate column name`**: that incremental script was already applied — ignore it; **run DDL on the primary only**.
- **Custom model rejected by SSRF protection**: only `https` is allowed by default, and loopback, private, link-local and cloud-metadata addresses are blocked. For local debugging of an intranet model service you may temporarily set `app.model-config.allow-http=true`; never enable it in production.
- **No thinking content during generation**: `returnThinking(true)` only parses the upstream `reasoning_content` field; it does not enable reasoning. If the upstream omits that field or uses a different name (`reasoning` / `thinking`), no thinking segments will appear. Temporarily enable `log-responses` to inspect the raw response, or set `thinkingFieldName` / `reasoningEffort` in a custom model config.
- **Resources download instead of rendering after refreshing the preview (e.g. `logo.svg`)**: check the response `Content-Type`. `StaticResourceController` infers MIME by extension; if nginx serves the files, make sure its `mime.types` maps `svg` to `image/svg+xml`.

### Build

```bash
# Backend
mvn clean package -DskipTests

# Frontend
npm run build
```

---

## Deployment

For production deployment (primary/replica database setup, environment variable checklist, systemd unit, nginx static hosting and `/api` reverse proxy, go-live checklist) see **[DEPLOY.md](DEPLOY.md)**. Key points:

- Start the backend with `--spring.profiles.active=pro`; all sensitive values come from environment variables (`MODEL_CONFIG_SECRET` is mandatory)
- nginx serves the frontend `dist`, proxies `/api` to backend `8082`, and points `/dist/` at the backend deployment artifacts directory
- Always validate nginx config with `nginx -t` before reloading, to avoid a syntax error causing a restart loop
- **Backups must be off-site**: never keep backups on the same machine as the database

---

## Desktop App

The same frontend can be packaged as a Windows desktop app with **zero backend changes**:

- The shell serves a local port that hosts the static assets and proxies `/api` — same-origin requests mean Session Cookies and preview iframes work without extra configuration
- Lives in the system tray: closing the window only hides it, so long-running generations are never interrupted
- **Parallel windows**: each app can be opened in its own window and generate concurrently; reopening the same app reuses the existing window instead of spawning another shell
- Four themes (including a dark one) and an app-style sidebar layout

Installers are published under [Releases](../../releases); the source lives on the `desktop` branch of [ai-code-platform-frontend](https://github.com/20223309-zhou/ai-code-platform-frontend).

---

## Main API Modules

| Controller | Responsibility |
| --- | --- |
| `UserController` | Sign up, sign in (graphical captcha / GitHub OAuth), profile, VIP tier and quota; admin batch delete (`/user/delete/batch`) |
| `AppController` | App creation, AI generation (`useRag`, attachment upload, `modelRef`), cancel generation, download, deploy, template reuse, design plan presets (`/chat/plan`, accepts `appId` to inherit attachments) and replanning (`/chat/restart/{appId}`), admin batch delete (`/app/admin/delete/batch`) |
| `UserModelConfigController` | User custom models: config list / add / update / delete / set default (`/user/model/config/*`), proxied model list (`/user/model/remote/list`), connectivity test and capability probe (`/user/model/test`); API Keys are only returned masked |
| `ChatHistoryController` | Conversation history queries (returns `ChatHistoryVO` with attachment bodies stripped and blocks / tool blocks restored) and a single attachment's content via `GET /attachment/{id}/content` |
| `AnnouncementController` | Public visible announcements (no login required) plus admin CRUD and publish |
| `PointController` | Points account, daily check-in, store items, quota redemption, points ledger |
| `StatisticsController` | Creation trends, success rate, active users and other metrics |
| `SysOperationLogController` | Operation logs (admin) |
| `StaticResourceController` | Serves preview artifacts (`/static/{codeGenType}_{appId}/`) with MIME inference by extension, ETag / Last-Modified revalidation and long-lived caching for `/assets/` |
| `HealthController` | Health check |

---

## License

```text
This project is for learning, experimentation, and graduation design purposes.
```
