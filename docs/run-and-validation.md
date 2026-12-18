# 起動・検証手順

[公開デモ](https://attendance-sync-portfolio-demo.onrender.com/demo/start)はブラウザーだけで試せます。ここからは、手元のPCで打刻から送信までを再現し、送信先が受け取った内容やDBに残る記録も確認したい人向けの手順です。テストごとに空のPostgreSQLを用意するため、既存のDBや会社のアカウントは使いません。

## 必要なツール

- Java 21、Maven
- Node.js 22.12以上、npm
- Docker DesktopとPostgreSQL 17.12のDockerイメージ
- PCデモ用Microsoft Edge
- PostgreSQLテストスクリプト実行用PowerShell 7.2以上

## PCデモ

Docker Desktopを起動します。初回は `docker pull postgres:17.12` でイメージを取得してください。プレビュー起動時は `--pull never` を指定し、手元にあるイメージだけを使います。次のコマンドはリポジトリのルートで実行します。

~~~powershell
mvn -f backend/pom.xml -DskipTests clean package
npm --prefix frontend ci
npm --prefix frontend run build
npm --prefix frontend run demo:pc
~~~

`demo:pc` は使い捨てDB、Spring Boot、開発プレビュー、PC内だけで動くテスト用の送信先を起動します。Playwrightによる操作が終わると、起動した一時環境を停止します。依存ツールの取得にネットワーク接続が必要な場合がありますが、アプリは実Entra ID・実ZACへ接続しません。

送信先はZACの代わりに打刻を受け取るテスト用のプログラムです。このデモ専用の形式 `attendance-sync-demo/v1` を使います。`entries` 配列に `employeeCode`、`checkedAtJst`、`entryKind` を入れて送り、受け付けた行ごとに `accepted` が返ります。送信先に打刻がすでにある場合や登録に失敗する場合は[統合テスト専用の応答](organization-sync-and-delivery.md#選択と要求)で確認します。実サービスのAPIとの互換性はありません。

次の流れを自動で確認します。

1. QRを先に開き、架空の新入社員を選んで出社打刻する。
2. 本人の月別履歴に最初の日時が出る。
3. 過去分として2024年1月8日9時（JST）の架空打刻を1件追加する。同期前のバッチは社員コード未確定の2件を保留し、試行回数を増やさない。
4. 架空組織を同期すると本人履歴が維持され、社員コードが確定する。
5. 過去分と当日分が模擬ZACの1要求に含まれる。
6. もう一度実行しても成功済み行は再送されない。

### PCで画面と端末を自分で操作する場合

上のパッケージ作成・`npm ci`・ビルドを済ませてから、リポジトリのルートで次を実行します。自動デモとは別の空DBで始まります。

~~~powershell
npm --prefix frontend run preview -- --zac-mock
~~~

1. 端末の `Desktop demo` に表示されたローカルURLを自分のPCで開きます。URLには一時接続キーがあります。共有や記録はしないでください。
2. 「管理者」→「出社打刻用QR」→「QRを初回発行」→「このPCで架空の新入社員としてQRを開く」と進みます。新しいタブで打刻され、元タブも同じ社員に切り替わります。「月別履歴」で時刻を確認します。
3. 同じ端末で `seed-past`、続いて `batch` を1行ずつ入力します。固定の過去分と当日分が保留になり、`waitingForMemberCode=2`、`selected=0`、記録した試行回数0、模擬先の受信なしを確認します。
4. 画面の「社員を切り替える」→「管理者」→「権限管理」→「社員名簿の取り込み」→「社員名簿を取り込む」と進みます。社員番号と結び付けたアカウントが1件になったことを確認します。
5. 端末で `batch` を実行し、模擬先が元の日時を含む2行を1要求で受け取ったことを確認します。完了を待って再度 `batch` を実行すると追加送信は0件で、累計試行は2回のままです。架空の新入社員に戻り、本人履歴と最初の時刻を比べます。
6. 端末で `stop` を入力し、`Preview stopped.` が表示されたら終了です。既定の制限時間は15分です。

[公開ブラウザーデモ](screens-and-flows.md#名簿同期の前後を比べる)では、新入社員として打刻した後、管理者の「ZAC連携」画面で前日分の追加、名簿の取り込み、打刻の送信を試せます。PCで手動操作する場合は、画面で打刻と名簿の取り込みを行い、端末で過去分の追加と送信を実行します。固定日を使うのはPC用の比較データだけです。

## Java・PostgreSQL統合テスト

~~~powershell
mvn -f backend/pom.xml -DskipTests clean package
pwsh backend/scripts/test-postgres.ps1
~~~

test-postgres.ps1は新しいランダム名・パスワードのPostgreSQLコンテナを起動し、loopbackだけに公開します。空DBへFlyway migrationとdev seedを適用し、Java単体・統合テスト終了後に使い捨てコンテナを停止します。別の開発DBへ接続しません。

## フロントエンド・Playwright

~~~powershell
npm --prefix frontend ci
npm --prefix frontend run format:check
npm --prefix frontend run typecheck
npm --prefix frontend run build
npm --prefix frontend run test:e2e
~~~

通常のtest:e2eは出社QR、連携待ち、イベント、範囲、管理権限、入館照合等を実行し、PC専用ZAC送信デモはスキップします。PC専用の1件はdemo:pcで個別に実行します。狭幅テストはブラウザーのviewportを320px、360px、390px等に設定します。物理スマートフォン・標準カメラの確認とは区別してください。

## 公開ブラウザーデモのローカル検証

Javaのパッケージとフロントエンドのビルドが完了したら、次のコマンドを実行します。

~~~powershell
pwsh backend/scripts/test-public-demo.ps1
~~~

[検証スクリプト](../backend/scripts/test-public-demo.ps1) は使い捨てのPostgreSQLと `public-demo` のJavaプロセスを起動します。開始操作の前に出社QRが未発行であることをAPIで確認します。[専用のPlaywrightテスト](../frontend/e2e/public-demo) では、固定入口と静的開始QR、領域の作成・再開・リセット、狭幅での空状態、社員別の打刻、同期前後の模擬送信、イベント出席・CSV、入館照合4区分、部署範囲、背景付きQR印刷、別ブラウザー分離を検証します。[各テストの準備と片付け](../frontend/e2e/public-demo/workspace.ts)はローカルの使い捨てサーバーに限定し、テストごとにブラウザー専用のデータ領域を解放します。公開先のDB接続情報は使いません。スクリプトは終了時にアプリ・DBコンテナを停止し、環境変数を元に戻します。

静的QR画像は `frontend/public/demo-start.png` です。読み取り先はREADMEのリンクと同じ `https://attendance-sync-portfolio-demo.onrender.com/demo/start` で、QR自体に社員ID・Cookie・打刻トークンは含みません。デコード検証は公開デモのPlaywrightで行います。

### ブラウザーごとのデータを分離する接続条件

`public-demo` では、HikariCPが借りた接続を返すまで同じPostgreSQLセッションが続く必要があります。Neonでは **Direct（直接接続）** を使い、トランザクションごとに接続が変わる経路は使いません。アプリ内のHikariCPは有効なままです。

- 利用者のスキーマを [JDBC接続に設定](../backend/src/main/java/jp/example/attendance/demo/WorkspaceSchemaDataSource.java) します。[送信中の二重起動防止](../backend/src/main/java/jp/example/attendance/zacbatch/ZacAttendanceBatchLock.java) も同一セッションでのロック取得と解放に依存します。
- 既知のプール用ホスト名を検出した場合は接続先を表示せず起動を拒否します。[設定テスト](../backend/src/test/java/jp/example/attendance/demo/WorkspaceSchemaDataSourceTest.java) では架空のホスト名を使います。独自ドメインや中継先の動作は名前だけで判別できないため、環境側でも接続方式を確認してください。
- [別ブラウザーの並行読取](../frontend/e2e/public-demo/session.spec.ts) では両方で同じ架空の新入社員を選び、片方だけで打刻します。本人情報・当日状態・月別履歴を同時に取得し、応答の成功に加え、片方にだけ初回時刻があることを検証します。

### Dockerイメージの検証

ローカルのDockerエンジンで実行します。`npm ci` 済みのフロントエンドとEdgeは、ホスト側でPlaywrightを実行するために必要です。例のタグが既にある場合は未使用のタグを使います。

~~~powershell
docker build -t attendance-local-check .
pwsh backend/scripts/test-public-demo.ps1 -AppImage attendance-local-check
~~~

[Dockerfile](../Dockerfile) の実行ステージでは非特権ユーザーが静的ファイル入りのJARを起動します。検証スクリプトは専用ネットワークにDBとアプリを作り、アプリのポートだけをループバックに割り当てます。終了時には両コンテナと専用ネットワークが停止・削除されます。この手順で作ったイメージも不要になれば、作成に使ったタグを指定して `docker image rm attendance-local-check` で片付けられます。

## 実行結果の読み方

2026年12月18日のローカル検証です。Java 21、Maven 3.9.12、Node.js 22.23.5、npm 10.9.9、PowerShell 7、Edge、使い捨てPostgreSQL 17.12で確認しました。表の件数は使い捨てDBを使った自動テストです。公開URLからの動作確認は含めていません。

| 検証範囲 | 結果と確認内容 |
| --- | --- |
| Java単体 | 37件合格。起動モード別の社員対応、DB接続方式の検査、不正な送信元、入館CSVの日時検証など |
| PostgreSQL統合 | 144件合格。空DB、初期化方式の比較・失敗時の再試行、旧版の架空データ、年初・月初、同時操作、権限とトランザクションの取消 |
| Playwright通常 | 57件合格。PC専用1件を除外し、次の手順で別途実行 |
| PC自動デモ | 1件合格。模擬先が受けた1要求2行の社員コードと元のJST打刻時刻を確認。再実行で送信・累計試行の増加なし |
| ブラウザーデモ | 29件合格。JAR起動とDockerイメージで同じ条件を検証。ヘルス応答・入口・準備中の操作制限・JS・CSS・SVG・PNGの配信と固定QRの復号も確認 |
| 整形・ビルド | Java 137ファイルのSpotless、`npm ci`、Prettier、型チェック、Viteビルドに成功 |

同日、公開URLをログインしていない2つのブラウザー環境で確認しました。片方で新入社員の打刻、名簿を取り込む前の保留2件・送信0件、取り込んだ後の受け付け済み2件、再実行0件と初回時刻の維持を確認しました。もう片方では同じ架空社員が連携待ちのままで、打刻・QR発行・送信・権限変更が混ざらないことを確認しました。確認後は各ブラウザーで検証用の領域を終了しています。

### 結果を確認するポイント

- **初回の準備**　[通常のFlyway適用と比較](../backend/src/test/java/jp/example/attendance/demo/DemoWorkspaceIT.java)し、テーブル定義・制約・索引・関数と、社員・部署・所属・運用権限・閲覧割当を照合します。日付によって変わる架空データの件数は同じJST日に比較します。領域の準備中に日が変わった場合や、利用開始直前にDB更新が失敗した場合も試験します。

- **同期と送信**　連携待ち本人のDB行だけを対象に、保留2件・送信状態0件・試行0回を確認します。同期後は同一実行で2件が各1回成功し、再実行後も同じです。APIが返したJST日付、DBの元の2時刻、送信状態が記録した打刻時刻をマイクロ秒単位で照合します。
- **再開と別タブ**　別ブラウザーは独立した領域を持ちます。同じブラウザーでは選択社員が変わったら以前の画面を閉じ、受付後には当日状態・履歴の表示を更新します。リセット後の旧QRは受け付けません。応答喪失時は再送の前に状態を確認します。
- **月替わりと入館**　当月・前月を比べる履歴、月初の前日打刻、品質保証部と営業部の違い、兼務者の範囲、入館CSVの再取込前後の4区分を確認します。固定日時の試験は[公開用データのテスト](../backend/src/test/java/jp/example/attendance/demo/PublicDemoSeedIT.java)にあります。
- **画面と操作**　PCと360px・390px幅で入口から本人履歴、管理者への切替、送信までを確認します。名簿同期後の打刻時刻、管理者の自己解除後の操作制限、社員切替の応答が途切れた場合も検証します。キーボードの本文スキップ、狭幅の並べ替え、印刷設定の保存拒否とPNGの読取も検証します。物理端末のカメラと紙の読み取りは別途確認が必要です。

## 現在未実装の外部運用

- 実Entra IDのOIDC/OAuth認証、実テナント検証
- 実ZACへの接続と本番応答形式の適合確認
- 朝10時の定期起動、Slack通知、運用者向け再処理
- 実組織名簿を使った月次運用、実カードシステムからの入館CSV連携
- 実プリンター・印刷物での読取確認

デモで扱うのは架空データだけです。実際の社員情報、入館履歴、社内画像は使わないでください。
