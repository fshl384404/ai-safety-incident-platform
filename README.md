# AI 安全事件通报平台

AI 安全事件通报平台用于记录和查阅 AI 安全事件。每条事件集中呈现中文标题与摘要、英文原文、公开来源、事件时间线和修订记录，并连接相关线索与社区讨论。

## 事件浏览

- 按关键词、发生年份、威胁类型和标签筛选，并按通报时间、发生时间或更新时间排序
- 查看事件来源、时间线、评论、关联线索和相关讨论
- 在公开修订历史中查看版本、修改时间、说明和字段变化
- 通过统计图表浏览事件年份、威胁类型、供应商和模型

## 用户参与

- 提交线索，查看待审核或已处理状态
- 评论事件，发布社区帖子并参与讨论
- 订阅标签，接收匹配事件的站内通知
- 搜索线索和社区帖子

## 管理功能

- 创建、编辑、发布、归档和恢复事件
- 维护事件来源、时间线和标签
- 处理线索及用户举报，管理账号和标签

## 技术组成

| 层次 | 技术 |
| --- | --- |
| 前端 | Vue 3、Vite、ECharts |
| 后端 | Java 24、Spring Boot 3.5、Spring Security |
| 数据访问 | MyBatis-Plus、Spring JDBC |
| 数据库与缓存 | MySQL 8.4、Redis 7.4 |
| 部署 | Docker Compose |

## 启动

Docker Compose 演示：在项目根目录运行 `docker compose up -d --build --wait`，访问 `http://127.0.0.1:8888`。

事件搜索页提供“AI 搜索助手”，用于理解模糊描述、查找相关事件并展示关联线索或社区讨论。配置本地 OpenAI 兼容模型时，在 `.env` 中填写 `AI_BASE_URL` 和 `AI_MODEL` 后重建应用；未配置时仍可使用数据库关键词搜索。

本机启动：先安装并启动 MySQL 8.4、Redis 7.4、Java 24、Maven 3.9 和 Node.js 24。在 MySQL 中创建数据库和应用账号（仅首次需要）：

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

访问 `http://127.0.0.1:8080`。以后启动时可跳过 `npm ci`。

## 项目结构

```text
.
├─ backend/      Java 后端
├─ frontend/     Vue 前端
├─ database/     数据库初始化文件
└─ compose.yml   服务编排配置
```
