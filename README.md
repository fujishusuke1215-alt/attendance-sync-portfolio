# 出社管理システム — ローカル検証デモ

月途中に入社した社員が、名簿同期前に出社QRで打刻し、月初の架空名簿同期後も本人履歴を引き継ぎ、未送信分を当日分とまとめて模擬ZACへ送る流れを試せるサンプルです。Java 21、Spring Boot、PostgreSQL、React、TypeScriptで構成しています。実Entra ID・実ZACへ接続する機能はありません。

**まず試す**

- [PCデモ](#pcデモ)
- [設計資料](docs/README.md)
- [テストと品質チェック](#テスト)

## 見どころ

1. **同期前後の本人識別と履歴保持** — 外部IDはテナントIDとオブジェクトIDで解決し、未登録IDは連携待ちとして出社打刻を受け付けます。名簿との一対一照合が確定した後に、元の打刻日時を保って履歴を引き継ぎます。[設計](docs/organization-sync-and-delivery.md) · [認証・紐付け](backend/src/main/java/jp/example/attendance/identity/ExternalIdentityRegistry.java) · [同期](backend/src/main/java/jp/example/attendance/organization/OrganizationSyncService.java)
2. **部署階層に基づく閲覧範囲** — 手動割当と同期由来の割当を分け、親部署から子孫部署までをサーバー側で判定します。[設計](docs/data-model.md) · [範囲判定](backend/src/main/java/jp/example/attendance/team/OrganizationRepository.java) · [同期テスト](backend/src/test/java/jp/example/attendance/OrganizationSyncApiIT.java)
3. **模擬ZAC送信の保留・再送制御** — 社員コード未確定の打刻を送信対象から外し、成功済み・既打刻・再試行・結果不確定を別状態で管理します。[設計](docs/organization-sync-and-delivery.md) · [送信処理](backend/src/main/java/jp/example/attendance/zacbatch/ZacAttendanceBatchService.java) · [送信テスト](backend/src/test/java/jp/example/attendance/ZacAttendanceBatchApiIT.java)

## 主な機能

- 本人の出社QR打刻、当日状態、月別履歴。QRを開いて本人確認した後に自動打刻
- 管理者によるイベントシリーズ・開催回・イベントQRの管理
- イベント出席の閲覧と、開催回・シリーズ単位の出欠CSV
- 部署担当範囲に基づく出勤状況と入館照合
- 管理者権限、イベント担当者権限、閲覧割当と権限監査
- QR印刷デザイン、背景画像の登録・選択、PNG出力
- 架空組織の同期と、ローカル模擬ZACへの打刻送信

## PCデモ

必要なものはNode.js 22.12以上、npm、Java 21、Maven、Docker Desktop、Microsoft Edgeです。デモは架空データと新しい使い捨てPostgreSQL、loopback限定の模擬ZACを使います。既存DBや外部サービスには接続しません。

リポジトリのルートで実行します。

~~~powershell
mvn -f backend/pom.xml -DskipTests package
npm --prefix frontend ci
npm --prefix frontend run build
npm --prefix frontend run demo:pc
~~~

EdgeでQRのリンク先を開くPC専用シナリオが一連の操作を実行します。

1. 架空の新入社員として、名簿同期前に出社QRから打刻し、本人履歴を確認
2. 模擬バッチを同期前に実行し、社員コード未確定の打刻が保留されることを確認
3. 架空の月初名簿を同期し、同じ本人履歴へ打刻が引き継がれることを確認
4. 過去分と当日分を一要求で模擬ZACへ送信し、再実行では再送されないことを確認

PCデモはスマートフォンのカメラを使いません。Playwrightには幅320〜390pxの狭幅画面テストがあります。実機カメラでの確認は自動テスト・今回のPCデモとは別の検証です。

## 設計資料

[docs/README.md](docs/README.md) から、要件・権限、構成、データモデル、API、画面フロー、組織同期と送信、起動・検証へ進めます。資料中のコード・テストリンクは、このリポジトリ内の根拠を指します。

## 架空の組織データ

同期デモには、本部長・部長・課長・主任・一般社員を表す架空コードを使います。自動閲覧範囲を付けるのは本部長・部長・課長です。主任・一般社員には役職による自動付与を行いません。

部署階層は「全社 → 営業本部／技術本部 → 部 → 課」です。手動閲覧割当・管理者権限・イベント担当者権限は役職とは独立しています。

## テスト

2026-12-13の空DBからの再検証では、Java単体23件、PostgreSQL統合105件、Playwright 44件が合格しました。通常のPlaywrightではPCデモ専用シナリオ1件をスキップし、個別のPCデモ実行で1件合格しました。SpotlessはJava 103ファイル、フロントエンドの整形・型チェック・ビルドも合格しています。

Docker Desktopのローカルエンジンを起動し、次を実行します。詳細な前提と結果は[起動・検証手順](docs/run-and-validation.md)を参照してください。

~~~powershell
mvn -f backend/pom.xml -DskipTests clean package
pwsh backend/scripts/test-postgres.ps1
npm --prefix frontend ci
npm --prefix frontend run format:check
npm --prefix frontend run typecheck
npm --prefix frontend run build
npm --prefix frontend run test:e2e
~~~

この公開用コピーは空のデータベースから初期化してください。以前の公開候補でV3・V101・V102を適用したDBでは、整理後のマイグレーションチェックサムと一致しない可能性があります。そのDBを流用せず、新しい使い捨てDBを使ってください。Flyway repairは行わないでください。
