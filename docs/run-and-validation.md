# 起動・検証手順

この手順は公開用コピーのREADMEから始めます。既存DBを流用せず、DBが必要な検証はスクリプトが作る使い捨てPostgreSQLだけを使ってください。Flyway repairや実Entra ID・実ZACへの接続は不要です。

## 必要なツール

- Java 21、Maven
- Node.js 22.12以上、npm
- Docker DesktopとPostgreSQL 17.12のDockerイメージ
- PCデモ用Microsoft Edge
- PostgreSQLテストスクリプト実行用PowerShell 7.2以上

## PCデモ

リポジトリルートで実行します。

~~~powershell
mvn -f backend/pom.xml -DskipTests package
npm --prefix frontend ci
npm --prefix frontend run build
npm --prefix frontend run demo:pc
~~~

demo:pcは新しい使い捨てDB、Spring Boot、開発プレビュー、loopback模擬ZACを起動してPC専用Playwrightシナリオを実行し、終了時に一時環境を停止します。依存ツールの取得にネットワーク接続が必要な場合がありますが、アプリは実Entra ID・実ZACへ接続しません。

模擬送信は、このリポジトリ専用の`attendance-sync-demo/v1`架空契約を使います。要求は`employeeCode`、`checkedAtJst`、`entryKind`を持つ`entries`配列、応答は行ごとの`accepted`、`already_present`、`rejected`です。実サービスのAPI形式との互換性はありません。

期待結果:

1. QRを先に開き、架空の新入社員を選んで出社打刻する。
2. 本人の月別履歴に最初の日時が出る。
3. 同期前のバッチは社員コード未確定の記録を保留し、試行回数を増やさない。
4. 架空組織を同期すると本人履歴が維持され、社員コードが確定する。
5. 過去分と当日分が模擬ZACの1要求に含まれる。
6. もう一度実行しても成功済み行は再送されない。

## Java・PostgreSQL統合テスト

~~~powershell
mvn -f backend/pom.xml -DskipTests clean package
pwsh backend/scripts/test-postgres.ps1
~~~

test-postgres.ps1は新しいランダム名・パスワードのPostgreSQLコンテナを起動し、loopbackだけに公開します。空DBへFlyway migrationとdev seedを適用し、Java単体・統合テスト終了後に使い捨てコンテナを停止します。別の開発DBへ接続しません。

## フロントエンド・Playwright

~~~powershell
npm --prefix frontend ci
npm --prefix frontend run format:check
npm --prefix frontend run typecheck
npm --prefix frontend run build
npm --prefix frontend run test:e2e
~~~

通常のtest:e2eは出社QR、連携待ち、イベント、範囲、管理権限、入館照合等を実行し、PC専用ZAC送信デモはスキップします。PC専用の1件はdemo:pcで個別に実行します。狭幅テストはブラウザーのviewportを320px、360px、390px等に設定します。物理スマートフォン・標準カメラの確認とは区別してください。

## 実行結果の読み方

2026-12-13に架空データ・空の使い捨てPostgreSQL・loopback模擬サーバーで再実行しました。Java単体23件、PostgreSQL統合105件、Playwright 44件が合格し、通常PlaywrightのPCデモ専用1件はスキップしました。PC専用デモは1件合格しました。Spotless 103 Javaファイル、Prettier、TypeScript型チェック、Viteビルドも合格しました。

PCデモでは同期前に2件が社員コード未確定として待機し、送信0件・試行0回でした。同期後は過去分と当日分を新しい架空契約の1要求で送り、再実行では追加の送信行・試行がありませんでした。模擬サーバー、プレビュー、使い捨てDBは各手順の終了時に停止しました。

## 現在未実装の外部運用

- 実Entra IDのOIDC/OAuth認証、実テナント検証
- 実ZACへの接続と本番応答形式の適合確認
- 朝10時の定期起動、Slack通知、運用者向け再処理
- 実組織名簿を使った月次運用、実カードシステムからの入館CSV連携
- 公開環境への配置、実プリンター・印刷物での読取確認

このサンプルはローカルの架空データ検証用で、本番システムとしての運用準備は完了していません。
