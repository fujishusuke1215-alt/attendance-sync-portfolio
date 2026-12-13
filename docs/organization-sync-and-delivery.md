# 組織同期・履歴引継ぎ・打刻送信

この作品の中心フローです。実ZAC・実Entra ID・定期バッチには接続せず、完全な架空名簿とloopback限定模擬ZACで検証します。

## 連携待ちから模擬送信まで

~~~mermaid
sequenceDiagram
  actor NewHire as 架空の新入社員
  actor Admin as 同期を実行する管理者
  actor BatchOperator as 模擬バッチを実行する開発者
  participant UI as React/開発プレビュー
  participant Auth as IdentityProvider/ExternalIdentityRegistry
  participant CheckIn as CheckInService
  participant DB as PostgreSQL
  participant Sync as OrganizationSyncService
  participant Snapshot as DemoOrganizationSnapshotSource
  participant Batch as ZacAttendanceBatchService.runOnce
  participant Mock as loopback模擬ZAC
  NewHire->>UI: 架空の外部IDで疑似ログイン
  UI->>Auth: サーバー検証済みの架空claim
  Auth->>DB: 未登録ならpending IDを一意に作成
  NewHire->>UI: 出社QRを使って打刻
  UI->>CheckIn: QR tokenと本人
  CheckIn->>DB: pending ID + JST日をキーに初回時刻保存
  BatchOperator->>Batch: runOnce()を実行
  Batch->>DB: 社員コード未確定の打刻を実行結果に集計
  Batch-->>BatchOperator: selected=0、試行回数の増加なし
  Admin->>UI: 架空の月初同期を実行
  UI->>Sync: POST organization-sync
  Sync->>Snapshot: 完全な架空名簿
  Sync->>DB: 一意なメール照合、組織・範囲・外部ID・履歴を一括確定
  NewHire->>UI: 本人履歴を再表示
  UI->>CheckIn: linked employee IDで月履歴
  CheckIn->>DB: pending時の日時を含む履歴
  BatchOperator->>Batch: runOnce()を再実行
  Batch->>DB: 社員コード確定済みの過去分と当日分をclaim
  Batch->>Mock: 架空契約の形式で一要求にまとめて送信
  Mock-->>Batch: 行ごとの架空結果
  Batch->>DB: 行別結果・試行回数・実行集計を保存
~~~

新入社員は本人の打刻と履歴確認を行い、組織同期は管理者が実行し、模擬バッチはデモを操作する開発者が手動実行します。これらは異なる操作主体です。社員コード未確定の打刻は出社履歴テーブルに保持されますが、送信状態テーブルの`pending`行ではありません。社員コードが確定した打刻の送信状態は、DB上で`pending`から送信処理へ進みます。

## 本人の識別と履歴の紐付け

1. 外部IDはtenantId + objectIdの一意キーです。登録済み外部IDは既存リンクを解決します。
2. 未登録IDは、ログイン時にZAC名簿のメールだけで社員へ直接リンクしません。ZAC連携待ちとして別の内部IDを作り、出社打刻と自分の履歴だけを許します。
3. 組織同期時に、認証時点でサーバーが保持した正規化メールと、有効社員の完全スナップショット上のメールがそれぞれ一意で、他の外部IDリンクと衝突しない場合に限り紐付けます。欠落・重複・候補なし・既存リンク競合は保留します。ブラウザー入力は照合に使いません。
4. 正式社員レコードがなければpending内部IDを再利用します。既に正式社員がいる場合は、その社員IDへ外部IDをリンクしてTouchman内の打刻履歴を統合します。
5. 同一JST日に両IDの出社打刻がある場合は早い時刻を残します。統合件数を同期結果に含めます。元の打刻日時を再生成しません。
6. ZAC連携待ち利用者はイベント受付・他社員の閲覧・管理者/イベント担当者権限を持たず、社員一覧・入館照合・イベントCSVの対象に入りません。無効外部IDは同じ外部IDでpendingとして作り直せません。

実装: [ExternalIdentityRegistry](../backend/src/main/java/jp/example/attendance/identity/ExternalIdentityRegistry.java)、[OrganizationSyncService](../backend/src/main/java/jp/example/attendance/organization/OrganizationSyncService.java)、[CheckInRepository](../backend/src/main/java/jp/example/attendance/checkin/CheckInRepository.java)。テスト: [PendingIdentityApiIT](../backend/src/test/java/jp/example/attendance/PendingIdentityApiIT.java)、[pending-identity.spec.ts](../frontend/e2e/pending-identity.spec.ts)。

## 同期の原子性・権限

OrganizationSyncServiceはトランザクション内で完全スナップショットを検証し、部署、社員、所属、自動閲覧範囲、外部ID紐付け、履歴統合を更新します。途中の例外や入力不備は全体をロールバックします。

管理者権限変更と同期は共通の管理者割当ロックを先に取り、組織同期と外部ID更新を直列化します。同期で最後の有効な管理者を無効化しようとした場合は変更を拒否します。

