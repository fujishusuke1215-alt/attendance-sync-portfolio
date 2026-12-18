# 社員名簿の取り込みと打刻の送信

出社ノートと会社の基幹システム「ZAC」の間では、2種類のデータが反対方向に動きます。

- **ZACから出社ノートへ**　社員、部署、役職、所属の名簿を取り込みます。ここでいう「組織同期」は、名簿に合わせて出社ノートの社員情報と閲覧範囲を更新する処理です。
- **出社ノートからZACへ**　社員番号と出社の打刻日時をまとめて送ります。画面の「社員番号」は、実装上の社員コードを指します。イベントの出席は送りません。

名簿は月初の取り込みを想定しています。社員番号が分かる前でも、本人が打刻した時刻はそのまま残せます。ブラウザー版ではアプリ内、PC版では同じPC上のHTTPサーバーがZACの代わりに打刻を受け取ります。以下ではこの送信先を「模擬ZAC」と呼びます。会社のアカウントも架空で、外部接続や定期実行はありません。

## 入社初日の打刻が送信先に届くまで

~~~mermaid
sequenceDiagram
  actor NewHire as 新入社員
  actor Admin as 同期管理者
  participant API as Java API
  participant DB as PostgreSQL
  participant Batch as 送信処理
  actor Operator as 送信実行者
  participant Mock as 模擬ZAC
  NewHire->>API: 出社QRを開き、架空IDでログイン
  API->>DB: 未登録なら<br/>連携待ちIDを作成
  API->>DB: 本人・JST日ごとに<br/>初回時刻を保存
  API-->>NewHire: 当日の出社時刻
  Admin->>API: 比較用の前日分を用意
  API->>DB: 連携待ちと当日分を<br/>確認して追加
  Operator->>Batch: 初回実行
  Batch->>DB: コード未確定<br/>2件を保留
  Note over DB,Batch: 送信状態行なし、試行0回
  Batch-->>Operator: 送信0件
  Admin->>API: 架空の完全名簿で同期
  API->>DB: 一対一を確認<br/>組織・権限・リンク・<br/>履歴を一括確定
  NewHire->>API: 本人履歴を開く
  API->>DB: 社員IDで照会
  API-->>NewHire: 同期前と同じ時刻
  Operator->>Batch: 同期後に実行
  Batch->>DB: 送信状態を作成<br/>対象を確保
  Batch->>DB: 社員コードと<br/>元の時刻を再確認
  Batch->>Mock: 2行を1要求で送信
  Mock-->>Batch: 行別の応答
  Batch->>DB: 結果・試行回数を保存
  Operator->>Batch: もう一度実行
  Batch-->>Operator: 追加送信0件
~~~

新入社員が本人の履歴を確認し、管理者が組織を同期します。模擬バッチは、ブラウザーデモでは管理者が画面から、PCデモでは開発者がコマンドから実行します。社員コードが未確定の間は打刻履歴だけを保持し、社員コードの確定後に初めて送信対象に選んだときに送信状態を作ります。

上図の前日分は公開デモ用の比較操作です。[前日打刻の準備](../backend/src/main/java/jp/example/attendance/demo/DemoPendingCheckInSeeder.java) は権限割当の共有ロックを取って管理者を再確認し、同じトランザクション内で組織ロックを取ります。同期が先に確定していれば連携済みの旧IDには追加しません。前日分が既にあれば保存済みの時刻を返します。PC自動デモではプレビューが過去分の架空データを用意します。[年初と同期・解除の競合試験](../backend/src/test/java/jp/example/attendance/demo/DemoWorkspaceIT.java)

## 本人の識別と履歴の紐付け

1. 外部IDはtenantId + objectIdの一意キーです。登録済み外部IDは既存リンクを解決します。
2. 未登録IDは、ログイン時にZAC名簿のメールだけで社員へ直接リンクしません。ZAC連携待ちとして別の内部IDを作り、出社打刻と自分の履歴だけを許します。
3. 組織同期時に、認証時点でサーバーが保持した正規化メールと、有効社員の完全スナップショット上のメールがそれぞれ一意で、他の外部IDリンクと衝突しない場合に限り紐付けます。欠落・重複・候補なし・既存リンク競合は保留します。ブラウザー入力は照合に使いません。
4. 正式社員レコードがなければpending内部IDを再利用します。既に正式社員がいる場合は、その社員IDへ外部IDをリンクして出社ノートの打刻履歴を統合します。
5. 同一JST日に両IDの出社打刻がある場合は早い時刻を残します。統合件数を同期結果に含めます。元の打刻日時を再生成しません。
6. ZAC連携待ち利用者はイベント受付・他社員の閲覧・管理者/イベント担当者権限を持たず、社員一覧・入館照合・イベントCSVの対象に入りません。無効外部IDは同じ外部IDでpendingとして作り直せません。

