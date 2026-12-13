# 設計資料

この資料は、公開候補のJava・Reactコード、Flywayマイグレーション、テストに基づきます。Touchmanの文章・図・設定値は転載していません。OpenAPI定義ファイルはまだないため、HTTP API一覧はControllerのマッピングと統合テストから整理しています。

## 読む順番

1. [要件・利用者・アーキテクチャ](system-overview.md) — スコープと責務分担
2. [データモデル](data-model.md) — 主なテーブル、キー、整合性
3. [API・認可](api-and-authorization.md) — 実装済みHTTP APIと利用条件
4. [画面・操作フロー](screens-and-flows.md) — 本人、出欠管理、管理者の画面
5. [組織同期・履歴引継ぎ・打刻送信](organization-sync-and-delivery.md) — 詳細な業務フローと状態
6. [起動・検証手順](run-and-validation.md) — 空DB、PCデモ、テスト

## 主なコード・テスト

- 本人打刻: [CheckInService](../backend/src/main/java/jp/example/attendance/checkin/CheckInService.java), [CheckInApiIT](../backend/src/test/java/jp/example/attendance/CheckInApiIT.java), [check-in.spec.ts](../frontend/e2e/check-in.spec.ts)
- QR自動受付: [useQrCheckIn](../frontend/src/checkin/useQrCheckIn.ts), [AttendanceQrApiIT](../backend/src/test/java/jp/example/attendance/AttendanceQrApiIT.java), [attendance-qr.spec.ts](../frontend/e2e/attendance-qr.spec.ts)
- 組織同期: [OrganizationSyncService](../backend/src/main/java/jp/example/attendance/organization/OrganizationSyncService.java), [OrganizationSyncApiIT](../backend/src/test/java/jp/example/attendance/OrganizationSyncApiIT.java), [organization-sync.spec.ts](../frontend/e2e/organization-sync.spec.ts)
- 模擬送信: [ZacAttendanceBatchService](../backend/src/main/java/jp/example/attendance/zacbatch/ZacAttendanceBatchService.java), [ZacAttendanceBatchApiIT](../backend/src/test/java/jp/example/attendance/ZacAttendanceBatchApiIT.java), [zac-batch-demo.spec.ts](../frontend/e2e/zac-batch-demo.spec.ts)
- 出勤範囲: [TeamAttendanceService](../backend/src/main/java/jp/example/attendance/team/TeamAttendanceService.java), [TeamAttendanceApiIT](../backend/src/test/java/jp/example/attendance/TeamAttendanceApiIT.java), [team-attendance.spec.ts](../frontend/e2e/team-attendance.spec.ts)
- イベント出席・CSV: [EventAttendanceViewService](../backend/src/main/java/jp/example/attendance/event/EventAttendanceViewService.java), [EventAttendanceViewIT](../backend/src/test/java/jp/example/attendance/EventAttendanceViewIT.java), [event-attendance-view.spec.ts](../frontend/e2e/event-attendance-view.spec.ts)
- 入館照合: [AccessLogService](../backend/src/main/java/jp/example/attendance/accesslog/AccessLogService.java), [AccessLogApiIT](../backend/src/test/java/jp/example/attendance/AccessLogApiIT.java), [access-log.spec.ts](../frontend/e2e/access-log.spec.ts)
- 権限・監査: [PermissionService](../backend/src/main/java/jp/example/attendance/admin/PermissionService.java), [PermissionApiIT](../backend/src/test/java/jp/example/attendance/PermissionApiIT.java), [permissions.spec.ts](../frontend/e2e/permissions.spec.ts)

図はGitHubで表示できるMermaidです。API例のID・氏名・日付・結果は説明用の架空値です。
