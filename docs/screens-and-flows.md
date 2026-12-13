# 画面・操作フロー

## 画面一覧

| 画面 | 利用者 | 主な操作・表示 |
|---|---|---|
| 今日の出社 | 有効社員・連携待ち | QR受付結果、JST当日の状態、初回打刻時刻 |
| 月別履歴 | 有効社員・連携待ち | 自分の月別出社記録 |
| 出欠管理 > 出勤管理 | 部署範囲を持つ利用者 | 日付、担当メンバーの出社、選択日のイベント出席 |
| 出欠管理 > イベント管理 | イベント担当者 | シリーズ・開催回・対象日、出席者、個別/全日程CSV |
| 権限管理 | 管理者 | 管理者・イベント担当者・部署閲覧範囲、監査 |
| 出社打刻用QR | 管理者 | QRの状態確認、発行・更新、掲示画像、印刷デザイン |
| イベント作成・QR管理 | 管理者 | シリーズ/開催回の作成・編集・非表示/復元、QR、印刷導線 |
| 入館照合 | 管理者はCSV取込、部署範囲利用者は照合 | CSV取込履歴、社員・JST日別の比較結果 |

Reactの画面とAPI通信はfrontend/srcにあり、レイアウト・表示を担当します。認可、対象日の判定、QR・CSVの業務可否はバックエンド側が最終判断します。

## QRを先に開いてから本人確認

~~~mermaid
sequenceDiagram
  actor Person as 利用者
  participant Camera as 標準カメラ/QRリンク
  participant UI as React開発プレビュー
  participant API as Spring Boot
  participant DB as PostgreSQL
  Person->>Camera: 掲示QRを開く
  Camera->>UI: 用途・QR情報を含むURL
  UI->>Person: 架空社員を選択（疑似ログイン）
  UI->>API: 本人BearerとQR情報で受付要求
  API->>DB: 本人・QR・JST日・重複を検証して保存
  DB-->>API: 初回時刻または同日の既存時刻
  API-->>UI: 受付結果
  UI-->>Person: 初回/受付済み/読み直し案内
~~~

通常の今日画面・履歴画面を開いただけでは打刻しません。QRがログイン前に開かれても本人選択後に用途を維持し、サーバーで本人を確定します。出社QRとイベントQRは別用途・別APIです。イベント出席を出社打刻として保存しません。

実装根拠: [App.tsx](../frontend/src/App.tsx)、[useQrCheckIn.ts](../frontend/src/checkin/useQrCheckIn.ts)、[CheckInController](../backend/src/main/java/jp/example/attendance/checkin/CheckInController.java)、[EventAttendanceController](../backend/src/main/java/jp/example/attendance/eventqr/EventAttendanceController.java)。

## 出欠管理の使い分け

- 出勤管理APIは、親部署から子孫部署までの割当を使い、担当社員の出勤と選択日だけのイベント出席を返します。
- イベント管理APIは、明示的なイベント担当者割当を使って全社の出席者を返します。欠席者は画面一覧に出しません。
- CSVはイベント担当者だけが取得でき、出力時点で有効な社員を対象に出席・欠席の双方を出します。過去時点の在籍名簿を再現するものではありません。
- 管理者権限は上記の閲覧範囲を拡張しません。兼務者は出勤管理とイベント管理の両方を使えますが、各APIが別々に範囲を適用します。

## 管理者の画面

イベント作成・QR管理はシリーズ選択、開催回一覧、選択回の詳細の3ペインです。狭幅では順番に開き、一覧へ戻ります。実QR画像は選択回の詳細にだけ表示し、QR状態のGETでは発行・更新しません。管理者の権限変更・同期・印刷APIは本人向けLANプレビューから中継されません。

## 確認環境の区別

| 確認 | このリポジトリでの根拠 |
|---|---|
| PCデモ | READMEのdemo:pc。Edge/Playwrightで疑似ログイン、保留、同期、模擬送信を再実行 |
| 狭幅ブラウザー | Playwrightで320px、360px、390px等の幅を設定。狭幅での画面収まりと段階ナビを確認 |
| スマートフォン実機 | PCデモやPlaywrightのモバイルviewportとは別扱い。今回の資料更新では実機操作を再実施していないため、今回の検証結果には含めない |

関連テスト: [check-in.spec.ts](../frontend/e2e/check-in.spec.ts)、[event-qr-grid.spec.ts](../frontend/e2e/event-qr-grid.spec.ts)、[event-attendance-view.spec.ts](../frontend/e2e/event-attendance-view.spec.ts)、[access-log.spec.ts](../frontend/e2e/access-log.spec.ts)。
