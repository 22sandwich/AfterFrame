<div align="center">

# AfterFrame

**面向小圈子好友的邀请制观影日志与可解释个性化 AI 推荐系统。**

[English](README.md) · **简体中文** · [Español](README.es.md) · [日本語](README.ja.md)

线上站点：[afterframefilm.com](https://afterframefilm.com)

</div>

---

## 项目简介

AfterFrame 是一个仅限受邀好友使用的私人观影空间，用于记录看过的作品、与朋友共建共享片单、按导演探索片库，并获得有据可查的 AI 推荐——没有公开动态流、没有信息流噪音，也没有社交压力。

个人观影记录、半星评分（0.5–5.0）与私人笔记**默认完全私密**；双人选片、口味匹配度等好友功能均遵循显式授权与隐私边界。

## 核心亮点

- **约 10 万部四品类片库** — 收录约 5 万部电影、2.8 万部电视剧、1.4 万部动漫与 0.8 万部纪录片，包含多语标题与导演多语别名、IMDb 评分、TMDB 海报与导演肖像、以及分季分集信息。
- **全局搜索与响应式海报墙** — 顶部支持一次搜遍全部 10 万部作品（结果页带五类筛选与类型角标），浏览区支持极简排序（最新 / IMDb 贝叶斯最高分 / 最热门），自动适配桌面 6 列 / 手机 2 列海报墙。
- **我的观影与追剧管理** — 支持「看过 / 想看 / 正在追 / 已弃剧」状态、分季分集进度、0.5–5.0 半星评分与私人笔记，并可在海报卡片墙与紧凑列表视图间一键切换。
- **可解释 AI 推荐引擎** — 确定性哈希连接召回 + 按四大品类隔离的个人口味画像 + OpenAI 意图解析、重排与多语推荐理由，内置按频道缓存、每日预算与配额控制以及无 AI 时的确定性降级。
- **克制的私人社交功能**
  - **个人与共享片单** — 支持好友协作编辑与自主退出、四分类标签、分页、卡片/列表切换以及海报卡片拖拽排序。
  - **双人选片（Movie Match）** — 需双方开启双向授权，按四大品类独立匹配，进入页面零 AI 成本即时展示 6 部均衡推荐，也支持输入今晚想看的氛围由 AI 定制。
  - **好友口味匹配度** — 按电影/电视剧/动漫/纪录片分别计算共同评分、题材特征、导演与年代偏好重合度，绝不泄露私人笔记。
  - **观影基因（Cinematic DNA）与品味九宫格** — 基于纯电影数据生成 AI 观影基因画像；支持制作 3×3 电影品味九宫格并纯前端 Canvas 导出高清 PNG。
- **邀请制治理与三语界面** — 单次有效哈希邀请码、管理员可下放与收回好友邀请权限、完整审计日志后台，以及完整的 **English / 简体中文 / Español (MX)** 三语界面。

## 技术栈

| 层级 | 技术选型 |
| --- | --- |
| 前端 | React, TypeScript, Vite |
| 后端 | Java 21, Spring Boot, Spring Security（模块化单体） |
| 数据库 | PostgreSQL, Flyway（36 个迁移版本）, Spring `JdbcClient` |
| AI 能力 | OpenAI API（意图解析、重排、可解释理由、观影基因） |
| 部署与 CI | Railway（`web`、`api`、PostgreSQL）+ GitHub Actions CI |

## 本地运行

完整环境配置请参见 [docs/local-development.md](docs/local-development.md)。

```bash
# 1. 启动本地 PostgreSQL
docker compose up -d --wait postgres

# 2. 构建并验证后端（在 backend/ 目录下）
./mvnw -B -ntp clean verify        # Windows: .\mvnw.cmd -B -ntp clean verify

# 3. 安装依赖并启动前端（在 frontend/ 目录下）
npm ci
npm run dev
```

## 项目文档

- [需求与文档索引](docs/README.md) — 文档分工、需求编号与决策记录
- [项目章程](docs/01-project-charter.md) — 产品定位与发布范围
- [产品需求文档](docs/02-product-requirements.md) — 功能需求与隐私规则
- [架构与数据设计](docs/03-architecture-and-data.md) — 系统边界与数据模型
- [交付与验收计划](docs/04-delivery-and-acceptance.md) — 里程碑与验收记录
- [数据源与合规说明](docs/05-data-sources-and-compliance.md) — 数据来源与合规治理

## 数据致谢

评分信息来源 [IMDb](https://www.imdb.com/)。本产品使用 [TMDB](https://www.themoviedb.org/) API，但并非 TMDB 官方认证或背书的产品。结构化元数据参考 [Wikidata](https://www.wikidata.org/)。
