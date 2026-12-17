# 出社ノート ｜ QR打刻と社員名簿の同期

**社員名簿に載るのが来月でも、入社初日から出社を記録できます。** 新入社員のQR打刻を本人の履歴に保存し、月初の名簿同期で社員コードが確定したら、保留していた打刻を元の日時でまとめて模擬送信します。

**[ブラウザーで試す](https://attendance-sync-portfolio-demo.onrender.com/demo/start)**　·　[PCデモ](#pcデモ)　·　[設計資料](docs/README.md)　·　[テスト](#テスト)

Java 21 / Spring Boot / PostgreSQL / React / TypeScript

## まず試す操作（起動後、約2分）

登録やカメラは不要です。サービスの休止後は、最初の画面が開くまでに1分以上かかる場合があります。デモは架空データ専用で、実際のEntra ID・ZACには接続しません。

1. **新入社員として打刻する**　「新入社員として出社を記録」→「月別履歴を見る」と進み、時刻を確認します。
2. **同期前の保留を確認する**　「管理者に切り替えて同期へ」→「前日分の架空打刻を用意」→「模擬送信を1回実行」。前日と当日の**保留が2件、送信試行が0件**になります。
3. **同期して送る**　「架空の月初名簿を同期」後に模擬送信すると**2件受理**。もう一度実行すると**追加送信は0件**です。「新入社員に切り替えて履歴を見る」で最初の時刻と比べてください。

[![ブラウザーデモの入口。新入社員の打刻と、担当部署・イベント・管理者の体験を選択](docs/images/demo-entry.png)](https://attendance-sync-portfolio-demo.onrender.com/demo/start)

<details>
<summary>スマートフォンで開く・デモを最初からやり直す</summary>

[![出社ノートの体験開始ページを開くQRコード](frontend/public/demo-start.png)](https://attendance-sync-portfolio-demo.onrender.com/demo/start)

このQRは入口の固定リンクです。開くだけで打刻や発行は行いません。スマートフォンはそのブラウザー専用のデータで始まります。

同じブラウザーではタブ間で社員選択を共有し、初回から最長24時間続きから開けます。画面下部の「デモ領域について」→「体験を終了して初期状態に戻す」で確認後、この領域の記録が削除され、発行済みQRが失効します。タブを閉じても即時には削除されません。

[役割別の操作と送信結果の見方](docs/screens-and-flows.md) · [データの分離と回収](docs/data-model.md#ブラウザーごとのデータ分離)

</details>

## 設計の見どころ

| 課題 | 採用した方法 | 実装と検証 |
| --- | --- | --- |
| 名簿同期前の打刻を誰の履歴に残すか | 外部IDで本人の履歴を分けます。完全な名簿との一対一の照合が成立したときに履歴を引き継ぎます。 | [設計](docs/organization-sync-and-delivery.md#本人の識別と履歴の紐付け) · [本人識別](backend/src/main/java/jp/example/attendance/identity/ExternalIdentityRegistry.java) · [同期](backend/src/main/java/jp/example/attendance/organization/OrganizationSyncService.java) · [統合テスト](backend/src/test/java/jp/example/attendance/PendingIdentityApiIT.java) |
| 異動や兼務があっても閲覧範囲を守れるか | 同期による割当と手動割当を区別し、サーバーで子孫部署まで解決します。出勤管理と入館照合で判定を共用します。 | [権限表](docs/system-overview.md#利用者と権限) · [範囲判定](backend/src/main/java/jp/example/attendance/team/OrganizationRepository.java) · [同期テスト](backend/src/test/java/jp/example/attendance/OrganizationSyncApiIT.java) |
| 送信の失敗や重複をどう扱うか | 社員コードが未確定の間は試行回数を消費しません。既打刻、再試行できる失敗、結果不明を分け、結果不明の行は自動再送を止めます。 | [状態と再送条件](docs/organization-sync-and-delivery.md#保存状態) · [送信処理](backend/src/main/java/jp/example/attendance/zacbatch/ZacAttendanceBatchService.java) · [送信テスト](backend/src/test/java/jp/example/attendance/ZacAttendanceBatchApiIT.java) |

## 主な機能

- 本人の出社QR打刻、当日状態、月別履歴。QRを開いて本人確認した後に自動打刻
- 管理者によるイベントシリーズ・開催回・イベントQRの管理
- イベント出席の閲覧と、開催回・シリーズ単位の出欠CSV
- 部署担当範囲に基づく出勤状況と入館照合
- 管理者権限、イベント担当者権限、閲覧割当と権限監査
- QR印刷デザイン、背景画像の登録・選択・解除・削除、PNG出力
- 架空組織の同期と模擬ZACへの打刻送信。ブラウザー版はアプリ内の模擬処理、PC版はローカルの模擬HTTPサーバーを使用

## PCデモ

公開リンクを使わず、ローカルで自動実行する手順です。WindowsでNode.js 22.12以上、npm、Java 21、Maven、Docker Desktop、Microsoft Edgeを用意します。デモは架空データと新しい使い捨てPostgreSQL、loopback限定の模擬ZACを使います。既存DBや外部サービスには接続しません。

リポジトリのルートで実行します。

~~~powershell
mvn -f backend/pom.xml -DskipTests clean package
npm --prefix frontend ci
npm --prefix frontend run build
npm --prefix frontend run demo:pc
~~~

PlaywrightがEdgeでQRのリンク先を開きます。進み具合と結果は端末に表示されます。完了するとプレビュー、模擬ZAC、使い捨てDBが自動で停止します。

1. 架空の新入社員として、名簿同期前に出社QRから打刻し、本人履歴を確認
2. 模擬バッチを同期前に実行し、社員コード未確定の打刻が保留されることを確認
3. 架空の月初名簿を同期し、同じ本人履歴へ打刻が引き継がれることを確認
4. 過去分と当日分を一要求で模擬ZACへ送信し、再実行では再送されないことを確認

自分のペースで操作する場合は[PCの画面と端末を使う手順](docs/run-and-validation.md#pcで画面と端末を自分で操作する場合)を参照してください。PCデモはスマートフォンのカメラを使いません。Playwrightには幅320〜390pxの狭幅画面テストがあります。実機カメラでの確認は自動テスト・今回のPCデモとは別の検証です。

## 設計資料

[docs/README.md](docs/README.md) から、要件・権限、構成、データモデル、API、画面フロー、組織同期と送信、起動・検証へ進めます。資料中のコード・テストリンクは、このリポジトリ内の根拠を指します。

## 架空の組織データ

同期デモには、本部長・部長・課長・主任・一般社員を表す架空コードを使います。自動閲覧範囲を付けるのは本部長・部長・課長です。主任・一般社員には役職による自動付与を行いません。

部署階層は「全社 → 営業本部／技術本部 → 部 → 課」です。手動閲覧割当・管理者権限・イベント担当者権限は役職とは独立しています。

## テスト

Java単体、PostgreSQL統合、画面操作の自動テストがあります。PCデモとブラウザーデモはそれぞれ専用の手順で検証します。[検証結果と実行環境](docs/run-and-validation.md#実行結果の読み方)に件数と検証範囲をまとめています。

Docker Desktopのローカルエンジンを起動し、PowerShell 7.2以上で順番に実行します。詳細な前提と結果は[起動・検証手順](docs/run-and-validation.md)を参照してください。

~~~powershell
mvn -f backend/pom.xml -DskipTests clean package
pwsh backend/scripts/test-postgres.ps1
npm --prefix frontend ci
npm --prefix frontend run format:check
npm --prefix frontend run typecheck
npm --prefix frontend run build
npm --prefix frontend run test:e2e
pwsh backend/scripts/test-public-demo.ps1
npm --prefix frontend run demo:pc
~~~

各検証スクリプトは空の使い捨てDBを用意します。過去の開発用DBでは初期データのマイグレーションが異なる場合があります。新しいDBを使用し、既存DBのFlyway履歴は変更しないでください。
