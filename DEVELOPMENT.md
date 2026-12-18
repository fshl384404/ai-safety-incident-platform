# 本地开发与演示

需要安装 JDK 24、Maven 3.9+、Node.js 24、npm 和 Docker Desktop。第一次启动 Compose 时会下载 MySQL 与 Redis 镜像。

## 1. 启动本地依赖

在 `code` 目录打开 PowerShell：

```powershell
docker compose up -d --wait mysql redis
docker compose ps
```

服务只绑定本机回环地址。MySQL 使用 `127.0.0.1:13306`，Redis 使用 `127.0.0.1:16379`。数据保存在 `code` 项目自己的 Docker 卷中，不会使用本机 MySQL80 服务。

初始演示连接值写在 `.env.example` 中，仅用于本机课程开发，不可用于互联网部署。需要更改时，将其复制为 `.env` 并设置 Compose 环境。后端本地运行时，通过 `DB_URL`、`DB_USERNAME`、`DB_PASSWORD`、`REDIS_HOST` 和 `REDIS_PORT` 环境变量设置连接。`.env` 不会提交到 Git。

首次启动后端会通过 `schema.sql` 安全创建业务表，并以唯一种子 ID 补齐 1,652 条带来源的演示事件。已有编号会跳过，保留编辑和修订记录。初始化还会补充离线生成的标签和社区演示数据，历史数据初始化不发送订阅通知。不会清理原有项目卷。管理员账号为 `admin`，默认密码 `LocalDemo2026!`，首次初始化可用 `ADMIN_PASSWORD` 设置密码。初始化后请在个人账号页修改，运行测试时同步设置终端的 `ADMIN_PASSWORD`。

## 2. 启动后端

另开一个 PowerShell 窗口：

```powershell
cd code/backend
mvn verify
mvn spring-boot:run
```

集成测试通过 MyBatis-Plus 从项目 MySQL 读取固定测试值。接口 `GET http://127.0.0.1:8080/api/health` 检查数据库与 Redis。

## 3. 启动前端

再开一个 PowerShell 窗口：

```powershell
cd code/frontend
npm ci
npm run dev
```

浏览器访问 `http://127.0.0.1:5173/`。页面经 Vite `/api` 代理访问后端，只用于开发环境联调。

注册普通账号后可订阅标签、发表评论、发布社区帖子和提交线索。管理员从导航栏进入管理后台后，可以保存草稿、预览并发布、撰写公开修订说明、查看历史、归档及恢复事件、处理线索、维护标签、管理账号和处理举报。事件详情的修改历史默认折叠，选择版本后可以直接查看该版本页面，字段差异仍可展开。统计页使用 ECharts 展示真实数据库聚合结果，点击图表项目可以回到对应筛选。帖子可以关联公开事件，事件详情会列出相关线索、社区讨论和相似事件。事件归档后，关联帖子仍保留，但失效事件链接会隐藏，事件评论随事件详情一起不可见。

## 4. Compose 演示

