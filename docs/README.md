# 出社ノートの設計資料

社員は職場のQRコードを読み取るだけで、会社の勤怠管理サイトを開かずに出社時刻を記録できます。出社ノートは基幹システム「ZAC」から社員名簿を取り込み、社員番号と出社時刻をZACにまとめて送ります。社内イベントには開催回ごとのQRコードを使い、出社とは別に出席を記録します。

**[ブラウザーで試す](https://attendance-sync-portfolio-demo.onrender.com/demo/start)** · [新入社員の体験手順](screens-and-flows.md#名簿同期の前後を比べる) · [手元のPCで再現する](run-and-validation.md)

## 目的に合わせて読む

| 知りたいこと | 資料 |
| --- | --- |
| 誰が何を使えるか。画面、サーバー、データベースはどうつながるか | [要件・利用者・構成図](system-overview.md) |
| QRコードで打刻した後、社員や管理者の画面で何が見えるか | [画面と操作手順](screens-and-flows.md) |
| 名簿にまだ名前がない人の打刻を、どう本人に引き継いで送るか | [社員名簿の取り込みと打刻の送信](organization-sync-and-delivery.md) |
| 打刻やイベント出席の重複をどう防ぐか | [データモデルと一意制約](data-model.md) |
| 呼び出せるAPIと、役割ごとの制限は何か | [API一覧・リクエスト例・認可](api-and-authorization.md) |
| 空のDBからデモを起動し、テストするには | [起動・検証手順](run-and-validation.md) |

## 設計判断をコードで確認する

| 確かめたいこと | 関連する資料・実装・テスト |
| --- | --- |
| 2日分をなぜ1回で送れるのか | [処理の流れ](organization-sync-and-delivery.md) → [送信画面](../frontend/src/admin/DemoDeliveryPanel.tsx) → [送信処理](../backend/src/main/java/jp/example/attendance/zacbatch/ZacAttendanceBatchService.java) → [同時実行試験](../backend/src/test/java/jp/example/attendance/zacbatch/ZacAttendanceBatchLockIT.java) |
| 別タブ・別ブラウザーで誰の記録になるか | [画面と再開](screens-and-flows.md) → [ブラウザーの状態](../frontend/src/identity/browserSession.ts) → [ブラウザーの識別](../backend/src/main/java/jp/example/attendance/demo/DemoWorkspaceFilter.java) → [データ分離のテスト](../backend/src/test/java/jp/example/attendance/demo/DemoWorkspaceIT.java) |
| 誰がどの社員を閲覧できるか | [権限表](system-overview.md#利用者と権限) → [API](api-and-authorization.md) → [担当部署の判定](../backend/src/main/java/jp/example/attendance/team/OrganizationRepository.java) → [入館照合の試験](../frontend/e2e/access-log.spec.ts) |

## 主なコード・テスト

- 本人の出社打刻　[CheckInService](../backend/src/main/java/jp/example/attendance/checkin/CheckInService.java), [CheckInApiIT](../backend/src/test/java/jp/example/attendance/CheckInApiIT.java), [check-in.spec.ts](../frontend/e2e/check-in.spec.ts)
- QRコードの読み取りと受付　[useQrCheckIn](../frontend/src/checkin/useQrCheckIn.ts), [AttendanceQrApiIT](../backend/src/test/java/jp/example/attendance/AttendanceQrApiIT.java), [attendance-qr.spec.ts](../frontend/e2e/attendance-qr.spec.ts)
- 社員名簿と部署の取り込み　[OrganizationSyncService](../backend/src/main/java/jp/example/attendance/organization/OrganizationSyncService.java), [OrganizationSyncApiIT](../backend/src/test/java/jp/example/attendance/OrganizationSyncApiIT.java), [organization-sync.spec.ts](../frontend/e2e/organization-sync.spec.ts)
- 打刻の一括送信と再送の判定　[ZacAttendanceBatchService](../backend/src/main/java/jp/example/attendance/zacbatch/ZacAttendanceBatchService.java), [ZacAttendanceBatchApiIT](../backend/src/test/java/jp/example/attendance/ZacAttendanceBatchApiIT.java), [zac-batch-demo.spec.ts](../frontend/e2e/zac-batch-demo.spec.ts)
- 担当部署の出勤状況　[TeamAttendanceService](../backend/src/main/java/jp/example/attendance/team/TeamAttendanceService.java), [TeamAttendanceApiIT](../backend/src/test/java/jp/example/attendance/TeamAttendanceApiIT.java), [team-attendance.spec.ts](../frontend/e2e/team-attendance.spec.ts)
- イベント出席・CSV　[EventAttendanceViewService](../backend/src/main/java/jp/example/attendance/event/EventAttendanceViewService.java), [EventAttendanceViewIT](../backend/src/test/java/jp/example/attendance/EventAttendanceViewIT.java), [event-attendance-view.spec.ts](../frontend/e2e/event-attendance-view.spec.ts)
- 入館照合　[AccessLogService](../backend/src/main/java/jp/example/attendance/accesslog/AccessLogService.java), [AccessLogApiIT](../backend/src/test/java/jp/example/attendance/AccessLogApiIT.java), [access-log.spec.ts](../frontend/e2e/access-log.spec.ts)
- 権限・監査　[PermissionService](../backend/src/main/java/jp/example/attendance/admin/PermissionService.java), [PermissionApiIT](../backend/src/test/java/jp/example/attendance/PermissionApiIT.java), [permissions.spec.ts](../frontend/e2e/permissions.spec.ts)
- ブラウザーごとのデータ分離とリセット　[DemoWorkspaceSessions](../backend/src/main/java/jp/example/attendance/demo/DemoWorkspaceSessions.java), [WorkspaceSchemaDataSourceIT](../backend/src/test/java/jp/example/attendance/demo/WorkspaceSchemaDataSourceIT.java), [入口・初期化](../frontend/e2e/public-demo/entry-and-reset.spec.ts) · [別タブと社員切替](../frontend/e2e/public-demo/session.spec.ts) · [役割ごとの体験](../frontend/e2e/public-demo/roles.spec.ts) · [同期・送信](../frontend/e2e/public-demo/delivery.spec.ts)

図はGitHubで表示できるMermaidです。API例のID・氏名・日付・結果は説明用の架空値です。
