# 設計資料

出社ノートの設計と、実装・自動テストの対応をまとめました。最初に全体像をつかむには「要件・利用者・アーキテクチャ」、新入社員の打刻を追うには「組織同期・履歴引継ぎ・打刻送信」をご覧ください。

[ブラウザーで試す](https://attendance-sync-portfolio-demo.onrender.com/demo/start) · [新入社員の体験手順](screens-and-flows.md#名簿同期の前後を比べる) · [手元で再現する](run-and-validation.md)

| 確かめたいこと | 画面から実装・テストへの順路 |
| --- | --- |
| 2日分をなぜ1回で送れるのか | [処理の流れ](organization-sync-and-delivery.md) → [送信画面](../frontend/src/admin/DemoDeliveryPanel.tsx) → [送信処理](../backend/src/main/java/jp/example/attendance/zacbatch/ZacAttendanceBatchService.java) → [同時実行試験](../backend/src/test/java/jp/example/attendance/zacbatch/ZacAttendanceBatchLockIT.java) |
| 別タブ・別ブラウザーで誰の記録になるか | [画面と再開](screens-and-flows.md) → [ブラウザーの状態](../frontend/src/identity/browserSession.ts) → [領域の確認](../backend/src/main/java/jp/example/attendance/demo/DemoWorkspaceFilter.java) → [領域の試験](../backend/src/test/java/jp/example/attendance/demo/DemoWorkspaceIT.java) |
| 誰がどの社員を閲覧できるか | [権限表](system-overview.md#利用者と権限) → [API](api-and-authorization.md) → [部署範囲の判定](../backend/src/main/java/jp/example/attendance/team/OrganizationRepository.java) → [入館照合の試験](../frontend/e2e/access-log.spec.ts) |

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
- 公開ブラウザーデモの領域・初期化: [DemoWorkspaceSessions](../backend/src/main/java/jp/example/attendance/demo/DemoWorkspaceSessions.java), [WorkspaceSchemaDataSourceIT](../backend/src/test/java/jp/example/attendance/demo/WorkspaceSchemaDataSourceIT.java), [入口・初期化](../frontend/e2e/public-demo/entry-and-reset.spec.ts) · [別タブと社員切替](../frontend/e2e/public-demo/session.spec.ts) · [役割ごとの体験](../frontend/e2e/public-demo/roles.spec.ts) · [同期・送信](../frontend/e2e/public-demo/delivery.spec.ts)

図はGitHubで表示できるMermaidです。API例のID・氏名・日付・結果は説明用の架空値です。
