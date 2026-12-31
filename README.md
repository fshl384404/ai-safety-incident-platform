# AI 安全事件通报平台

AI 安全事件通报平台用于记录和查阅 AI 安全事件。每条事件集中呈现中文标题与摘要、英文原文、公开来源、事件时间线和修订记录，并连接相关报告与社区讨论。

## 事件浏览

- 按关键词、发生年份、威胁类型和标签筛选，并按通报时间、发生时间或更新时间排序
- 查看事件来源、时间线、评论、关联报告和相关讨论
- 在公开修订历史中查看版本、修改时间、说明和字段变化
- 通过统计图表浏览事件年份、威胁类型、供应商和模型
- 使用事件详情的收藏与浏览记录功能（需登录，仅自己可见）
- 通过“AI 搜索助手”用自然语言查找事件，数据库检索优先，配置模型后生成简短总结
- 搜索助手对指定发生日期范围内的全部已发布事件评分，未指定日期时检索全部已发布事件。每个关键词命中中英文标题计 5 分、启用标签计 4 分、中英文摘要计 3 分、事件 JSON 文档计 1 分。各项可累加，同一字段的两种语言只计一次。返回总分最高的 6 条，同分按发布时间、事件编号降序排列。
- AI 搜索走 `/api/search-assistant/stream` SSE 真流式接口：先推 `meta`（关键词与候选事件，立即展示），再逐 token 推 `delta`（摘要实时打字），最后推 `done`；`/api/search-assistant` 保留非流式 JSON 兜底
- 搜索助手按用户 ID / IP 限流（默认每分钟 20 次，可用 `AI_RATE_LIMIT` 覆盖），防匿名刷模型额度；Redis 不可用时降级为单机内存计数
- `/api/tags` 与 `/api/statistics` 使用 Spring Cache + Redis 缓存（键前缀 `ais:cache:facets:published`、`ais:cache:statistics:published`，TTL 5 分钟），事件发布/修订/归档与标签维护后同步清除缓存，Redis 异常时自动回源数据库不报错

## 报告与社区

- 公开报告页采用紧凑台账，每页 10 条，支持全部 / 待审核 / 已处理筛选、关键词搜索和数字分页；游客与注册用户看到相同视图，提交报告、举报等需登录操作时弹窗提示并在登录后继续原操作
- 提交报告，查看待审核或已处理状态及管理员回复；报告详情为单栏信笺卡片，展示正文、来源、管理员回复与关联事件；管理员在管理后台处理报告并关联事件
- 社区页采用三列大卡片测量式瀑布流，每页 15 条；每条帖子按 id 确定性生成参数化立体线框 SVG 封面（与事件页同源的密集轮廓塑形，形体与色板独立轮换）；支持最新/评论最多/我参与排序、搜索与分页；仅默认浏览时显示占两列的“今日热议”块
- 帖子详情展示充满封面、作者与评论数、关联事件卡与评论；标签只属于事件，帖子、报告和评论均无标签与分类
- 评论事件，发布社区帖子并参与讨论；订阅标签，接收匹配事件的站内通知
- 个人中心（`/me`）聚合工作台、通知、我的报告、帖子与评论、订阅、收藏与浏览、账号设置七个子页；工作台只做总览，完整列表与管理动作归各子页；账号设置支持修改昵称、从 8 款平台同色系预设头像中挑选、修改密码与注销账户（注销后停用并匿名化账号，清理个人通知/订阅/收藏/浏览记录，已发布内容保留并显示为「已注销用户」，管理员账号不可注销）

## 交互底座与查询优化

- 原生 `prompt/confirm` 全量替换为基于 Reka UI 的统一 Promise 对话框（`ui.js` + `PromptHost.vue`），内置必填、长度、自定义校验与危险操作样式；合并重复事件改为带实时防抖搜索的对话框
- 列表请求支持取消上一次未完成请求与关键词防抖；首次加载显示骨架屏，翻页/筛选时保留旧列表轻量刷新（顶部细进度条），删除最后一页最后一条时自动回退页码
- 同源路由跳转支持浏览器前进/后退滚动位置恢复；报告列表返回保留筛选页码，个人中心切换子页不重建外壳，事件详情切换修订版本原地更新并缓存快照；页面动态更新 `document.title`
- 查询与连接优化：工作台 8 个计数合并为单条 SQL 并补 `idx_author_kind_vis(author,kind,visibility,id)` 复合索引；分页 `count(*)` 自动剥掉 `ORDER BY`（按 `?` 数量截取参数前缀）；事件编辑标签批量一次查询；事件列表直接返回来源数组供首页轮播复用（轮播切换 0 详情接口调用）；会话有效性校验仅作用于 `/api` 并带 5 秒短缓存；登录限流在 Redis 故障时自动降级内存计数，支持 `X-Forwarded-For` 代理头；重复未结举报拦截，仍有关联的标签删除自动转为停用

## 管理功能

- 创建、编辑、发布、归档和恢复事件
- 维护事件来源、时间线和标签
- 处理报告及用户举报，管理账号和标签

## 技术组成

| 层次 | 技术 |
| --- | --- |
| 前端 | Vue 3、Vite、Reka UI、ECharts |
| 后端 | Java 24、Spring Boot 3.5、Spring Security |
| 数据访问 | MyBatis-Plus、Spring JDBC |
| 数据库与缓存 | MySQL 8.x、Redis 7.x |
| 部署 | Docker Compose |

## 启动

### Docker Compose 演示