在 `code` 目录的 PowerShell 中运行下列脚本。脚本启动依赖、构建前端、执行后端集成测试、生成含前端的 JAR，并通过微软官方 OpenJDK 25 容器启动。程序按 JDK 24 编译。入口为 [本地演示](http://127.0.0.1:8888/)。

```powershell
.\start-demo.ps1
docker compose ps
```

已有镜像可用 `docker compose up -d --wait` 重启。修改源码后重新执行脚本。全新检出不含 target 下的 JAR，先运行脚本。可选的 `APP_DOCKERFILE=Dockerfile` 走全容器源码构建，需要拉取 Node、Maven 及 Temurin 镜像，本机镜像代理返回 403，此路径未验证。若出现依赖下载错误，改用前面三节的 JDK、Maven 和 Vite 启动方式。未运行容器中的后端时，Vite 开发服务器通过 `/api` 代理连接 `127.0.0.1:8080`。

## 5. 停止

分别在前后端终端按 `Ctrl+C`，再在 `code` 目录运行：

```powershell
docker compose down
```

此命令停止项目容器并保留项目数据卷。


## 6. 接口与数据

- `GET /api/session` 返回当前用户和 CSRF 令牌。写请求带 `X-CSRF-TOKEN` 并保留会话 Cookie，切换身份后重新获取。登录与注册使用 `POST /api/auth/login`、`POST /api/auth/register`。
- `GET /api/events?year=2021&keyword=Pony&page=1&size=10` 可组合 `threatTagId`、`tagId`、`from`、`to` 和 `sort`。标签编号见 `GET /api/tags`。详情及修订历史分别访问 `GET /api/events/{id}` 和其下的 `/revisions`。
- `GET /api/feed?kind=REPORT` 展示线索，POST 和 COMMENT 分别表示帖子、评论。POST 和 REPORT 支持 `keyword` 搜索标题、正文、标签、来源链接及关联事件标题，REPORT 还可以组合 `state`，POST 可以组合 `sort=hot`。使用 `POST /api/contributions` 写入。订阅使用 `PUT /api/subscriptions/{id}`，通知使用 `GET /api/notices`。
- `/api/admin/events` 管理事件，编辑和状态操作要求行版本。处理线索使用 `POST /api/admin/reports/{id}`，其他后台操作见 `/api/admin/manage/{area}`。完整参数和事务示例见 `backend/src/test/java/edu/course/aisafety/PlatformIntegrationTest.java`。

事件数据来自 2026-12-14 AI Incident Database 快照。导入 1,652 条已映射记录，其中保留 27 条现有演示事件，新增 1,625 条。MIT 分类草案尚未映射的 228 条不导入。标题和摘要使用 AIID 英文原文，不做自动翻译或风险评级。27 条演示事件详情可展开本地保存的完整英文报道，另有 1,548 条详情展示自动截取的英文节选，77 条仅显示摘要和来源链接。报道正文来自备份中的 reports.csv，仅用于本地课程演示，通过只读卷挂载，不写入 Git 项目。报道版权可能独立于 AIID 数据库许可。平台通报时间为演示排期，分布于 2026-12-14 至 2027-01-06。事件发生日期和来源发布日期单独记录。威胁类型使用映射表，供应商、模型、技术、行业、地区和影响对象标签由离线脚本根据 AIID 主体字段及标题摘要中的明确关键词匹配，仍需人工抽查。10 条事件有第二版公开修订示例。另有 20 条公开线索、40 条社区帖子和 320 条评论作为本地交互演示数据。尚未逐条人工核验事件和来源。AIID 数据按 [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/) 署名共享。事件列表按平台通报时间排序，标签分布按事件计数。来源保存在事件 JSON 中，标签关系、报告关联、订阅、通知、修订及审计分表保存。MyBatis-Plus 负责账号读取与连接检查，业务查询和事务写入使用 Spring JDBC。

## 公开统计与事件关联

- `GET /api/statistics` 汇总已发布事件。来源数按各事件来源条目累加，在用标签按启用且关联公开事件的标签去重。含报道的事件需要本地材料和当前来源 URL 一致。年份按发生日期统计，接口只返回有记录的年份，折线图在首末年份之间补齐未收录年份，按零条绘制。威胁类型环形图按各类标签关联次数计算占比。供应商和模型各取前十，同一事件可匹配多个标签。
- `GET /api/events/{id}` 返回公开线索、最近六条可见帖子和相关事件。`GET /api/events/{id}/related` 也可单独查询。每个共同威胁类型计 3 分，模型和供应商各计 2 分，技术计 1 分。同分按通报发布时间和事件编号倒序，最多六条。分值只用于排序。
- `POST /api/contributions` 发布帖子时可传入一个已发布事件的 `eventId`。编辑帖子时通过 `PATCH /api/contributions/{id}` 更换关联，传入 null 解除关联，省略字段保留原关联。

## 桌面端页面体验

- 首页筛选结果上方显示当前条件，每个条件可单独移除，或一次清除全部。
- 事件详情提供概览、时间线、来源、修订历史、讨论与线索页面内跳转，时间线为空时不显示其导航项。
- 管理后台分为内容工作区和平台管理两组。概览卡片可进入对应列表，事件草稿卡片直接启用草稿筛选。
- 页面共用 `Pages.vue` 的加载、失败、重试和空结果状态。桌面体验回归脚本为 `../produce/release-check/desktop-polish.cjs`。
