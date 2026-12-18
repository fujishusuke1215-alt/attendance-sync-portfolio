# 出社ノート｜ZACを開かずに、スマホで出社打刻

**職場のQRコードをスマートフォンで読み取ると、出社時刻が記録されます。** 出社のたびに勤怠管理サイトを開き、打刻画面を探す手間を省くWebアプリです。

会社の基幹システム「ZAC」で社員名簿・部署・勤怠を管理する職場を想定しています。出社ノートはZACから社員と部署の情報を取り込み、社員が記録した出社時刻をZACにまとめて送ります。

同じ仕組みを**社内イベントの出欠管理**にも使えます。勉強会などで専用のQRコードを読み取ると、その日の出席だけを記録します。出社の打刻には影響しません。

**[ブラウザーで試す（約2分）](https://attendance-sync-portfolio-demo.onrender.com/demo/start)**　·　[PCデモ](#pcデモ)　·　[設計資料](docs/README.md)　·　[テスト](#テスト)

アカウント登録もカメラも不要です。デモでは架空の社員、名簿、送信先を使います。実際のZACやMicrosoft Entra IDには接続しません。サーバーの休止後は、起動に1分以上かかる場合があります。

**使用技術**　Java 21 / Spring Boot / PostgreSQL / React / TypeScript

[![出社ノートの体験画面。新入社員の打刻、部署の出勤状況、社内イベントの出欠、管理者の操作を選べます](docs/images/demo-entry.png)](https://attendance-sync-portfolio-demo.onrender.com/demo/start)

## 入社初日、まだ名簿に名前がなかったら？

出社ノートがZACの社員名簿を取り込むのは月初の想定です。月の途中で入社した人も、初日から打刻できます。**社員番号が分かるまで待つのは、ZACへの送信だけです。**

[デモを開いて](https://attendance-sync-portfolio-demo.onrender.com/demo/start)、新入社員と管理者の両方を試してみてください。

| 操作 | 確認できること |
| --- | --- |
| 1. 「新入社員として打刻を試す」→「月別履歴を見る」 | QRコードを読み取ったときと同じように、出社時刻が本人の履歴に残ります。 |
| 2. 「管理者に切り替える」→「前日の打刻を追加」→「打刻を送る」 | 2日分とも社員番号が分からないので、**保留2件、送信0件**です。送信失敗には数えません。 |
| 3. 「社員名簿を取り込む」→「打刻を送る」 | 新入社員の社員番号が分かり、前日分と当日分が元の打刻日時で届きます。**送信2件、受け付け済み2件**です。 |
| 4. もう一度「打刻を送る」→「新入社員に切り替えて履歴を見る」 | **追加送信は0件**です。履歴の時刻を最初の打刻と比べてください。 |

前日が先月なら「前の月」で確認できます。前日分の追加は、2日分を一度に試すためのデモ専用の操作です。

<details>
<summary>スマートフォンで開く・前回の続きから試す・最初からやり直す</summary>

[![スマートフォンでデモの入口を開くQRコード](frontend/public/demo-start.png)](https://attendance-sync-portfolio-demo.onrender.com/demo/start)

このQRコードはデモの入口です。開くだけで打刻されることはありません。PCとスマートフォンでは、それぞれ別のデータで体験できます。

同じブラウザーではタブ間で社員の選択を共有します。最初に開いてから最長24時間は、タブを閉じても続きから試せます。やり直す場合は画面下部の「デモの保存期間とリセット」→「デモを初期状態に戻す」を選びます。確認すると、そのブラウザーで試した記録が消え、発行したQRコードも使えなくなります。

[画面ごとの操作方法](docs/screens-and-flows.md) · [ブラウザーごとのデータ分離](docs/data-model.md#ブラウザーごとのデータ分離)

</details>

## 役割ごとにできること

| 利用者 | 主な機能 |
| --- | --- |
| 社員 | 出社用のQRコードで打刻し、今日の出社時刻と月別の履歴を確認します。同じ日に読み直しても最初の時刻が残ります。 |
| マネージャー | 担当部署の出勤状況を確認し、打刻とビルへの入館記録を比較できます。選んだ日のイベント出席も、担当部署の社員に限って確認できます。 |
| イベント担当者 | 部署を問わず、開催日ごとの出席者を確認できます。欠席者も含む出欠表を、指定した日またはシリーズ全日程のCSVで保存できます。 |
| 管理者 | 社員名簿の取り込み、打刻の送信、閲覧権限の設定と操作履歴の確認、入館記録の取り込みを行います。出社用とイベント用のQRコードを発行し、印刷用の画像も作成できます。 |

管理者でも、閲覧を許可された部署以外の出勤状況は見られません。[利用者と権限](docs/system-overview.md#利用者と権限)で、役割を兼ねた場合の扱いも確認できます。

## 設計の見どころ

### 1. 名簿に載る前の打刻を本人に引き継ぐ

会社のアカウントを、テナントIDとオブジェクトIDの組み合わせで識別します。古い名簿に同じメールアドレスが残っていても、その社員には紐付けません。次の完全な名簿で社員とアカウントが一対一に照合できたときに履歴を引き継ぎます。

[設計](docs/organization-sync-and-delivery.md#本人の識別と履歴の紐付け) · [本人識別](backend/src/main/java/jp/example/attendance/identity/ExternalIdentityRegistry.java) · [同期](backend/src/main/java/jp/example/attendance/organization/OrganizationSyncService.java) · [統合テスト](backend/src/test/java/jp/example/attendance/PendingIdentityApiIT.java)

### 2. 異動や兼務があっても、担当する社員だけを表示する

法人営業部長は東日本営業課と西日本営業課の両方を、東日本営業課長は自分の課を確認できます。役職と所属で決まる範囲と管理者が個別に追加した範囲を分け、出勤管理と入館照合で同じ判定を使います。

[権限表](docs/system-overview.md#利用者と権限) · [範囲判定](backend/src/main/java/jp/example/attendance/team/OrganizationRepository.java) · [同期テスト](backend/src/test/java/jp/example/attendance/OrganizationSyncApiIT.java)

### 3. 送らなかった打刻と、送った後で結果が分からない打刻を区別する

社員番号が分からない間は送信を待ちます。送信済みの打刻や、送信先に記録がある打刻は送り直しません。再試行できる失敗は5回で止め、応答が途切れて結果が分からない場合は重複を防ぐため自動再送を止めます。

[状態と再送条件](docs/organization-sync-and-delivery.md#保存状態) · [送信処理](backend/src/main/java/jp/example/attendance/zacbatch/ZacAttendanceBatchService.java) · [送信テスト](backend/src/test/java/jp/example/attendance/ZacAttendanceBatchApiIT.java)

## PCデモ

手元のPCで、ブラウザー操作から送信先が受け取った内容の検査まで自動で実行できます。ブラウザーで公開デモを試すだけなら、この準備は不要です。

WindowsでJava 21、Maven、Node.js 22.12以上、npm、Docker Desktop、Microsoft Edgeを用意します。Docker Desktopを起動し、初回は `docker pull postgres:17.12` でテスト用のイメージを取得してください。

リポジトリのルートで以下を実行します。

~~~powershell
mvn -f backend/pom.xml -DskipTests clean package
npm --prefix frontend ci
npm --prefix frontend run build
npm --prefix frontend run demo:pc
~~~

PlaywrightがEdgeで打刻と名簿の取り込みを操作します。PC内だけで動くテスト用の送信先で、2日分の社員番号と打刻日時を1回の通信で受け取り、再実行では追加送信がないことを確認します。結果は端末に表示され、プレビュー、送信先、使い捨てのPostgreSQLは終了時に自動で停止します。

[PCで画面と端末を自分で操作する場合](docs/run-and-validation.md#pcで画面と端末を自分で操作する場合) · [ブラウザー版とPC版の違い](docs/screens-and-flows.md#pcプレビューとの違い)

## 設計資料

[設計資料の目次](docs/README.md)から、要件・権限、構成図、データモデル、API、画面、名簿の取り込みと打刻の送信、起動・検証手順をたどれます。各資料から対応するコードとテストを開けます。

## テスト

Javaの単体テスト、PostgreSQLを使う統合テスト、Playwrightによる画面テストを用意しています。[実行環境と検証結果](docs/run-and-validation.md#実行結果の読み方)には、各テストで確認できる範囲をまとめました。

上の[PCデモ](#pcデモ)と同じツールとPostgreSQLのイメージを使います。Docker Desktopを起動し、PowerShell 7.2以上で順番に実行してください。

~~~powershell
mvn -f backend/pom.xml -DskipTests clean package
pwsh backend/scripts/test-postgres.ps1
npm --prefix frontend ci
npm --prefix frontend run format:check
npm --prefix frontend run typecheck
npm --prefix frontend run build
npm --prefix frontend run test:e2e
pwsh backend/scripts/test-public-demo.ps1
npm --prefix frontend run demo:pc
~~~

テストには毎回、空の使い捨てDBを作ります。以前の開発用DBとは初期データが異なる場合があります。既存のDBは流用せず、Flywayの履歴も変更しないでください。
