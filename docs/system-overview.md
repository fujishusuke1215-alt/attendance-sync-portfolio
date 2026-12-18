# 要件・利用者・アーキテクチャ

## 解決する業務課題

社員が毎朝、打刻のために基幹システム「ZAC」を開く手間を減らします。出社ノートでは、職場のQRコードを読み取って本人確認を済ませると、その日の出社時刻が記録されます。会社の正式な勤怠記録を管理するのはZACです。

出社ノートは月初にZACから社員と部署の情報を取り込む想定です。入社直後でまだ名簿に載っていない人の打刻は、会社のアカウントに対応する本人の履歴に残します。次の名簿で社員番号が分かったら、入社初日の打刻もそのまま送れます。

社内イベントでは、このQR受付の仕組みを使って開催日ごとの出席を記録します。出席と出社の記録は別々に管理し、イベントへの参加はZACに送りません。

このリポジトリでは、会社のアカウント、社員名簿、送信先をすべて架空のデータで再現しています。外部のサービスへの接続や定期実行は含みません。

## スコープと完了条件

| 領域 | 実装内容 | 完了を確認する代表テスト |
|---|---|---|
| 本人の出社 | QR自動打刻、当日状態、月別履歴。再送で初回時刻を維持 | CheckInApiIT、attendance-qr.spec.ts |
| 社員・組織 | 完全スナップショット同期、異動・兼務・無効化、手動・自動範囲の分離 | OrganizationSyncApiIT、organization-sync.spec.ts |
| 出欠管理 | 担当社員の出勤・入館照合、イベント出席の閲覧、個別・全日程CSV | TeamAttendanceApiIT、EventAttendanceViewIT、AccessLogApiIT |
| 管理 | 権限・監査、イベント・開催回・QR、印刷デザイン・背景 | PermissionApiIT、EventApiIT、EventQrApiIT、QrPrintApiIT |
| 送信デモ | 社員コード未確定分の保留、一括送信、部分結果・再試行・結果不確定 | ZacAttendanceBatchApiIT、zac-batch-demo.spec.ts |

テスト一覧と再実行方法は[起動・検証手順](run-and-validation.md)を参照してください。

## 利用者と権限

権限は画面の表示だけでなくAPI・業務サービスで検査します。管理者権限、イベント担当者権限、部署閲覧範囲は別の割当です。

| 利用者 | 本人の出社打刻・履歴 | 出勤管理・入館照合 | イベント出席・CSV | 管理操作 |
|---|---|---|---|---|
| 有効な社員 | 自分のみ | 閲覧を許可された部署の社員のみ | QR出席は有効な社員。閲覧・CSVはイベント担当者割当が必要 | なし |
| ZAC連携待ち | 自分の出社打刻・出社履歴のみ | 不可。名簿・照合対象に含めない | 不可 | 不可 |
| マネージャー | 自分のみ | 管理者が選んだ部署、役職で決まる部署とその下の組織 | イベント担当者を兼ねる場合は全社の出席・CSVも可能 | 管理者割当がない限り不可 |
| イベント担当者 | 自分のみ | 部署範囲が別途ある場合のみ | 全社の出席者閲覧・個別CSV・シリーズ全日程CSV | イベント作成・QR管理は不可 |
| 有効な管理者 | 自分のみ | 部署閲覧範囲がある場合のみ | イベント担当者割当がある場合のみ | 権限、名簿の取り込み、打刻の送信（ブラウザー版）、イベントの作成、QR、印刷、入館CSVの取り込み |

デモでは本部長・部長・課長に、所属部署とその配下の社員を閲覧する権限を自動で付与します。主任・一般社員には役職による自動付与はありません。管理者が個別に指定した部署は、役職に基づく範囲とは別に管理します。

名簿との照合を待つ利用者は、イベント担当者・管理者・他社員の閲覧権限を持ちません。無効社員の外部IDは無効状態を保持し、QR受付を拒否します。管理者であるだけで全社員の出勤・入館・イベント閲覧権限が付くことはありません。

