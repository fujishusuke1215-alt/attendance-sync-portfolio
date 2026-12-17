# 出社ノート — QR打刻と社員名簿の同期

月の途中で入社した人が、次の名簿更新まで出社打刻できない問題を扱った勤怠管理デモです。新入社員は初日からQRで打刻でき、名簿との照合が済むと、それまでの記録を元の日時でまとめて模擬送信できます。

**Java 21 · Spring Boot · PostgreSQL · React · TypeScript**　架空データで動作し、実際のEntra ID・ZACには接続しません。

[ブラウザーで試す](https://attendance-sync-portfolio-demo.onrender.com/demo/start)　／　[PCデモ](#pcデモ)　／　[設計資料](docs/README.md)　／　[テスト](#テスト)

## 最初に試すこと

公開デモは登録不要です。以下は、ブラウザーデモ用の構成でローカル検証した手順です。リンク先の公開版とは画面やサンプルが異なる場合があります。初回は専用のデータ領域を準備するため、画面が開くまで少しお待ちください。

1. **打刻する**　「新入社員として出社を記録」から「月別履歴を見る」へ進み、最初の打刻時刻を確認します。
2. **送信を保留する**　「社員選択に戻る」→「管理者として開く」→「組織同期・模擬送信」で「前日分の架空打刻を用意」を押します。「模擬送信を1回実行」で、社員コード未確定の2件が保留され、送信試行は0件です。
3. **名簿と結び付ける**　「架空の月初名簿を同期」後に送信すると、元の日時のまま2件をまとめて受理します。再実行で追加送信は0件です。新入社員に戻り、履歴の時刻を比べられます。月初の前日分は前月にあります。

[![出社ノートの体験開始ページを開くQRコード](frontend/public/demo-start.png)](https://attendance-sync-portfolio-demo.onrender.com/demo/start)

このQRは上の公開デモと同じ固定リンクです。開いただけで打刻やQR発行は行いません。スマートフォンではそのブラウザー専用のデータで始まります。同じブラウザーのタブは選択社員を共有します。

初回から最長24時間、同じブラウザーで続きから開けます。終了するには画面下部の「デモ領域について」で初期化を選びます。確認後にこの領域の記録が削除され、旧QRが失効します。タブを閉じても即時には削除されません。[役割別の操作](docs/screens-and-flows.md) · [領域の分離と回収](docs/data-model.md#ブラウザーごとのデータ分離)

## 設計の見どころ

| 課題 | 採用した方法 | 実装と検証 |
| --- | --- | --- |
| 名簿同期前の打刻を誰の履歴に残すか | 外部IDで本人の履歴を分けます。完全な名簿との一対一の照合が成立したときに履歴を引き継ぎます。 | [本人識別](backend/src/main/java/jp/example/attendance/identity/ExternalIdentityRegistry.java) · [同期](backend/src/main/java/jp/example/attendance/organization/OrganizationSyncService.java) · [統合テスト](backend/src/test/java/jp/example/attendance/PendingIdentityApiIT.java) |
| 異動や兼務があっても閲覧範囲を守れるか | 同期による割当と手動割当を区別し、サーバーで子孫部署まで解決します。出勤管理と入館照合で判定を共用します。 | [範囲判定](backend/src/main/java/jp/example/attendance/team/OrganizationRepository.java) · [同期テスト](backend/src/test/java/jp/example/attendance/OrganizationSyncApiIT.java) |
| 送信の失敗や重複をどう扱うか | 社員コードが未確定の間は試行回数を消費しません。既打刻、再試行できる失敗、結果不明を分け、結果不明の行は自動再送を止めます。 | [送信処理](backend/src/main/java/jp/example/attendance/zacbatch/ZacAttendanceBatchService.java) · [送信テスト](backend/src/test/java/jp/example/attendance/ZacAttendanceBatchApiIT.java) |

## 主な機能

- 本人の出社QR打刻、当日状態、月別履歴。QRを開いて本人確認した後に自動打刻
- 管理者によるイベントシリーズ・開催回・イベントQRの管理
- イベント出席の閲覧と、開催回・シリーズ単位の出欠CSV
- 部署担当範囲に基づく出勤状況と入館照合
- 管理者権限、イベント担当者権限、閲覧割当と権限監査
- QR印刷デザイン、背景画像の登録・選択・解除・削除、PNG出力
- 架空組織の同期と、ローカル模擬ZACへの打刻送信

## PCデモ

公開リンクを使わず、ローカルで自動実行する手順です。必要なものはNode.js 22.12以上、npm、Java 21、Maven、Docker Desktop、Microsoft Edgeです。デモは架空データと新しい使い捨てPostgreSQL、loopback限定の模擬ZACを使います。既存DBや外部サービスには接続しません。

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