実装: [ExternalIdentityRegistry](../backend/src/main/java/jp/example/attendance/identity/ExternalIdentityRegistry.java)、[OrganizationSyncService](../backend/src/main/java/jp/example/attendance/organization/OrganizationSyncService.java)、[CheckInRepository](../backend/src/main/java/jp/example/attendance/checkin/CheckInRepository.java)。テスト: [PendingIdentityApiIT](../backend/src/test/java/jp/example/attendance/PendingIdentityApiIT.java)、[pending-identity.spec.ts](../frontend/e2e/pending-identity.spec.ts)。

## 同期の原子性・権限

OrganizationSyncServiceはトランザクション内で完全スナップショットを検証し、部署、社員、所属、自動閲覧範囲、外部ID紐付け、履歴統合を更新します。途中の例外や入力不備は全体をロールバックします。

管理者権限変更と同期は共通の管理者割当ロックを先に取り、組織同期と外部ID更新を直列化します。同期で最後の有効な管理者を無効化しようとした場合は変更を拒否します。

自動範囲は本部長・部長・課長の役職と所属から再計算し、条件を外れた部署分を解除します。手動部署割当は別テーブルで維持します。子孫部署の展開はteamの再帰範囲判定を出勤管理・入館照合で共用します。役職から管理者やイベント担当者権限を付与しません。

無効化時は運用権限と手動の閲覧割当を解除します。同一社員コードで再有効化しても手動権限は復帰させません。所属が不明なら従来の所属を保ち、明示的な空なら解除します。無効になった部署の所属解除も同期結果の件数に含めます。コード変更をメールだけで同一人物と判断しません。

根拠は [OrganizationSyncService](../backend/src/main/java/jp/example/attendance/organization/OrganizationSyncService.java)、[OrganizationRepository](../backend/src/main/java/jp/example/attendance/team/OrganizationRepository.java)、[PermissionService](../backend/src/main/java/jp/example/attendance/admin/PermissionService.java)、[OrganizationSyncApiIT](../backend/src/test/java/jp/example/attendance/OrganizationSyncApiIT.java)。

## 送信選択・要求・結果

### 選択と要求

ZacAttendanceBatchService.runOnce()は一度の実行で、開始時に社員コードが確定した未送信・再試行対象をclaimし、複数行を1回のHTTP要求にまとめます。各行には確定済みのZAC社員コードと、保存済みcheckedAtをJSTで整形した元打刻日時を入れます。メールは送信時に再照合しません。

PCデモでは `dev` と `zac-mock` を併用します。`public-demo` ではJavaプロセス内に模擬受信先を起動します。いずれもループバック宛ての架空契約を使います。実ZACへの送信と朝10時の定期起動は未実装です。

組織の同期・本人の紐付け・送信対象の選択には [共通のロック](../backend/src/main/java/jp/example/attendance/identity/OrganizationSnapshotLock.java) を使います。送信バッチの二重起動は [実行単位のロック](../backend/src/main/java/jp/example/attendance/zacbatch/ZacAttendanceBatchLock.java) で防ぎます。どちらも現在のデータベーススキーマをキーに含め、別の利用者のデモ領域と区別します。

1. 組織ロックを取ってから、前回の中断分を整理し、今回の対象を確保していったんコミットします。後から入った打刻は次回に回します。
2. 対象がある場合は次のトランザクションで組織ロックを再取得してから打刻行をロックします。同期と同じ順序にして、互いに相手のロックを待つ状況を防ぎます。社員コード・打刻時刻が確保時から変わった行は今回の送信を見送ります。
3. 残りを一要求でループバックの模擬先に送り、結果を保存します。送信中も同じ領域の名簿同期などが待つため、長時間応答しない外部サービスにそのまま適用する設計ではありません。
4. 対象の確保と送信には、実行用ロックを持つ同じDB接続を再利用します。実行ごとに別の接続を待ち続けるのを避けます。[接続1本での実行と領域別ロックの試験](../backend/src/test/java/jp/example/attendance/zacbatch/ZacAttendanceBatchLockIT.java)

日付の基準は受付時のJSTです。12月31日と1月1日にそれぞれ受け付けた2件は、同期後に送る場合も各日の日時を維持します。週末・休日を送信対象から除く条件はありません。入館照合の休日判定はここには適用しません。