## アーキテクチャ

公開デモ用の構成では Spring Boot が React の静的ファイルを配信します。PCとLANでの開発時には Node.js を経由します。[起動・検証手順](run-and-validation.md#実行結果の読み方)で、PCと公開デモそれぞれの検証結果を確認できます。

~~~mermaid
flowchart TB
  browser["React・TypeScript"] -->|"PC・本人用LAN"| gateway["開発プレビュー<br/>疑似ログイン・LAN制限"]
  browser -->|"ブラウザーデモ"| session["Spring Boot<br/>Cookie・社員選択"]
  gateway -->|"Bearer"| api["Spring Boot API<br/>本人確認・認可・業務処理"]
  session -->|"領域と選択社員を照合"| api
  session --> control[("共通領域<br/>Cookieハッシュと領域の対応")]
  sync["架空の完全名簿"] -->|"入力変換"| api
  api -->|"公開デモの管理者"| batch
  cli["PCの実行コマンド"] -->|"1回起動"| batch["模擬送信"]
  batch --> mock["ローカルの模擬ZAC"]
  api -->|"ブラウザーデモ"| workspace["利用者別のスキーマ選択"]
  batch -->|"ブラウザーデモ"| workspace
  workspace --> db[("PostgreSQL<br/>業務テーブル")]
  api -->|"PC・LAN"| db
  batch -->|"PC"| db
~~~

開発時はPCのプレビューが社員選択とQRの受け渡しを担当し、ループバックで待ち受けるJava APIに要求を中継します。ブラウザーデモは同じサーバーから画面とAPIを提供します。本人用LANでは、管理APIを中継しません。

両環境のSpring Securityはリクエストごとに本人を確認します。[開発用](../backend/src/main/java/jp/example/attendance/demo/DemoIdentityProvider.java) は設定済みの疑似認証用トークン、[ブラウザー用](../backend/src/main/java/jp/example/attendance/demo/PublicDemoIdentityProvider.java) は署名・領域・選択社員の一致を検証します。デモ固有の社員対応は [DemoAccountDirectory](../backend/src/main/java/jp/example/attendance/demo/DemoAccountDirectory.java) に置き、共通の本人確認処理はデモのCookieや社員一覧に依存しません。[同じ社員と打刻可否を確認するテスト](../backend/src/test/java/jp/example/attendance/demo/DemoIdentityProviderTest.java)

| 判断・処理 | 主な担当 | 根拠 |
|---|---|---|
| 疑似ログインでの利用者選択、QR情報保持 | frontend/preview、App、useQrCheckIn | [gateway.mjs](../frontend/preview/gateway.mjs)、[App.tsx](../frontend/src/App.tsx)、[useQrCheckIn.ts](../frontend/src/checkin/useQrCheckIn.ts) |
| 外部IDと社員IDの確定 | IdentityProvider、ExternalIdentityRegistry | [ExternalIdentityRegistry.java](../backend/src/main/java/jp/example/attendance/identity/ExternalIdentityRegistry.java) |
| 管理者・イベント担当者・部署範囲の認可 | 各Service、AdministratorAccess、Repository | [AdministratorAccess.java](../backend/src/main/java/jp/example/attendance/identity/AdministratorAccess.java) |
| JST日付と開催状態 | AttendanceDates、CheckInService、EventStatus | [AttendanceDates.java](../backend/src/main/java/jp/example/attendance/web/AttendanceDates.java)、[EventStatus.java](../backend/src/main/java/jp/example/attendance/event/EventStatus.java) |
| DB更新と競合制御 | Transactional Service、PostgreSQL制約・lock | 各機能のRepositoryとFlyway migration |
| バッチ結果・再試行状態 | ZacAttendanceBatchService、Repository | [ZacAttendanceBatchService.java](../backend/src/main/java/jp/example/attendance/zacbatch/ZacAttendanceBatchService.java) |

PCデモの送信は [プレビュー](../frontend/preview/run.mjs) から [Javaの単発起動](../backend/src/main/java/jp/example/attendance/AttendanceApplication.java) を使い、ブラウザーデモは [管理者用API](../backend/src/main/java/jp/example/attendance/zacbatch/PublicDemoBatchController.java) から同じ処理を呼びます。

「ZAC応答」や「Entra相当認証」はデモ環境内で完結する架空実装を指します。実サービスの接続先、認証情報、実データは含めません。

## 利用者ごとの公開ブラウザーデモ領域

READMEの固定URLと静的QRは `/demo/start` を開きます。この入口のGETでは打刻QRを発行しません。利用者が「新入社員として出社を記録」を押した時だけ、現在の公開デモ領域用の出社QRを取得または初回発行し、通常の本人確認・QR検証・打刻処理へ進みます。通常の管理画面から行う初回発行は別の明示操作です。

公開デモはランダムなHttpOnly Cookieを発行し、公開側の`demo_workspace_sessions`にはCookieのSHA-256ハッシュとschema名を保存します。各CookieはFlywayで初期化した専用schemaに割り当てられます。HTTP APIはCookieから現在のschemaを解決し、社員選択はそのデモ領域内だけで共有します。利用者の別ブラウザー・別コンテキストには別Cookieと別schemaが割り当てられます。実アカウント登録はありません。

開発用の本人向けLANプレビューは、本人の状態・履歴・出社とイベントのQR受付だけを中継します。選択した架空社員に管理者や閲覧権限があっても、部署・イベントの閲覧と管理APIは中継しません。PCの管理用プレビューと公開デモは、それぞれの認可を使います。

V103〜V107の架空イベント・比較記録・印刷背景・サンプル版情報は公開デモ専用です。[初回の準備と既存データの保持](data-model.md#ブラウザーごとのデータ分離)で扱いを説明しています。比較用の出社記録は模擬送信処理済みとして登録し、新入社員の保留・試行件数に混ざらないようにしています。イベントQRの初期乱数は領域ごとに生成します。架空の新入社員には、訪問者が自ら打刻するまで記録を作りません。

同じブラウザーで社員を切り替えるとCookieが指すデモ領域の選択社員が変わります。BroadcastChannelとstorageイベントを同じ変更IDで重複排除し、社員の変更時は他タブの古い画面を破棄し、セッションを再確認します。出社の受付確定は別の通知とし、表示中の当日状態・履歴だけを再取得します。画面内の未保存の編集を受領通知で破棄しないためです。再訪時は「前回の続き」または「初期状態から始める」を選びます。準備時間は入口の「デモ領域について」で確認できます。

「初期状態から始める」は確認後にこのブラウザーの領域とCookieを失効させます。新しい領域のQRは独立した乱数を使います。ブラウザーの利用期限とDBの回収時期は別々です。[スキーマの分離・回収、旧QRの扱い](data-model.md#ブラウザーごとのデータ分離)を参照してください。旧版の領域はそのまま続けるか、新しいサンプルで初期化するかを選べます。

実装は [DemoWorkspaceFilter](../backend/src/main/java/jp/example/attendance/demo/DemoWorkspaceFilter.java)、[DemoWorkspaceSessions](../backend/src/main/java/jp/example/attendance/demo/DemoWorkspaceSessions.java)、[WorkspaceSchemaDataSource](../backend/src/main/java/jp/example/attendance/demo/WorkspaceSchemaDataSource.java)、[公開デモ比較データ](../backend/src/main/resources/db/public-demo/V104__seed_browser_demo_comparison_data.sql)、[公開デモ印刷背景](../backend/src/main/resources/db/public-demo/V105__seed_original_public_demo_background.sql)、[WorkspaceSchemaDataSourceIT](../backend/src/test/java/jp/example/attendance/demo/WorkspaceSchemaDataSourceIT.java)、[ブラウザー分離のテスト](../frontend/e2e/public-demo/session.spec.ts) で確認できます。
