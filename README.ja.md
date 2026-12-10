<div align="center">

# AfterFrame

**招待制の映画・ドラマ鑑賞ログ＆理由がわかるパーソナライズ AI レコメンドアプリ。**

[English](README.md) · [简体中文](README.zh-CN.md) · [Español](README.es.md) · **日本語**

公開サイト：[afterframefilm.com](https://afterframefilm.com)

</div>

---

## 概要

AfterFrame は、親しい友人同士の小さなコミュニティ向けに設計された招待制のプライベート鑑賞ログです。観た作品の記録、共有リストの作成、監督ごとの探索、そして根拠のある AI レコメンドを、公開フィードや SNS のノイズなしで楽しめます。

個人の鑑賞記録、0.5 刻みの星評価（0.5–5.0）、メモは**デフォルトで完全非公開**です。二人向けマッチング（Movie Match）や嗜好の相性診断などのソーシャル機能は、双方の明示的な同意を前提としています。

## 主な特徴

- **4 カテゴリ・約 10 万作品のカタログ** — 映画約 5 万本、ドラマ 2.8 万本、アニメ 1.4 万本、ドキュメンタリー 0.8 万本を収録。多言語タイトル・監督別名、IMDb 評価、TMDB ポスター＆監督ポートレート、シーズン／エピソード管理に対応。
- **グローバル検索＆レスポンシブポスターウォール** — 全 10 万作品を一括検索でき、結果ページで 5 種類のカテゴリ絞り込みに対応。ブラウズ画面ではシンプルな並び替え（新着 / IMDb ベイズ評価順 / 人気順）と、デスクトップ 6 列・モバイル 2 列のポスターグリッドを提供。
- **マイライブラリ＆視聴進捗管理** — 「観た / 観たい / 視聴中 / 中断」のステータス、シーズン・話数記録、0.5–5.0 評価、プライベートメモに対応し、ポスターグリッド表示とリスト表示をワンクリックで切り替え可能。
- **説明可能な AI レコメンド** — 決定論的検索＋カテゴリ別の嗜好プロファイル＋ OpenAI による意図解析・リランキング・多言語の推薦理由生成を組み合わせ、カテゴリ別キャッシュ・日次クォータ管理・AI 停止時のフォールバックを完備。
- **プライバシー重視のソーシャル機能**
  - **共有コレクション** — 友人との共同編集・退出、4 カテゴリタブ、ページネーション、カード／リスト切替、ドラッグ＆ドロップでの並び替えに対応。
  - **二人向けマッチング（Movie Match）** — 双方の同意のもと 4 カテゴリ別におすすめを提示。ページ表示時に AI コストゼロで初期 6 作品を即時提案し、自由記述の気分指定にも対応。
  - **嗜好の相性診断（Film Compatibility）** — 共通評価・ジャンル特徴・監督・年代の一致度をカテゴリ別に可視化（個人メモは非公開）。
  - **Cinematic DNA＆3×3 テイストグリッド** — 映画データのみから AI が嗜好プロファイルを生成。3×3 映画グリッドはブラウザ上で PNG 画像として書き出し可能。
- **招待制ガバナンス＆3 言語 UI** — ハッシュ化された使い切り招待コード、メンバーへの招待権限付与・剥奪、監査ログ付き管理画面、および **English / 简体中文 / Español (MX)** の 3 言語 UI に対応。

## 技術スタック

| レイヤー | 技術 |
| --- | --- |
| フロントエンド | React, TypeScript, Vite |
| バックエンド | Java 21, Spring Boot, Spring Security（モジュラーモノリス） |
| データベース | PostgreSQL, Flyway（36 マイグレーション）, Spring `JdbcClient` |
| AI | OpenAI API（意図解析・リランキング・推薦理由生成・Cinematic DNA） |
| インフラ・CI | Railway（`web`, `api`, PostgreSQL）+ GitHub Actions CI |

## ローカル開発

詳細なセットアップ手順は [docs/local-development.md](docs/local-development.md) を参照してください。

```bash
# 1. ローカル PostgreSQL を起動
docker compose up -d --wait postgres

# 2. バックエンドのビルド＆検証（backend/ 内）
./mvnw -B -ntp clean verify        # Windows: .\mvnw.cmd -B -ntp clean verify

# 3. フロントエンドの依存関係インストール＆起動（frontend/ 内）
npm ci
npm run dev
```

## ドキュメント

- [要件・ドキュメント索引](docs/README.md) — ドキュメント構成と意思決定記録
- [プロジェクト憲章](docs/01-project-charter.md) — 目的とリリース範囲
- [プロダクト要件定義](docs/02-product-requirements.md) — 機能要件とプライバシー方針
- [アーキテクチャ・データ設計](docs/03-architecture-and-data.md) — システム境界とデータモデル
- [デリバリー・受入計画](docs/04-delivery-and-acceptance.md) — マイルストーンと受入記録
- [データソース・コンプライアンス](docs/05-data-sources-and-compliance.md) — 出典と権利管理

## クレジット

評価データは [IMDb](https://www.imdb.com/) に基づきます。本プロダクトは [TMDB](https://www.themoviedb.org/) API を使用していますが、TMDB による承認・認定を受けたものではありません。構造化メタデータは [Wikidata](https://www.wikidata.org/) を参照しています。
