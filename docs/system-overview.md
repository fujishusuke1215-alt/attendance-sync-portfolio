# 要件・利用者・アーキテクチャ

## 解決する業務課題

社員の情報が月初同期まで届かなくても、本人が入社初日に出社打刻できることを示すサンプルです。同期待ちの打刻をTouchman側に保持し、完全な架空名簿との照合が確定した後、正式社員の履歴として残して模擬送信します。勤怠の正本を外部システムに置く実運用連携は、このリポジトリの範囲外です。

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
| 有効な社員 | 自分のみ | 部署範囲がある場合のみ、その社員範囲 | QR出席は有効な社員。閲覧・CSVはイベント担当者割当が必要 | なし |
| ZAC連携待ち | 自分の出社打刻・出社履歴のみ | 不可。名簿・照合対象に含めない | 不可 | 不可 |
| マネージャー相当 | 自分のみ | 手動または同期由来の範囲と子孫部署 | イベント担当者を兼ねる場合は全社の出席・CSVも可能 | 管理者割当がない限り不可 |
| イベント担当者 | 自分のみ | 部署範囲が別途ある場合のみ | 全社の出席者閲覧・個別CSV・シリーズ全日程CSV | イベント作成・QR管理は不可 |
| 有効な管理者 | 自分のみ | 部署閲覧範囲がある場合のみ | イベント担当者割当がある場合のみ | 権限、組織同期、イベント、QR、印刷、入館CSV取込 |

出社打刻だけを使う連携待ち利用者は、イベント担当者・管理者・他社員の閲覧権限を持ちません。無効社員の外部IDは無効状態を保持し、QR受付を拒否します。管理者であるだけで全社員の出勤・入館・イベント閲覧権限が付くことはありません。

## アーキテクチャ

~~~mermaid
flowchart LR
  browser["React + TypeScript<br/>本人・管理画面"] --> gateway["Node開発プレビュー<br/>疑似ログイン・画面配信・API中継"]
  gateway -->|"Bearer認証"| api["Spring Boot REST<br/>Controller → Service → Repository"]
  api --> db[("PostgreSQL<br/>Flyway schema / development seeds")]
  api --> sync["架空の完全組織スナップショット"]
  sync --> adapter["FictionalZacOrganizationSnapshotAdapter"]
  batch["ZacAttendanceBatchService.runOnce"] --> mock["127.0.0.1限定の模擬ZAC"]
  batch --> db
~~~

開発プレビューはデモ用アカウント選択とQRのログイン前後の受け渡しを担当します。Spring SecurityのAPI認証は各要求のBearerトークンを検証するステートレス方式です。実Entra IDの認証・トークン検証はありません。開発用Spring Bootはloopbackにbindし、LANプレビューは管理APIを中継しません。

| 判断・処理 | 主な担当 | 根拠 |
|---|---|---|
| 疑似ログインでの利用者選択、QR情報保持 | frontend/preview、App、useQrCheckIn | [gateway.mjs](../frontend/preview/gateway.mjs)、[App.tsx](../frontend/src/App.tsx)、[useQrCheckIn.ts](../frontend/src/checkin/useQrCheckIn.ts) |
| 外部IDと社員IDの確定 | IdentityProvider、ExternalIdentityRegistry | [ExternalIdentityRegistry.java](../backend/src/main/java/jp/example/attendance/identity/ExternalIdentityRegistry.java) |
| 管理者・イベント担当者・部署範囲の認可 | 各Service、AdministratorAccess、Repository | [AdministratorAccess.java](../backend/src/main/java/jp/example/attendance/identity/AdministratorAccess.java) |
| JST日付と開催状態 | AttendanceDates、CheckInService、EventStatus | [AttendanceDates.java](../backend/src/main/java/jp/example/attendance/web/AttendanceDates.java)、[EventStatus.java](../backend/src/main/java/jp/example/attendance/event/EventStatus.java) |
| DB更新と競合制御 | Transactional Service、PostgreSQL制約・lock | 各機能のRepositoryとFlyway migration |
| バッチ結果・再試行状態 | ZacAttendanceBatchService、Repository | [ZacAttendanceBatchService.java](../backend/src/main/java/jp/example/attendance/zacbatch/ZacAttendanceBatchService.java) |

「ZAC応答」や「Entra相当認証」はすべてローカルの架空実装を指します。実サービスの接続先、認証情報、実データは含めません。
