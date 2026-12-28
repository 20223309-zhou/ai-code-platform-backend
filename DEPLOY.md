# iCodeAI 生产部署指南

本文档面向单机或小规模集群的生产部署，以「**nginx 托管前端 + 后端 jar + MySQL 主从 + Redis**」为例。文中域名、路径与证书请按实际环境替换。

## 部署拓扑

```text
                 ┌──────────────────────────────┐
  Browser ──────▶│ nginx :80 / :443             │
                 │  /          → 前端 dist 静态文件 │
                 │  /api/      → 127.0.0.1:8082  │
                 │  /dist/     → tmp/code_deploy │
                 └──────────────┬───────────────┘
                                │
                     ┌──────────▼───────────┐
                     │ backend jar (pro)    │
                     │ Spring Boot :8082    │
                     └──────┬───────┬───────┘
                            │       │
                ┌───────────▼─┐   ┌─▼─────────────┐
                │ MySQL 主/从  │   │ Redis / Qdrant │
                │ ShardingSphere│  │ COS / 模型 API  │
                └─────────────┘   └───────────────┘
```

- 前端页面、接口、预览产物**同域**，Session Cookie、OAuth 回调与预览 iframe 都不需要额外跨域配置
- `/api` 对应后端 `server.servlet.context-path=/api`
- `/dist/` 对应后端 `code.deploy-path`，实际指向后端工作目录下的 `tmp/code_deploy`

## 1. 前置准备

- JDK 21（运行与构建）、Maven 3.9+
- MySQL 8.x（建议一主一从；单机调试可先指向同一实例）
- Redis 6/7
- Qdrant 1.17（可选，未启用时用 InMemory 回退）
- nginx（宿主机或容器均可）
- 域名、TLS 证书（如需 HTTPS）、GitHub OAuth 应用（如启用第三方登录）
- 腾讯云 COS（封面、聊天图片、头像）、大模型 API Key、SMTP 邮箱授权码

## 2. 数据库初始化

**所有 DDL 只在主库执行**，从库由复制自动同步。

```sql
CREATE DATABASE ai_code_platform DEFAULT CHARACTER SET utf8mb4;
```

1. 新建库先执行 `sql/create_table.sql`（9 张核心表）
2. 再按日期顺序执行全部增量脚本（与新库/旧库无关，均需执行）：

```text
sql/2026-10-10_add_user_email.sql
sql/2026-10-29_add_announcement.sql
sql/2026-10-29_add_point_system.sql
sql/2026-11-22_add_token_usage.sql
sql/2026-12-23_add_app_attachment.sql
sql/2026-12-27_add_user_model_config.sql
```

缺少 `2026-12-23_add_app_attachment.sql` 会导致附件上传失败，缺少 `2026-12-27_add_user_model_config.sql` 会让自定义模型接口报错。重复执行时建表语句带 `IF NOT EXISTS`，加列语句遇到 `Duplicate column name` 忽略即可。

主从连接配置在 `src/main/resources/sharding-pro.yml` 的 `master` / `slave` 两段，JDBC URL 需带上：

```text
?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai&forceConnectionTimeZoneToSession=true
```

> **备份**：生产只挂一台从库并不能当容灾。请配置定时 `mysqldump` 并同步到**异地**存储（对象存储或另一台机器），并定期做恢复演练。

## 3. 环境变量

后端以 `pro` 档启动，敏感配置全部来自环境变量，完整列表见 `application-pro.yml` / `sharding-pro.yml`。以下为最小必填集合（示例值请替换）：

