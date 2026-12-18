# データモデル

出社時刻は社員ごとに1日1件、イベントの出席は社員と開催回の組み合わせごとに1日1件を保存します。同じ日に出社して勉強会にも参加した場合、ZACへ送る対象は出社時刻だけです。入館記録は出社時刻との照合に使います。

以下の図は、これらの記録と社員・部署・権限の関係を示します。監査や印刷設定などの補助テーブルは表にまとめています。正確な定義はFlywayの[マイグレーション](../backend/src/main/resources/db/migration)を参照してください。

## 社員・所属・権限

所属は兼務を許します。閲覧範囲は手動と同期由来で別々に保存し、照会時には両方の割当を使います。部署の `parent_id` をたどり、割当先の子孫部署も対象にします。

~~~mermaid
erDiagram
  direction LR
  EMPLOYEES["社員"]
  EMPLOYEE_DEPARTMENT_MEMBERSHIPS["所属"]
  DEPARTMENTS["部署"]
  DEPARTMENT_VIEW_GRANTS["手動の閲覧範囲"]
  DEPARTMENT_SYNC_VIEW_GRANTS["自動の閲覧範囲"]
  EMPLOYEE_ADMINISTRATORS["管理者"]
  EVENT_ORGANIZERS["イベント担当者"]
  EMPLOYEES ||--o{ EMPLOYEE_DEPARTMENT_MEMBERSHIPS : "兼務"
  EMPLOYEE_DEPARTMENT_MEMBERSHIPS }o--|| DEPARTMENTS : "所属先"
  EMPLOYEES ||--o{ DEPARTMENT_VIEW_GRANTS : "閲覧者"
  DEPARTMENT_VIEW_GRANTS }o--|| DEPARTMENTS : "対象"
  EMPLOYEES ||--o{ DEPARTMENT_SYNC_VIEW_GRANTS : "閲覧者"
  DEPARTMENT_SYNC_VIEW_GRANTS }o--|| DEPARTMENTS : "対象"
  EMPLOYEES ||--o| EMPLOYEE_ADMINISTRATORS : "管理"
  EMPLOYEES ||--o| EVENT_ORGANIZERS : "出欠閲覧"
~~~

## 外部ID・出社打刻・送信

出社打刻へ向かう2本の点線は、名簿連携前と連携後の論理的な所有者を示します。対応する外部キーはありません。送信状態は打刻ごとに最大1行、試行結果は実行ごとに保持します。

