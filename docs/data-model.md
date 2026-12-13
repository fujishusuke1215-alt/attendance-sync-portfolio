# データモデル

実スキーマはFlywayの[マイグレーション](../backend/src/main/resources/db/migration)を正とします。以下は主要な関係を示したものです。監査・表示設定などの補助テーブルは表にまとめています。

~~~mermaid
erDiagram
  EMPLOYEES ||--o{ EMPLOYEE_DEPARTMENT_MEMBERSHIPS : belongs
  DEPARTMENTS ||--o{ EMPLOYEE_DEPARTMENT_MEMBERSHIPS : includes
  DEPARTMENTS ||--o{ DEPARTMENTS : parent_of
  EMPLOYEES ||--o{ DEPARTMENT_VIEW_GRANTS : manual_scope
  DEPARTMENTS ||--o{ DEPARTMENT_VIEW_GRANTS : granted_scope
  EMPLOYEES ||--o{ DEPARTMENT_SYNC_VIEW_GRANTS : automatic_scope
  DEPARTMENTS ||--o{ DEPARTMENT_SYNC_VIEW_GRANTS : automatic_scope
  EMPLOYEES ||--o| EMPLOYEE_EXTERNAL_IDENTITIES : linked_identity
  EMPLOYEES ||--o| EMPLOYEE_ADMINISTRATORS : administrator
  EVENT_SERIES ||--o{ EVENT_OCCURRENCES : contains
  EVENT_OCCURRENCES ||--o| EVENT_QRS : has_qr
  EVENT_OCCURRENCES ||--o{ EVENT_ATTENDANCES : has_attendance
  EMPLOYEES ||--o{ EVENT_ATTENDANCES : attends
  EMPLOYEES ||--o| EVENT_ORGANIZERS : organizer
  EMPLOYEES ||--o{ ACCESS_LOG_IMPORTS : uploads
  ACCESS_LOG_IMPORTS ||--o{ ACCESS_LOG_ENTRIES : contains
  EMPLOYEES ||--o{ ACCESS_LOG_ENTRIES : matched_employee
  EMPLOYEES ||--o{ ATTENDANCE_CHECK_INS : logical_employee_key
  ATTENDANCE_CHECK_INS ||--o| ZAC_ATTENDANCE_SYNC_STATE : delivery_state
  ZAC_ATTENDANCE_SYNC_RUNS ||--o{ ZAC_ATTENDANCE_SYNC_ITEMS : records
~~~

ER図中のイベントCSV・送信状態は概念上のまとまりです。CSVは要求時に生成され、永続テーブルではありません。

## 主なテーブル・キー

| テーブル | 主キー・一意性 | 主な外部キー・責務 |
|---|---|---|
| employees | id。source_employee_codeは値がある行で一意 | 架空名簿の有効状態、役職コード、表示名、メール |
| departments | id。source_department_codeは値がある行で一意 | parent_idはdepartments.id。階層と有効状態 |
| employee_department_memberships | employee_id + department_id | 社員・部署の所属。activeとdeactivated_atを整合 |
| employee_administrators | employee_id | 管理者操作権限 |
| department_view_grants | viewer_id + department_id | 手動の閲覧範囲 |
| department_sync_view_grants | viewer_id + department_id | 組織同期が所有する自動範囲。手動割当と別テーブル |
| event_organizers | employee_id | 全社イベント出席閲覧・CSV権限 |
| employee_external_identities | id。tenant_id + object_idが一意。非null employee_idも一意 | pending/linked/disabledの外部ID状態、連携待ちの本人情報 |
| attendance_check_ins | employee_id + attendance_date | JST日の初回出社打刻時刻 |
| attendance_qr | singleton=trueの1行 | 出社QRのrevision、nonce、有効時刻 |
| event_series | id | イベントシリーズ |
| event_occurrences | id。series_id + occurrence_numberが一意 | 開催回、期間、非表示状態、安定した回番号 |
| event_qrs | occurrence_id | 開催回ごとのrevision、nonce |
| event_attendances | occurrence_id + employee_id + attendance_date | JST日別の出席と最初の受付時刻 |
| attendance_holidays | holiday_date | 照合で除外する架空休日 |
| access_log_imports | id。各期間の有効取込は1件 | 期間、操作者、件数、状態。CSV本文や未解決カード値は保存しない |
| access_log_entries | import_id + employee_id + entry_date | 社員・JST日ごとの最初の入室時刻 |
| zac_attendance_sync_runs | id | 1回の送信実行と集計結果 |
| zac_attendance_sync_state | employee_id + attendance_date | 各出社記録の送信・再試行状態 |
| zac_attendance_sync_items | run_id + employee_id + attendance_date | 実行ごとの行別結果 |

補助テーブルにはpermission_audit、attendance_qr_audit、event_qr_audit、event_visibility_audit、event_series_visibility_audit、event_edit_audit、qr_print_designs、qr_print_backgroundsがあります。

## 整合性と履歴

- attendance_check_insは(employee_id, attendance_date)が主キーで、保存したInstantのJST日付がattendance_dateと一致する制約を持ちます。同日再送は初回時刻を上書きしません。
- attendance_check_ins.employee_idはemployeesへの外部キーではありません。ZAC連携待ちの外部IDは社員名簿の行が届く前から内部IDを持つためです。同期で正式社員へ結び付ける場合、同一JST日に両IDの打刻があれば早い時刻を残し、同日1件に統合します。
- event_attendancesは開催回・社員・JST出席日の複合主キーです。複数日開催では日ごとに1件を保持します。
- event_occurrencesは作成時にサーバーが採番した番号を持ち、並べ替えや非表示では振り直しません。非表示の開催回も、シリーズ全日程CSVでは記録を保持します。
- access_log_importsは1〜10日、11〜20日、21日〜月末の期間単位です。同じ期間の再取込は、置換と履歴を整合させます。保存するのは件数・期間・操作者等で、元CSVは保存しません。
- zac_attendance_sync_stateは出社打刻への複合外部キーを持ちます。社員コード確定前はpendingのまま送信待ちとし、実送信失敗の試行回数は増やしません。
- qr_print_designsはoccurrence_idにNULLも同値として扱う一意制約を持ち、出社用1件と開催回ごと1件を保存します。背景画像削除は参照中のデザインがあればDB上も拒否されます。

## マイグレーションの範囲

- V1–V5: 出社打刻、社員・部署・権限、監査、出社QR
- V6–V14: イベントシリーズ・開催回・イベントQR・担当者権限・採番・非表示・監査
- V15–V16: QR印刷デザインと背景画像
- V17: 架空休日、入館CSV取込・照合データ
- V18–V19: 組織同期由来の範囲、社員メール、外部ID
- V20: 模擬ZAC送信の実行・行別状態
- db/dev: 開発デモ専用の架空シード。V3、V101、V102を含む