```bash
# 运行环境
SPRING_PROFILES_ACTIVE=pro

# MySQL 主从（连接细节在 sharding-pro.yml）
SPRING_MYSQL_URL=your-mysql-host
SPRING_MYSQL_PORT=3308
SPRING_MYSQL_PASSWORD=your-mysql-password

# Redis
SPRING_REDIS_URL=your-redis-host
SPRING_REDIS_PORT=6379
SPRING_REDIS_PASSWORD=your-redis-password

# 邮件（注册验证码）
MAIL_HOST=smtp.example.com
MAIL_PORT=465
MAIL_USERNAME=no-reply@example.com
MAIL_PASSWORD=your-smtp-auth-code
MAIL_FROM=no-reply@example.com

# 平台模型
BBLABU_BASE_URL=https://api.bblabu.ai/v1
AI_BASE_URL=https://api.deepseek.com
AI_API_KEY=sk-xxx
AI_MODEL_NAME=deepseek-v4.1-flash
GROK_API_KEY=sk-xxx
GROK_MODEL_NAME=grok-4.7
CHATGPT_API_KEY=sk-xxx
CHATGPT_MODEL_NAME=gpt-6.2-sol
ROUTING_AI_BASE_URL=...
ROUTING_AI_API_KEY=...
ROUTING_AI_MODEL_NAME=...
PLAN_AI_BASE_URL=...
PLAN_AI_API_KEY=...
PLAN_AI_MODEL_NAME=...
DASHSCOPE_API_KEY=...
PEXELS_API_KEY=...

# 用户自定义模型 API Key 的加解密主密钥（必填，无默认值）
# 生成方式：openssl rand -base64 32
MODEL_CONFIG_SECRET=replace-with-a-long-random-secret

# COS
COS_HOST=https://<bucket>.cos.<region>.myqcloud.com
COS_SECRET_ID=...
COS_SECRET_KEY=...
COS_REGION=ap-chongqing
COS_BUCKET=...
# ⚠️ 若 pro 档的 code.deploy-path 仍为默认域名，请同步改为你的线上地址
# code.deploy-path: https://your-domain.com/dist

# Qdrant（可选）
QDRANT_URL=127.0.0.1
QDRANT_PORT=6334

# 前端地址 / OAuth
FRONTEND_HOME_PAGE_URL=https://your-domain.com
FRONTEND_AUTH_URL=https://your-domain.com/user/login?error=oauth_failed
GITHUB_CLIENT_ID=...
GITHUB_CLIENT_SECRET=...
```

> `MODEL_CONFIG_SECRET` 所有实例必须一致且上线后不要随意更换：更换后已保存的 API Key 密文无法解密，用户需要重新填写。

## 4. 构建与启动后端

```bash
# 在能访问 Maven 中央仓库的环境构建（不要加 -o 离线参数）
mvn clean package -DskipTests
# 产物：target/ai-code-platform-0.0.1-SNAPSHOT.jar
```

以 systemd 托管（示例）：

```ini
# /etc/systemd/system/icodeai-backend.service
[Unit]
Description=iCodeAI backend
After=network.target

[Service]
User=icodeai
WorkingDirectory=/opt/icodeai
EnvironmentFile=/etc/icodeai/env
ExecStart=/usr/bin/java -Xms1g -Xmx2g -jar /opt/icodeai/ai-code-platform-0.0.1-SNAPSHOT.jar
Restart=always
RestartSec=5
SuccessExitStatus=143

[Install]
WantedBy=multi-user.target
```

```bash
sudo systemctl daemon-reload
sudo systemctl enable --now icodeai-backend
sudo journalctl -u icodeai-backend -f
curl http://127.0.0.1:8082/api/health/
```

> `WorkingDirectory` 决定 `tmp/` 生成目录位置：代码输出在 `tmp/code_output`，部署产物在 `tmp/code_deploy`。如需保留生成结果，请确保该目录持久化并有写权限。

## 5. 构建与上传前端

```bash
cd ai-code-platform-frontend
npm ci
npm run build
# 将 dist/ 内容上传到 nginx 静态目录，如 /usr/share/nginx/html/ai-code-platform
```

前端生产环境变量（`.env.production`）保持相对路径即可：

```dotenv
VITE_API_BASE_URL=/api
VITE_DEPLOY_DOMAIN=/dist
```

## 6. nginx 配置