在项目根目录执行下面的命令，等待三个服务就绪后访问 [本地首页](http://127.0.0.1:8888)。

```sh
docker compose up -d --build --wait
docker compose ps
```

使用 Linux 容器和支持 BuildKit 的新版 Docker Compose。镜像构建阶段会校验 Node.js 和 Maven 压缩包，安装锁定的前端依赖，编译 Vue 页面，再将静态资源打进 Spring Boot JAR。运行阶段使用 JDK 25。首次构建需要访问镜像仓库、Node.js 官网、npm 和 Maven Central。

可复制 `.env.example` 为 `.env` 并设置演示密码和端口。宿主机端口默认为 `WEB_PORT=8888`、`MYSQL_PORT=13306`、`REDIS_HOST_PORT=16379`。旧版 `.env` 如用 `REDIS_PORT` 自定义端口，请将该项改名为 `REDIS_HOST_PORT`。本机运行 Java 仍使用 `REDIS_PORT`，值应与目标 Redis 的宿主机端口一致。容器间始终使用 `redis:6379`。

- `GET /api/health` 返回数据库、Redis 和总体状态。某项依赖不可用时，总体状态为 `DEGRADED`。
- Docker 使用 `GET /api/health?ready`，仅当应用初始化完成且两项依赖都可用时返回 HTTP 200，否则返回 503。启动宽限期为 25 秒，正常运行后每隔 5 秒检查一次，连续三次失败后标记为 `unhealthy`。依赖恢复后检查成功即可恢复健康。Redis 故障期间部分功能仍可回源数据库。
- `docker compose down` 停止并移除容器，保留数据卷。再次运行启动命令会复用数据。

搜索助手配置：在 `.env` 或本机环境变量中填写 `AI_BASE_URL`、`AI_MODEL` 和 `AI_API_KEY` 后重建应用（密钥不要写入仓库）；未配置时仍可使用数据库关键词搜索，接口返回 `aiAvailable: false`。前端使用标准路径 SPA 路由（全局事件委托拦截同源 `<a>` 左键点击，支持前进后退与 URL 筛选参数同步，不整页刷新）。

本机启动：先安装并启动 MySQL 8.0 及以上、Redis、Java 24、Maven 3.9 和 Node.js 22 及以上（已在 MySQL 8.0.46、Redis 3.2.100、Node.js 22.23.4 上验证）。登录和注册的限流优先使用 Redis 全局限流，Redis 未启动时自动降级为本地内存计数兜底，`/api/health` 会显示 DEGRADED 但登录仍可用。在 MySQL 中创建数据库和应用账号（仅首次需要）：

```sql
CREATE DATABASE ai_safety CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE USER 'ai_safety_app'@'127.0.0.1' IDENTIFIED BY 'local-app-only';
GRANT ALL PRIVILEGES ON ai_safety.* TO 'ai_safety_app'@'127.0.0.1';
```

本机建库后，用 MySQL 客户端选中 `ai_safety` 库并执行 [连通性探测初始化脚本](database/init/001-connectivity-probe.sql)。Docker 在首次初始化空数据卷时自动执行它。

在 PowerShell 中设置本机 MySQL 和 Redis 的端口，再构建并运行：

```powershell
$env:DB_URL = 'jdbc:mysql://127.0.0.1:3306/ai_safety?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai'
$env:DB_USERNAME = 'ai_safety_app'; $env:DB_PASSWORD = 'local-app-only'; $env:REDIS_PORT = '6379'
cd frontend; npm ci; npm run build
cd ../backend; mvn package
java -jar target/ai-safety-backend-0.1.0-SNAPSHOT.jar
```

访问 `http://127.0.0.1:8080`。以后启动时可跳过 `npm ci`。Windows 版 Redis 可运行 `redis-server --port 6379`。若沿用已有旧库，启动时 `DemoDataInitializer` 会自动补齐 `app_user.avatar` 列、删除已废弃的 `contribution.category` 列、清空废弃的 `contribution.labels` 并创建 `favorite`、`view_history` 表。

### 管理端与用户闭环补充
- 事件、普通用户、帖子和评论支持管理员彻底删除（物理删除并清理外键关联的举报、评论、标签、通知等记录）；带举报的内容可直接删除，未关联标签仍可物理删除，关联标签删除时自动转停用。
- 举报处理提供一键操作：隐藏内容并办结该内容全部未办结举报、删除内容并清理举报、驳回举报保留内容、删除单条举报记录；举报卡片直接展示被举报内容完整正文与原文上下文链接。
- 后台采用左侧图标导航栏 + 表格对齐台账工作区（事件/报告/内容/举报/用户/标签/广播/审计），按钮统一短文案（处理/隐藏/恢复/删除/驳回/编辑/定位），隐藏/恢复/驳回零弹窗直接执行；「处理」打开统一处理弹窗 `ModerateModal.vue`；审计记录显示对象当前状态，支持一键定位高亮目标行或原地恢复隐藏内容。首次导入种子后写入 `app_meta` 标记，手动删除的事件或演示用户不会在重启时重新导入；报告/帖子隐藏或删除时会自动清空指向它们的历史通知链接，订阅事件每次正式修订也会向当前命中标签的订阅者更新通知。
- 管理员处理报告、隐藏/删除内容后会自动向作者发送站内通知（`user_message` 表，合并进 `/api/notices` 与个人中心未读数）；后台「通知广播」可向全部启用普通用户群发信息，并提供历史广播记录。合并重复事件的前端入口已移除。
- 提交报告支持选择关联事件（选填，最多 20 条），从事件详情页点「＋ 提交报告」自动带入该事件；新建标签使用分类下拉框；新建事件入口 `/admin/new` 路由已修复。
- 事件详情页展示公开来源链接、来源标题、时间线、英文原文摘要和关联报告。

## 项目结构

```text
.
├─ backend/      Java 后端
├─ frontend/     Vue 前端
├─ database/     数据库初始化文件
└─ compose.yml   服务编排配置
```
