# AI 安全事件通报平台

AI 安全事件通报平台用于记录和查阅 AI 安全事件。每条事件集中呈现中文标题与摘要、英文原文、公开来源、事件时间线和修订记录，并连接相关报告与社区讨论。

## 事件浏览

- 按关键词、发生年份、威胁类型和标签筛选，并按通报时间、发生时间或更新时间排序
- 查看事件来源、时间线、评论、关联报告和相关讨论
- 在公开修订历史中查看版本、修改时间、说明和字段变化
- 通过统计图表浏览事件年份、威胁类型、供应商和模型
- 使用事件详情的收藏与浏览记录功能（需登录，仅自己可见）
- 通过“AI 搜索助手”用自然语言查找事件，数据库检索优先，配置模型后生成简短总结

## 报告与社区

- 公开报告页采用紧凑台账，每页 10 条，支持全部 / 待审核 / 已处理筛选、关键词搜索和数字分页；游客与注册用户看到相同视图，提交报告、举报等需登录操作时弹窗提示并在登录后继续原操作
- 提交报告，查看待审核或已处理状态及管理员回复；报告详情为单栏信笺卡片，展示正文、来源、管理员回复与关联事件；管理员在管理后台处理报告并关联事件
- 社区页采用三列大卡片测量式瀑布流，每页 15 条；每条帖子按 id 确定性生成参数化立体线框 SVG 封面（与事件页同源的密集轮廓塑形，形体与色板独立轮换）；支持最新/评论最多/我参与排序、搜索与分页；仅默认浏览时显示占两列的“今日热议”块
- 帖子详情展示充满封面、作者与评论数、关联事件卡与评论；标签只属于事件，帖子、报告和评论均无标签与分类
- 评论事件，发布社区帖子并参与讨论；订阅标签，接收匹配事件的站内通知
- 个人中心（`/me`）聚合工作台、通知、我的报告、帖子与评论、订阅、收藏与浏览、账号设置七个子页；工作台只做总览，完整列表与管理动作归各子页；账号设置支持修改昵称、从 8 款平台同色系预设头像中挑选、修改密码与注销账户（注销后停用并匿名化账号，清理个人通知/订阅/收藏/浏览记录，已发布内容保留并显示为「已注销用户」，管理员账号不可注销）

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

Docker Compose 演示：在项目根目录运行 `docker compose up -d --build --wait`，访问 `http://127.0.0.1:8888`。

搜索助手配置：在 `.env` 或本机环境变量中填写 `AI_BASE_URL`、`AI_MODEL` 和 `AI_API_KEY` 后重建应用（密钥不要写入仓库）；未配置时仍可使用数据库关键词搜索，接口返回 `aiAvailable: false`。

本机启动：先安装并启动 MySQL 8.0 及以上、Redis、Java 24、Maven 3.9 和 Node.js 22 及以上（已在 MySQL 8.0.46、Redis 3.2.100、Node.js 22.23.4 上验证）。注意登录和注册的限流依赖 Redis，Redis 未启动时登录会失败，`/api/health` 也会显示 DEGRADED。在 MySQL 中创建数据库和应用账号（仅首次需要）：

```sql
CREATE DATABASE ai_safety CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE USER 'ai_safety_app'@'127.0.0.1' IDENTIFIED BY 'local-app-only';
GRANT ALL PRIVILEGES ON ai_safety.* TO 'ai_safety_app'@'127.0.0.1';
```

在 PowerShell 中设置本机 MySQL 和 Redis 的端口，再构建并运行：

```powershell
$env:DB_URL = 'jdbc:mysql://127.0.0.1:3306/ai_safety?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai'
$env:DB_USERNAME = 'ai_safety_app'; $env:DB_PASSWORD = 'local-app-only'; $env:REDIS_PORT = '6379'
cd frontend; npm ci; npm run build
cd ../backend; mvn package
java -jar target/ai-safety-backend-0.1.0-SNAPSHOT.jar
```

访问 `http://127.0.0.1:8080`。以后启动时可跳过 `npm ci`。本机 Windows 版 Redis 可直接运行 `redis-server --port 6379`（本机位于 `D:\tools\Redis-x64-3.2.100\Redis-x64-3.2.100`）。若沿用已有旧库，启动时 `DemoDataInitializer` 会自动补齐 `app_user.avatar` 列、删除已废弃的 `contribution.category` 列、清空废弃的 `contribution.labels` 并创建 `favorite`、`view_history` 表。

`mvn package` 会执行 16 个后端测试（含三身份权限矩阵隔离、头像与注销回归），需在 MySQL 与 Redis 已启动的环境下运行。

## 项目结构

```text
.
├─ backend/      Java 后端
├─ frontend/     Vue 前端
├─ database/     数据库初始化文件
└─ compose.yml   服务编排配置
```