```nginx
server {
    listen 80;
    server_name your-domain.com;

    root /usr/share/nginx/html/ai-code-platform;
    index index.html;

    gzip on;
    gzip_comp_level 5;
    gzip_min_length 1k;
    gzip_types text/plain text/css application/json application/javascript image/svg+xml font/woff2;

    # 前端带哈希的静态资源，可长缓存
    location /assets/ {
        expires 1y;
        add_header Cache-Control "public, immutable";
        try_files $uri =404;
    }

    # 前端路由（history 模式）回退到 index.html
    location / {
        try_files $uri $uri/ /index.html;
    }

    # 后端接口：注意 proxy_pass 不要带尾斜杠，否则会剥掉 /api 前缀
    location /api/ {
        proxy_pass http://127.0.0.1:8082;
        proxy_http_version 1.1;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;

        # SSE 流式生成：必须关闭缓冲，否则前端拿不到逐帧输出
        proxy_buffering off;
        proxy_cache off;
        proxy_read_timeout 300s;
        proxy_send_timeout 300s;
    }

    # 已部署应用的静态产物（后端 WorkingDirectory/tmp/code_deploy）
    location /dist/ {
        alias /opt/icodeai/tmp/code_deploy/;
        try_files $uri $uri/ =404;
    }

    # 可选：HTTPS 配置
    # listen 443 ssl;
    # ssl_certificate     /etc/nginx/certs/fullchain.pem;
    # ssl_certificate_key /etc/nginx/certs/privkey.pem;
}
```

### nginx 运维注意事项

- **改完先校验再重载**，避免配置错误导致容器/进程反复重启：

```bash
# 宿主机 nginx
sudo nginx -t && sudo systemctl reload nginx

# 容器内 nginx
docker run --rm -v /path/nginx.conf:/etc/nginx/nginx.conf:ro nginx:1.20.2 nginx -t
docker restart nginx
```

- nginx 的注释只能用 `#`，用 `;` 开头会被解析为非法指令（`unexpected ";"`），进程直接退出并触发 `restart always` 循环
- 如果 `proxy_pass` 写的是容器名（如 `http://backend:8082`），nginx 会在**加载配置时解析主机名**；上游容器未启动会直接导致启动失败，可改用容器内 DNS 的 `resolver` + 变量写法延迟到请求时解析，或直接用宿主机 IP
- 若 nginx 直接托管了被部署应用的产物，确认 `mime.types` 覆盖 `.svg` → `image/svg+xml`，否则浏览器会把 `logo.svg` 当未知二进制下载

## 7. 上线检查清单

- [ ] `curl http://127.0.0.1:8082/api/health/` 返回 `ok`
- [ ] `curl -H "Host: your-domain.com" http://127.0.0.1/` 返回前端首页
- [ ] `curl -H "Host: your-domain.com" http://127.0.0.1/api/user/get/login` 返回未登录的 JSON，而不是 502/404
- [ ] `/api/doc.html` 可打开（若生产不希望暴露接口文档，可在 nginx 层屏蔽）
- [ ] 注册 / 登录（邮箱验证码或 GitHub OAuth）可用
- [ ] 创建应用并生成一次：SSE 逐字输出正常（无缓冲卡顿）、深度思考与工具块正常展示
- [ ] 模型配置页新增自定义模型、测试连通性成功，生成时可选并生效
- [ ] 部署一次应用，`/dist/{deployKey}/` 可访问
- [ ] 检查 `journalctl -u icodeai-backend` 无启动告警与密钥相关错误
- [ ] 数据库已配置异地定时备份

## 8. 升级与回滚

升级：

1. 备份当前 jar、nginx 配置与数据库
2. 执行新增的 `sql/` 增量脚本（只在主库）
3. 替换 jar → `systemctl restart icodeai-backend`
4. 重新构建并上传前端 `dist/`

回滚：

1. 恢复上一版 jar 与前端 `dist`
2. 数据库增量脚本通常向后兼容，一般无需回滚；涉及删列/删表时按脚本注释先备份再操作
3. 重启后端并重新执行第 7 节检查

## 9. 桌面端发布（可选）

桌面端复用同一套前端，`online` 模式直接加载线上站点，因此**前端更新后无需重新打包桌面端**；仅在需要离线演示时用 `local` 模式构建并打包，详见前端仓库 README 的「桌面端」章节。
