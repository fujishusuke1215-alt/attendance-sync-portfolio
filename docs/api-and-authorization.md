# API・認可

ここでは、出社用のQRコードで打刻する社員、イベントの出欠を確認する担当者、名簿や権限を管理する人が、それぞれどのAPIを使えるかを説明します。画面上の操作から探す場合は[出社ノートの使い方](screens-and-flows.md)を参照してください。

API一覧は Spring Boot のコントローラーと統合テストに基づきます。エラー時は JSON Problem Details の `code` で画面に表示する内容を決めます。

## 共通認証と権限

PC開発プレビューでは Node.js が選択中の架空社員の認証情報をAPIへ渡します。ブラウザーデモでは [DemoWorkspaceFilter](../backend/src/main/java/jp/example/attendance/demo/DemoWorkspaceFilter.java) がCookieに対応するデモ領域と、選択中の社員を確認します。どちらもサーバーがリクエストごとに権限を確認し、実際の社員アカウントは使いません。

| 判定 | 利用可能な範囲 |
|---|---|
| 有効な本人ID / ZAC連携待ち | 自分の出社打刻・当日の状態・月別履歴。連携待ちはイベント受付不可 |
| 部署閲覧割当 | 担当社員の出勤状況・入館照合。親部署から子孫部署を含む |
| イベント担当者割当 | 全社イベント出席閲覧とCSV |
| 有効な管理者割当 | 管理者API。部署・イベントの閲覧権限は別途必要 |

未認証は401 authentication_required、認証済みの権限不足は403 access_deniedです。入力不備は400、存在しない対象は404、古いrevision・終了済み開催回・最後の管理者保護等は409、無効・失効QRは410になります。

## HTTP API一覧

| 機能 | Method | Path | 利用条件 |
|---|---|---|---|
| Health | GET | /health, /health/ready | 認証不要。`status` と `mode` を返す。ready は出社打刻テーブルへの読取を確認 |
| 本人プロフィール | GET | /api/v1/me | 認証済み。連携待ちの状態表示を含む |
| 出社QR打刻 | POST | /api/v1/me/check-ins | 有効な本人または連携待ち本人。自分の現在有効QR |
| 本人の今日・月履歴 | GET | /api/v1/me/check-ins/today, /api/v1/me/check-ins?month=YYYY-MM | 有効な本人または連携待ち本人、自分だけ |
| イベント本人受付 | POST | /api/v1/me/event-attendances | 有効な社員と有効な開催回QR。連携待ちは不可 |
| 出勤状況 | GET | /api/v1/team-attendance?date=YYYY-MM-DD | 部署閲覧範囲を持つ利用者。現在の担当社員だけ |
| イベント閲覧用シリーズ一覧 | GET | /api/v1/event-attendance/series | イベント担当者 |
| 開催回・日別出席 | GET | /api/v1/event-attendance/occurrences/{occurrenceId}?date=... | イベント担当者 |
| 個別・全日程CSV | GET | /api/v1/event-attendance/occurrences/{occurrenceId}/export?date=..., /api/v1/event-attendance/series/{seriesId}/export | イベント担当者 |
| 権限一覧・監査 | GET | /api/v1/admin/permissions, /api/v1/admin/permission-audit?before=... | 有効な管理者 |
| 管理者権限 | PUT / DELETE | /api/v1/admin/employees/{employeeId}/administrator | 有効な管理者 |
| イベント担当者権限 | PUT / DELETE | /api/v1/admin/employees/{employeeId}/event-organizer | 有効な管理者 |
| 手動の部署閲覧範囲 | PUT / DELETE | /api/v1/admin/employees/{employeeId}/view-grants/{departmentId} | 有効な管理者。無効部署への新規付与は不可、既存の割当は解除可 |
| 組織同期 | POST | /api/v1/admin/organization-sync | どちらのモードでも有効な管理者 |
| イベント一覧・シリーズ作成 | GET / POST | /api/v1/admin/events | 有効な管理者。通常一覧に非表示の回・シリーズは含めない |
| 既存シリーズへの開催回追加 | POST | /api/v1/admin/event-series/{seriesId}/events | 有効な管理者。非表示のシリーズは先に復元 |
| シリーズ名・開催回編集 | PUT | /api/v1/admin/event-series/{seriesId}, /api/v1/admin/event-occurrences/{occurrenceId} | 有効な管理者。状態・revisionをサーバー検査 |
| 非表示開催回・シリーズ一覧 | GET | /api/v1/admin/event-occurrences/hidden, /api/v1/admin/event-series/hidden | 有効な管理者 |
| 開催回の非表示・復元 | POST | /api/v1/admin/event-occurrences/{occurrenceId}/hide, /api/v1/admin/event-occurrences/{occurrenceId}/restore | 有効な管理者 |
| シリーズの非表示・復元 | POST | /api/v1/admin/event-series/{seriesId}/hide, /api/v1/admin/event-series/{seriesId}/restore | 有効な管理者 |
| 出社QR | GET / POST | /api/v1/admin/attendance-qr | 有効な管理者。GETは状態のみ |
| 出社QR更新・監査 | POST / GET | /api/v1/admin/attendance-qr/rotate, /api/v1/admin/attendance-qr/audit | 有効な管理者 |
| イベントQR | GET / POST | /api/v1/admin/event-occurrences/{occurrenceId}/qr | 有効な管理者。`canModify` は発行・更新の可否、`canCheckIn` は受付期間中かを示す |
| イベントQR更新・監査 | POST / GET | /api/v1/admin/event-occurrences/{occurrenceId}/qr/rotate, /api/v1/admin/event-occurrences/{occurrenceId}/qr/audit | 有効な管理者 |
| QR印刷デザイン取得・保存 | GET / PUT | /api/v1/admin/attendance-qr/print-design, /api/v1/admin/event-occurrences/{occurrenceId}/qr/print-design | 有効な管理者。終了済みの開催回では保存を拒否 |
| 背景画像一覧・登録 | GET / POST | /api/v1/admin/qr-print-backgrounds | 有効な管理者。PNG/JPEGの実体・容量・寸法を検査 |
| 背景画像取得・削除 | GET / DELETE | /api/v1/admin/qr-print-backgrounds/{id} | 有効な管理者。保存済みデザインが参照する画像は削除不可 |
| 入館CSV取込・履歴 | POST / GET | /api/v1/admin/access-log-imports | 有効な管理者 |
| 入館照合 | GET | /api/v1/access-log-reconciliation?from=...&to=... | 部署閲覧範囲。管理者でも範囲なしなら拒否 |