自動範囲は本部長・部長・課長の役職と所属から再計算し、条件を外れた部署分を解除します。手動部署割当は別テーブルで維持します。子孫部署の展開はteamの再帰範囲判定を出勤管理・入館照合で共用します。役職から管理者やイベント担当者権限を付与しません。

根拠: [OrganizationSyncService](../backend/src/main/java/jp/example/attendance/organization/OrganizationSyncService.java)、[OrganizationRepository](../backend/src/main/java/jp/example/attendance/team/OrganizationRepository.java)、[PermissionService](../backend/src/main/java/jp/example/attendance/admin/PermissionService.java)、[OrganizationSyncApiIT](../backend/src/test/java/jp/example/attendance/OrganizationSyncApiIT.java)。

## 送信選択・要求・結果

### 選択と要求

ZacAttendanceBatchService.runOnce()は一度の実行で、開始時に社員コードが確定した未送信・再試行対象をclaimし、複数行を1回のHTTP要求にまとめます。各行には確定済みのZAC社員コードと、保存済みcheckedAtをJSTで整形した元打刻日時を入れます。メールは送信時に再照合しません。

開発用クライアントは明示的なdevとzac-mockプロファイルでだけ有効です。模擬先はHTTP、127.0.0.1、明示ポートに限定され、設定が空・無効なら起動を拒否します。実ZAC送信APIのクライアントや10時スケジューラーはありません。

公開デモの送信契約は、このリポジトリ内だけで使う架空形式です。たとえば、社員コードとJSTオフセット付きの元打刻日時を、`attendance-sync-demo/v1`の一括要求に含めます。各行の応答は`accepted`、`already_present`、`rejected`で表し、既打刻と反映失敗を区別します。この契約に実サービスとの互換性はありません。

~~~json
{
  "contract": "attendance-sync-demo/v1",
  "batchKind": "FICTIONAL_OFFICE_CHECK_INS",
  "entries": [
    {
      "employeeCode": "DEMO-011",
      "checkedAtJst": "2026-01-08T09:00:00+09:00",
      "entryKind": "OFFICE_CHECK_IN"
    }
  ]
}
~~~

模擬応答も同じ架空契約で行単位に返します。たとえば既に対象日の記録がある場合、該当行は`already_present`となり、成功・反映失敗とは別に保存されます。

~~~json
{
  "contract": "attendance-sync-demo/v1",
  "recordCount": 1,
  "acceptedCount": 0,
  "alreadyPresentCount": 1,
  "rejectedCount": 0,
  "entries": [
    { "index": 0, "employeeCode": "DEMO-011", "outcome": "already_present" }
  ]
}
~~~

代表コード: [ZacAttendanceBatchService](../backend/src/main/java/jp/example/attendance/zacbatch/ZacAttendanceBatchService.java)、[ZacAttendanceBatchRepository](../backend/src/main/java/jp/example/attendance/zacbatch/ZacAttendanceBatchRepository.java)、[ZacAttendanceClient](../backend/src/main/java/jp/example/attendance/zacbatch/ZacAttendanceClient.java)。

### 保存状態

| 状態 | 意味 | 次回動作 |
|---|---|---|
| 社員コード未確定 | 出社打刻は履歴テーブルに保持。送信状態テーブルの行はまだ作られない | runの待機件数に数え、要求と再試行回数には含めない |
| pending | 社員コードが確定した送信状態行。送信前または送信前にスナップショットが変わった状態 | 次回実行でclaim対象。実送信失敗の試行回数はまだ増えていない |
| claimed / in_flight | 1回のバッチが行を確保・送信中 | 他の並行runOnceは同じ行を取得しない |
| succeeded | 模擬先の行成功 | 再送対象にしない |
| already_recorded | 模擬先が同日の記録済みを返した | 成功とは別に記録し、再送・上書きしない |
| retryable_failure | 行単位の反映失敗 | 実送信失敗として回数を増やし、5回未満だけ再試行 |
| retry_exhausted | 実送信失敗が5回に到達 | 自動再送を停止 |
| outcome_unknown | 要求後に応答を確定できない、形式を理解できない等 | 成功/未反映を断定せず、retryable_failureと区別。実ZACでの安全な再送条件は未検証 |
| not_submitted | claim後、送信直前に打刻・社員コードのスナップショットが変化 | 今回送信せず、状態を戻す |

5回上限は実際に再試行できる行エラーに適用します。社員コード未確定の待機は試行回数を消費しません。プロセス停止や応答不明を確定失敗として再送する挙動はありません。架空契約の応答形式はZacAttendanceClientTestとローカル模擬サーバーの契約です。実ZACの応答詳細は未確認です。

## 模擬送信の確認

PCデモでは「同期前に送信待ち → 同期後に過去分と当日分を一要求で送信 → 再実行で送信なし」を確認します。詳細手順・前回の件数は[起動・検証手順](run-and-validation.md)、統合テストは[ZacAttendanceBatchApiIT](../backend/src/test/java/jp/example/attendance/ZacAttendanceBatchApiIT.java)を参照してください。
