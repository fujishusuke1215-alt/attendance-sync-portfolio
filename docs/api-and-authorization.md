# API・認可

OpenAPIファイルはまだありません。この一覧はControllerのHTTPマッピング、Service側の認可、PostgreSQL統合テストに基づく手動資料です。APIはSpring Boot側でJSON Problem Detailsを返し、code拡張値に機械判定用エラーコードを入れます。

## 共通認証と権限

PC開発プレビューは架空アカウントを選び、API用Bearerトークンを発行します。Spring Boot APIはHTTPセッションを使わず、各要求で認証します。Entra ID・ZACの実認証はありません。

| 判定 | 利用可能な範囲 |
|---|---|
| 有効な本人ID / ZAC連携待ち | 自分の出社状態・月履歴。連携待ちは出社打刻のみ |
| 部署閲覧割当 | 担当社員の出勤状況・入館照合。親部署から子孫部署を含む |
| イベント担当者割当 | 全社イベント出席閲覧とCSV |
| 有効な管理者割当 | 管理者API。部署・イベントの閲覧権限は別途必要 |

未認証は401 authentication_required、認証済みの権限不足は403 access_deniedです。入力不備は400、存在しない対象は404、古いrevision・終了済み開催回・最後の管理者保護等は409、無効・失効QRは410になります。

## HTTP API一覧

| 機能 | Method | Path | 利用条件 |
|---|---|---|---|
| Health | GET | /health, /health/ready | 公開。状態情報のみ |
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
| 手動の部署閲覧範囲 | PUT / DELETE | /api/v1/admin/employees/{employeeId}/view-grants/{departmentId} | 有効な管理者 |
| 組織同期 | POST | /api/v1/admin/organization-sync | 開発モードの有効な管理者 |
| イベントシリーズ・開催回 | GET / POST | /api/v1/admin/events, /api/v1/admin/event-series/{seriesId}/events | 有効な管理者。hidden対象は通常一覧に含めない |
| シリーズ名・開催回編集 | PUT | /api/v1/admin/event-series/{seriesId}, /api/v1/admin/event-occurrences/{occurrenceId} | 有効な管理者。状態・revisionをサーバー検査 |
| 非表示開催回・シリーズ一覧 | GET | /api/v1/admin/event-occurrences/hidden, /api/v1/admin/event-series/hidden | 有効な管理者 |
| 開催回の非表示・復元 | POST | /api/v1/admin/event-occurrences/{occurrenceId}/hide, /api/v1/admin/event-occurrences/{occurrenceId}/restore | 有効な管理者 |
| シリーズの非表示・復元 | POST | /api/v1/admin/event-series/{seriesId}/hide, /api/v1/admin/event-series/{seriesId}/restore | 有効な管理者 |
| 出社QR | GET / POST | /api/v1/admin/attendance-qr | 有効な管理者。GETは状態のみ |
| 出社QR更新・監査 | POST / GET | /api/v1/admin/attendance-qr/rotate, /api/v1/admin/attendance-qr/audit | 有効な管理者 |
| イベントQR | GET / POST | /api/v1/admin/event-occurrences/{occurrenceId}/qr | 有効な管理者。開催状態と非表示状態をサーバー確認 |
| イベントQR更新・監査 | POST / GET | /api/v1/admin/event-occurrences/{occurrenceId}/qr/rotate, /api/v1/admin/event-occurrences/{occurrenceId}/qr/audit | 有効な管理者 |
| QR印刷デザイン取得・保存 | GET / PUT | /api/v1/admin/attendance-qr/print-design, /api/v1/admin/event-occurrences/{occurrenceId}/qr/print-design | 有効な管理者。終了済みの開催回では保存を拒否 |
| 背景画像一覧・取得・登録・削除 | GET / POST / DELETE | /api/v1/admin/qr-print-backgrounds, /api/v1/admin/qr-print-backgrounds/{id} | 有効な管理者。PNG/JPEG、サイズ・実体検査 |
| 入館CSV取込・履歴 | POST / GET | /api/v1/admin/access-log-imports | 有効な管理者 |
| 入館照合 | GET | /api/v1/access-log-reconciliation?from=...&to=... | 部署閲覧範囲。管理者でも範囲なしなら拒否 |

管理者系APIはSpring Securityで認証後、Serviceが有効な管理者割当を確認します。画面の非表示だけに認可を任せません。開発プレビューのLAN経由では管理APIを中継せず、バックエンドも127.0.0.1だけにbindします。

模擬ZAC送信はHTTP APIではありません。開発・模擬ZACプロファイル下でZacAttendanceBatchService.runOnce()を呼び出すPCデモとテストのみで実行できます。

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

Problem Detailsの共通形式にcode拡張値を含めます。

~~~json
{"type":"about:blank","title":"Conflict","status":409,"detail":"Reload the latest event before editing.","code":"event_edit_conflict"}
~~~

実装例は[EventController](../backend/src/main/java/jp/example/attendance/event/EventController.java)、代表テストは[EventEditApiIT](../backend/src/test/java/jp/example/attendance/EventEditApiIT.java)です。

## CSV出力の形式

個別CSVは出席・欠席を含み、UTF-8 BOM付き・CRLFです。全日程CSVは、開催回ごと・JST対象日ごとに同じ区分を出し、JST未来日を除外します。列は「開始日、終了日、第N回、イベント名、対象日、区分、氏名、所属、受付時刻」です。出席者だけの画面一覧とは対象が異なります。対象社員は出力時点で有効な社員であり、過去時点の在籍名簿を復元する帳票ではありません。