管理者系APIはSpring Securityで認証後、Serviceが有効な管理者割当を確認します。画面の非表示だけに認可を任せません。開発プレビューのLAN経由では管理APIを中継せず、バックエンドも127.0.0.1だけにbindします。

[ヘルスチェック](../backend/src/main/java/jp/example/attendance/web/HealthController.java) の `mode` は `public-demo` または `development` です。起動済みの `/health` は `ok`、DBを読めた `/health/ready` は `ready` を返します。個別のデモ領域はこの確認では作成しません。

## ブラウザーデモの専用操作

| 操作 | Method | Path | 条件 |
|---|---|---|---|
| デモ領域の用意と社員の確認・選択 | GET / POST | /demo/session | 架空社員を選択、または選択を解除 |
| 公開デモで新入社員QR体験を開始 | POST | /demo/experience/office-check-in | 公開デモ領域のCookieが必要。GETには発行副作用なし |
| 公開デモ領域を初期化 | POST | /demo/reset | 同一Originの要求のみ。該当Cookieのschemaを削除してCookieを失効 |
| 前日分の打刻を追加 | POST | /api/v1/admin/demo/past-check-in | 管理者。当日打刻済みかつ連携待ちの架空の新入社員が対象 |
| 架空の入館CSVを取得 | GET | /api/v1/admin/demo/access-log-csv | 管理者。比較データのない旧領域は404 |
| 直近の送信結果を取得・デモ用の送信先に打刻を送る | GET / POST | /api/v1/admin/demo/attendance-batch | 管理者。操作中のデモ領域のみ |

上表の経路は Spring Boot の `public-demo` プロファイルが提供します。PC開発プレビューの `/demo/session` は Node.js が処理し、打刻の送信にはコマンドを使います。どちらも[同じ送信処理](../backend/src/main/java/jp/example/attendance/zacbatch/ZacAttendanceBatchService.java)を使い、ZACの代わりにテスト用のプログラムが打刻を受け取ります。

ブラウザー版では書き込みのOriginを同一オリジンに限ります。業務APIでは `X-Demo-Employee` がCookieの領域で選択中の架空社員と一致することを確認し、サーバー内部で認証します。値を送るだけで社員や領域を指定することはできません。API本体の例はローカルPC中継からJavaへ渡す形式です。

「打刻を送る」を押すと、`POST` がその回の送信結果を返します。`GET` は直近の結果を `latest` に入れて返し、初回の送信前は `null` です。実行中にもう一度送信を要求すると `already_running` が返り、新しい送信は始まりません。処理の途中で管理者権限が解除された場合、すでに開始した送信は続き、次の要求で再び権限を確認します。[打刻送信の受付](../backend/src/main/java/jp/example/attendance/zacbatch/PublicDemoBatchController.java) · [入館CSV](../backend/src/main/java/jp/example/attendance/accesslog/PublicDemoAccessCsvController.java) · [認可の統合テスト](../backend/src/test/java/jp/example/attendance/AccessLogApiIT.java)

## 代表例

以下は形式を示す架空例です。QRトークンとBearer値は実値を掲載していません。

### 本人の出社打刻

~~~http
POST /api/v1/me/check-ins
Authorization: Bearer <local-preview-token>
Content-Type: application/json