公開デモの送信契約は、このリポジトリ内だけで使う架空形式です。たとえば、社員コードとJSTオフセット付きの元打刻日時を、`attendance-sync-demo/v1`の一括要求に含めます。クライアントは行ごとの `accepted`、`already_present`、`rejected` を区別します。この契約に実サービスとの互換性はありません。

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

[ブラウザー版の模擬先](../backend/src/main/java/jp/example/attendance/zacbatch/PublicDemoZacMockServer.java) と [PC版の模擬先](../frontend/preview/zac-mock.mjs) は、形式を満たす行をすべて `accepted` として返します。再実行で追加送信を防ぐのは、送信元に保存した行ごとの結果です。

以下は[統合テストの応答を指定できる模擬先](../backend/src/test/java/jp/example/attendance/ZacAttendanceBatchApiIT.java)で確認する既打刻の例です。該当行は `already_present` と返り、成功や反映失敗とは別に保存されます。部分失敗・5回上限・結果不明も統合テストで確認します。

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
| pending | 社員コード確定後の初回送信待ち、または打刻の変更で再び送信待ちになった行 | 試行回数が5回未満なら次回の対象。履歴統合前の試行回数を引き継ぐ |
| claimed / in_flight | 1回のバッチが行を確保・送信中 | 他の並行runOnceは同じ行を取得しない |
| succeeded | 模擬先が打刻を受け付けた | 同じ打刻は再送しない |
| already_recorded | 模擬先に同日の記録があった | 成功と区別し、同じ打刻は再送しない。既存記録は上書きしない |
| retryable_failure | 行単位の反映失敗 | 実送信失敗として回数を増やし、5回未満だけ再試行 |
| retry_exhausted | 5回目の送信で行単位の反映に失敗 | 自動再送を停止 |
| outcome_unknown | 要求後に応答を確定できない、形式を理解できない等 | 成功/未反映を断定せず、retryable_failureと区別。実ZACでの安全な再送条件は未検証 |
| not_submitted | claim後、送信直前に打刻・社員コードのスナップショットが変化 | 今回送信せず、状態を戻す |

社員・JST日ごとに試行回数が5に達すると、自動再送を止めます。社員コード未確定の待機は試行回数を消費しません。プロセス停止や応答不明で結果が確定できない行は自動再送しません。実ZACの応答詳細は未確認です。

### 結果を確認できなかった場合

- ブラウザーだけが応答を失った場合は「最新の送信結果を確認」でGETを行います。別タブでの実行も含む直近1回の集計です。画面の「送信」は、今回の要求に含めた打刻の件数です。打刻ごとの累計試行回数はDBで管理します。
- 模擬先から有効な応答を得られなければ行を `outcome_unknown` として保留します。模擬先の受信後、結果をDBに保存する前に停止した場合、確保済みの実行は `running` のまま残り得ます。次の実行が中断行を結果不明として確定し、再送を防ぎます。この場合、保存された試行回数から実受信数を推定できません。
- 最新の実行が送信0件でも、過去の不確定行が解消したとは限りません。旧実行の明細はDBに残ります。[行と実行の更新](../backend/src/main/java/jp/example/attendance/zacbatch/ZacAttendanceBatchRepository.java) · [障害・競合・日付境界の試験](../backend/src/test/java/jp/example/attendance/ZacAttendanceBatchApiIT.java)

### 送信後に、より早い打刻が見つかった場合

名簿同期で同日の連携待ち打刻を統合すると、本人履歴には最も早い時刻が残ります。`succeeded` または `already_recorded` の行で送信時と打刻時刻が変わり、試行回数が5回未満なら、次回のバッチでその時刻を送信します。模擬先から既打刻と返った場合も上書きはしません。

5回目に成功または既打刻となった行は、その結果を保持します。旧版で5回到達後に `pending` に戻った行も選択から外し、他の社員の打刻は送信します。[履歴統合と上限の回帰テスト](../backend/src/test/java/jp/example/attendance/ZacAttendanceBatchApiIT.java)

## 打刻を二重に送らないことを確かめる

PCデモでは、社員番号が分かるまで2件の打刻が保留になり、名簿を取り込んだ後に2件が一度に届くことを確認します。もう一度実行しても、同じ打刻が届くことはありません。手順・検証結果は[起動・検証手順](run-and-validation.md)、統合テストは[ZacAttendanceBatchApiIT](../backend/src/test/java/jp/example/attendance/ZacAttendanceBatchApiIT.java)を参照してください。