~~~mermaid
erDiagram
  EMPLOYEES["社員"]
  EMPLOYEE_EXTERNAL_IDENTITIES["外部ID"]
  ATTENDANCE_CHECK_INS["出社打刻"]
  ZAC_ATTENDANCE_SYNC_STATE["送信状態"]
  ZAC_ATTENDANCE_SYNC_RUNS["送信実行"]
  ZAC_ATTENDANCE_SYNC_ITEMS["実行明細"]
  EMPLOYEES |o--o| EMPLOYEE_EXTERNAL_IDENTITIES : "初回の紐付け"
  EMPLOYEES |o..o{ ATTENDANCE_CHECK_INS : "連携済み"
  EMPLOYEE_EXTERNAL_IDENTITIES |o..o{ ATTENDANCE_CHECK_INS : "連携待ち"
  ATTENDANCE_CHECK_INS ||--o| ZAC_ATTENDANCE_SYNC_STATE : "選択後"
  ZAC_ATTENDANCE_SYNC_RUNS ||--o{ ZAC_ATTENDANCE_SYNC_ITEMS : "行別結果"
  ATTENDANCE_CHECK_INS ||--o{ ZAC_ATTENDANCE_SYNC_ITEMS : "試行"
~~~

## イベント出席・入館記録

イベント出席は開催回と日付、入館記録は有効な取込と日付を基準にします。CSVと照合結果は要求ごとに生成します。

~~~mermaid
erDiagram
  EVENT_SERIES["シリーズ"]
  EVENT_OCCURRENCES["開催回"]
  EVENT_QRS["イベントQR"]
  EVENT_ATTENDANCES["イベント出席"]
  EMPLOYEES["社員"]
  ACCESS_LOG_IMPORTS["取込履歴"]
  ACCESS_LOG_ENTRIES["初回入館"]
  EVENT_SERIES ||--o{ EVENT_OCCURRENCES : "開催"
  EVENT_OCCURRENCES ||--o| EVENT_QRS : "発行"
  EVENT_OCCURRENCES ||--o{ EVENT_ATTENDANCES : "日別"
  EMPLOYEES ||--o{ EVENT_ATTENDANCES : "出席"
  EMPLOYEES ||--o{ ACCESS_LOG_IMPORTS : "取込担当"
  ACCESS_LOG_IMPORTS ||--o{ ACCESS_LOG_ENTRIES : "期間内"
  EMPLOYEES ||--o{ ACCESS_LOG_ENTRIES : "入館者"
~~~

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

補助テーブルにはpermission_audit、attendance_qr_audit、event_qr_audit、[event_occurrence_visibility_audit](../backend/src/main/resources/db/migration/V11__revoke_hidden_event_qrs_and_audit_visibility.sql)、event_series_visibility_audit、event_edit_audit、qr_print_designs、qr_print_backgroundsがあります。

## 整合性と履歴

- attendance_check_insは(employee_id, attendance_date)が主キーで、保存したInstantのJST日付がattendance_dateと一致する制約を持ちます。同日再送は初回時刻を上書きしません。
- attendance_check_ins.employee_idはemployeesへの外部キーではありません。ZAC連携待ちの外部IDは社員名簿の行が届く前から内部IDを持つためです。同期で正式社員へ結び付ける場合、同一JST日に両IDの打刻があれば早い時刻を残し、同日1件に統合します。
- event_attendancesは開催回・社員・JST出席日の複合主キーです。複数日開催では日ごとに1件を保持します。
- event_occurrencesは作成時にサーバーが採番した番号を持ち、並べ替えや非表示では振り直しません。非表示の開催回も、シリーズ全日程CSVでは記録を保持します。
- access_log_importsは1〜10日、11〜20日、21日〜月末の期間単位です。同じ期間の再取込は、置換と履歴を整合させます。保存するのは件数・期間・操作者等で、元CSVは保存しません。
- `zac_attendance_sync_state` は出社打刻への複合外部キーを持ちます。社員コード未確定の打刻は履歴に保持し、送信状態行を作らず試行回数も消費しません。コード確定後にバッチが初めてその打刻を選んだ時点で送信状態行を作ります。[送信状態と再試行の条件](organization-sync-and-delivery.md#保存状態)
- qr_print_designsはoccurrence_idにNULLも同値として扱う一意制約を持ち、出社用1件と開催回ごと1件を保存します。背景画像削除は参照中のデザインがあればDB上も拒否されます。

## マイグレーションの範囲

- V1–V5: 出社打刻、社員・部署・権限、監査、出社QR
- V6–V14: イベントシリーズ・開催回・イベントQR・担当者権限・採番・非表示・監査
- V15–V16: QR印刷デザインと背景画像
- V17: 架空休日、入館CSV取込・照合データ
- V18–V19: 組織同期由来の範囲、社員メール、外部ID
- V20: 模擬ZAC送信の実行・行別状態
- V21 でブラウザーごとのデモ領域を管理する `demo_workspace_sessions` を追加します。
- `db/dev` の架空社員・組織を共用します。さらに公開デモ用の新規領域だけに `db/public-demo` を適用します。V103で初期イベント、V104で比較用の社員・出欠・入館、V105で背景画像と印刷デザイン、V106でデータ版の目印を追加します。
- [V107](../backend/src/main/resources/db/public-demo/V107__separate_access_comparison_from_history.sql) は月初に前月履歴と「入館のみ」の比較例が重なるとき、同じ取込期間内の空いている直前の平日に比較例を分けます。履歴は保持し、追加の比較打刻も送信処理済みとします。既存領域に自動で再適用せず、[セッション取得時](../backend/src/main/java/jp/example/attendance/demo/DemoSessionController.java) にV107の適用有無を確認します。[固定時計の試験](../backend/src/test/java/jp/example/attendance/demo/PublicDemoSeedIT.java)

## ブラウザーごとのデータ分離

[DemoWorkspaceSessions](../backend/src/main/java/jp/example/attendance/demo/DemoWorkspaceSessions.java) は利用者ごとにPostgreSQLスキーマを作成します。管理テーブルにはCookieのハッシュ、スキーマ名、選択中の架空社員、初期化・利用時刻などを記録します。利用枠は初期化中を含め最大32領域です。

- 新規の予約と空のスキーマ作成を同じトランザクションで行います。同じ名前のスキーマが既にあれば予約を取り消します。初期化は予約後にアプリごとに順番に進め、既存領域の読み取りは待たせません。
- 初回にDBとの往復が多いと、遠隔のDBほど起動が遅くなります。[新規デモ専用のFlyway処理](../backend/src/main/java/jp/example/attendance/demo/FreshDemoMigration.java)は、予約済みの空スキーマであることを確認し、V1〜V21とV100〜V107のSQLを番号順にまとめ、1回のJDBC実行で渡します。SQLの欠落・重複や未確認の版がある場合は停止します。
- 新規のデモ領域には結合したSQLのチェックサムを持つJavaマイグレーション1件をV107として記録します。通常のDBでは各SQLの履歴を個別に管理します。既存の利用者領域にはどちらの初期化も再実行しません。[定義・社員・役割・所属・閲覧割当の比較](../backend/src/test/java/jp/example/attendance/demo/DemoSchemaSnapshot.java)
- 準備に失敗したときは新しい予約とスキーマだけを片付けます。予約から利用開始までに日本時間の日付が変わったときは、日付の異なるサンプルが混ざらないよう、利用者に渡す前に一度だけ作り直します。
- Cookieは発行から最長24時間で期限が切れます。DBは最終利用から24時間を超えた領域を期限切れと判定します。期限切れ後のアクセスで利用時刻を延ばせません。
- 新しい領域の予約時に、期限切れまたは初期化中のまま10分を超えたものを1回に最大16件回収します。管理行の削除とスキーマの削除は同じトランザクションです。時刻指定の削除ジョブはなく、閉じたタブの記録が24時間後に必ず消える保証はありません。[同時初期化・失効の試験](../backend/src/test/java/jp/example/attendance/demo/DemoWorkspaceIT.java)

APIの処理では [WorkspaceSchemaDataSource](../backend/src/main/java/jp/example/attendance/demo/WorkspaceSchemaDataSource.java) が接続のスキーマを切り替えます。接続をプールに返すときに既定の `public` に戻ることを [統合テスト](../backend/src/test/java/jp/example/attendance/demo/WorkspaceSchemaDataSourceIT.java) で確認します。

明示的なリセットでは該当領域の管理行とスキーマを削除し、Cookieを失効させます。スキーマ名はアプリが生成する形式だけを許可します。

[掲示QR](../backend/src/main/java/jp/example/attendance/qr/QrTokens.java) は用途、発行番号、乱数（イベントでは開催回IDも）から求めます。現在の領域の値で照合するため、初期化前や別領域のQRは使えません。[内部認証](../backend/src/main/java/jp/example/attendance/demo/PublicDemoTokenService.java) では別の鍵で領域IDと選択社員を署名します。Cookieやこの署名を掲示QRには含めません。