{"qrToken":"<current-office-qr-token>"}
~~~

作成時は201、同日再送で既存行が返る場合は200です。

~~~json
{"date":"2026-12-13","checkedAt":"2026-12-13T00:15:00Z"}
~~~

InstantはJSON上UTC表記ですが、date、日付境界、履歴検索はAsia/Tokyoで計算します。レスポンス構造はCheckInControllerとCheckIn recordに対応します。

### イベントQR受付

~~~http
POST /api/v1/me/event-attendances
Authorization: Bearer <local-preview-token>
Content-Type: application/json

{"occurrenceId":"00000000-0000-4000-8000-000000000101","qrToken":"<current-event-qr-token>"}
~~~

初回は201、同じ開催回・社員・JST日への再送は200です。

~~~json
{"occurrenceId":"00000000-0000-4000-8000-000000000101","occurrenceName":"12月開催分","seriesName":"月例勉強会","attendanceDate":"2026-12-13","recordedAt":"2026-12-13T00:15:00Z"}
~~~

この架空例の開催回ID、名前、QRトークンはすべて説明用です。出社打刻のAPIとは別に保存します。

### 担当範囲の出勤状況

~~~http
GET /api/v1/team-attendance?date=2026-12-13
Authorization: Bearer <local-preview-token>
~~~

~~~json
{
  "date":"2026-12-13",
  "members":[{"employeeId":"00000000-0000-4000-8000-000000000001","displayName":"社員A","departments":["東日本営業課"],"status":"checked_in","checkedAt":"2026-12-13T00:15:00Z"}],
  "events":[]
}
~~~

サーバーは同じ社員が複数部署や閲覧割当に重なっても社員1人として返します。範囲外社員は応答に含めません。

### 架空の完全組織スナップショット同期

この開発APIはリクエスト本文を受け取らず、サーバーに用意した完全な架空スナップショットを使用します。

~~~http
POST /api/v1/admin/organization-sync
Authorization: Bearer <local-preview-token>
~~~

~~~json
{
  "outcome":"completed",
  "employeesProcessed":14,
  "departmentsProcessed":11,
  "employeesDeactivated":0,
  "employeesReactivated":0,
  "affiliationsAdded":1,
  "affiliationsRemoved":0,
  "automaticScopesGranted":1,
  "automaticScopesRevoked":0,
  "externalIdentitiesLinked":1,
  "duplicateCheckInsMerged":0
}
~~~

実レスポンスの数値は同期内容で変わります。応答フィールドはOrganizationSyncResultに対応します。

### 権限変更

~~~http
PUT /api/v1/admin/employees/00000000-0000-4000-8000-000000000010/event-organizer
Authorization: Bearer <local-preview-token>
~~~

~~~json
{"changed":true}
~~~

有効な管理者以外はAPIでも拒否されます。権限変更と成功監査は同一トランザクションです。

## APIエラー例

通常の業務エラーはProblem Detailsに `code` を含めます。デモ領域のフィルターは `status` と `code` の簡易応答を返します。ファイル取得の404には本文のないものもあります。

| 発生条件 | HTTP | 判別方法 |
| --- | --- | --- |
| 別タブで社員を切り替えた後の古いリクエスト | 401 | `authentication_required` |
| 担当部署がない人が入館照合を要求 | 403 | `access_scope_required` |
| 解釈できないOriginで公開デモに書き込み | 403 | `access_denied` |
| 入館CSVが20 MiB超、または内容が不正 | 413 / 422 | `access_log_too_large` / `invalid_access_log_csv` |
| 利用枠が満杯、または領域の準備に失敗 | 503 | `demo_capacity` / `demo_unavailable` |
| 本人確認中にDB接続を確立できない | 503 | `database_unavailable` |

[領域とOrigin](../backend/src/test/java/jp/example/attendance/demo/DemoWorkspaceFilterTest.java) · [本人確認時の例外](../backend/src/test/java/jp/example/attendance/identity/BearerAuthenticationFilterTest.java)

開催回を古い編集内容で保存した場合の例です。

~~~json
{"type":"about:blank","title":"Conflict","status":409,"detail":"Reload the latest event before editing.","code":"event_edit_conflict"}
~~~

実装例は[EventController](../backend/src/main/java/jp/example/attendance/event/EventController.java)、代表テストは[EventEditApiIT](../backend/src/test/java/jp/example/attendance/EventEditApiIT.java)です。

## CSV出力の形式

個別CSVは出席・欠席を含み、UTF-8 BOM付き・CRLFです。全日程CSVは、開催回ごと・JST対象日ごとに同じ区分を出し、JST未来日を除外します。列は「開始日、終了日、第N回、イベント名、対象日、区分、氏名、所属、受付時刻」です。出席者だけの画面一覧とは対象が異なります。対象社員は出力時点で有効な社員であり、過去時点の在籍名簿を復元する帳票ではありません。
