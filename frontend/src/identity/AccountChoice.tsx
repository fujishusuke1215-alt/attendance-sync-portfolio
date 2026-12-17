import { Failure } from "../Failure";
import { employees, type Employee } from "./demoAccounts";

export type DemoStartView = "today" | "attendance" | "permissions";

export function AccountChoice({
  qrScope,
  publicDemo,
  busy,
  select,
  startOfficeCheckIn,
  startingOffice,
  experienceError,
}: {
  qrScope: "office" | "event" | null;
  publicDemo: boolean;
  busy: boolean;
  select: (employee: Employee, view?: DemoStartView) => Promise<void>;
  startOfficeCheckIn: () => void;
  startingOffice: boolean;
  experienceError?: string;
}) {
  return (
    <section
      className="card intro demo-entry"
      aria-labelledby="demo-entry-title"
    >
      {qrScope && <span className="tag tag-quiet">QRから開いています</span>}
      <h1 id="demo-entry-title">
        {qrScope ? "利用する社員を選ぶ" : "出社ノートを試す"}
      </h1>
      <p>
        {qrScope === "event"
          ? "社員を選ぶと、疑似ログイン後にイベントの出席を記録します。"
          : qrScope === "office"
            ? "社員を選ぶと、疑似ログイン後にその社員の出社を自動で記録します。"
            : "架空データの画面を見てから、打刻や名簿同期を実際に操作できます。アカウント登録は不要です。"}
      </p>

      {!qrScope && publicDemo && (
        <>
          <div className="demo-quickstart" aria-label="おすすめの体験">
            <article className="demo-quickstart-card demo-quickstart-primary">
              <span className="tag">約2分</span>
              <h2>新入社員として打刻</h2>
              <p>社員名簿が届く前の出社QR打刻と、本人の履歴を試します。</p>
              <button
                className="button"
                disabled={busy || startingOffice}
                onClick={startOfficeCheckIn}
              >
                {startingOffice
                  ? "打刻体験を準備しています…"
                  : "新入社員として出社を記録"}
              </button>
            </article>
            <article className="demo-quickstart-card">
              <span className="tag tag-quiet">部署の閲覧範囲</span>
              <h2>出勤状況を比較</h2>
              <p>品質保証部と営業部の担当範囲、出社・未打刻を比べます。</p>
              <div className="demo-quickstart-actions">
                <button
                  className="button button-secondary"
                  disabled={busy || startingOffice}
                  onClick={() => void select("scoped-admin", "attendance")}
                >
                  品質保証部の担当者
                </button>
                <button
                  className="button button-secondary"
                  disabled={busy || startingOffice}
                  onClick={() => void select("manager", "attendance")}
                >
                  法人営業部長
                </button>
              </div>
            </article>
            <article className="demo-quickstart-card">
              <span className="tag tag-quiet">全社のイベント出席</span>
              <h2>イベントとCSVを確認</h2>
              <p>出席者一覧、複数日開催、個別・全日程CSVを見ます。</p>
              <button
                className="button button-secondary"
                disabled={busy || startingOffice}
                onClick={() => void select("organizer", "attendance")}
              >
                イベント担当者で開く
              </button>
            </article>
            <article className="demo-quickstart-card">
              <span className="tag tag-quiet">管理操作</span>
              <h2>管理機能を見る</h2>
              <p>権限監査、QR、組織同期、模擬送信、入館照合を試します。</p>
              <button
                className="button button-secondary"
                disabled={busy || startingOffice}
                onClick={() => void select("admin", "permissions")}
              >
                管理者として開く
              </button>
            </article>
          </div>
        </>
      )}
      {experienceError && <Failure code={experienceError} />}

      <details
        className="demo-account-list"
        open={!publicDemo || Boolean(qrScope)}
      >
        <summary>
          {qrScope ? "架空の社員を選ぶ" : "すべての架空アカウントから選ぶ"}
        </summary>
        <div className="employee-grid">
          {(Object.keys(employees) as Employee[]).map((employee) => (
            <button
              className="employee-option"
              aria-label={employees[employee].name}
              aria-describedby={"account-" + employee}
              disabled={busy || startingOffice}
              key={employee}
              onClick={() => void select(employee)}
            >
              <span className="avatar" aria-hidden="true">
                {employees[employee].initials}
              </span>
              <strong>{employees[employee].name}</strong>
              <span className="employee-description" id={"account-" + employee}>
                {employees[employee].description}
              </span>
            </button>
          ))}
        </div>
      </details>
      {(busy || startingOffice) && (
        <p className="loading" role="status">
          {startingOffice
            ? "現在有効な出社QRを準備しています。"
            : "疑似ログインしています。"}
        </p>
      )}
    </section>
  );
}
