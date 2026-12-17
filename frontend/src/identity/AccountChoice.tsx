import { Failure } from "../Failure";
import { AttendanceIllustration } from "./AttendanceIllustration";
import { employees, type Employee } from "./demoAccounts";

export type DemoStartView =
  "today" | "history" | "attendance" | "permissions" | "demo-delivery";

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
  const guided = publicDemo && !qrScope;
  const disabled = busy || startingOffice;
  return (
    <section
      className={guided ? "demo-entry demo-home" : "card intro demo-entry"}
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
            : publicDemo
              ? "アカウント登録は不要です。架空の社員を切り替えて、役割ごとの画面を操作できます。"
              : "架空の社員を選ぶと、本人の出社状況や権限に応じたメニューを確認できます。"}
      </p>

      {guided && (
        <div className="demo-quickstart">
          <article className="demo-hero">
            <div>
              <span className="demo-duration">おすすめの体験 · 約2分</span>
              <h2>
                名簿に載る前に、
                <wbr />
                初日の出社を記録
              </h2>
              <p>
                新入社員として打刻し、管理者に切り替えて名簿を同期します。打刻時刻が引き継がれ、一度だけ送信されるまでを確認できます。
              </p>
              <button
                className="button"
                disabled={disabled}
                onClick={startOfficeCheckIn}
              >
                {startingOffice
                  ? "打刻体験を準備しています…"
                  : "新入社員として出社を記録"}
                <svg
                  width="20"
                  height="20"
                  viewBox="0 0 20 20"
                  fill="none"
                  aria-hidden="true"
                >
                  <path
                    d="M3 10h13m-5-5 5 5-5 5"
                    stroke="currentColor"
                    strokeWidth="2"
                    strokeLinecap="round"
                    strokeLinejoin="round"
                  />
                </svg>
              </button>
            </div>
            <AttendanceIllustration />
          </article>
          <article className="demo-role">
            <h2>
              <svg viewBox="0 0 24 24" aria-hidden="true">
                <rect x="9" y="3" width="6" height="5" rx="1" />
                <path d="M12 8v4m-7 4v-4h14v4" />
                <rect x="2" y="16" width="6" height="5" rx="1" />
                <rect x="16" y="16" width="6" height="5" rx="1" />
              </svg>
              出勤状況を比較
            </h2>
            <p>担当部署を切り替えて、閲覧できる社員の違いを確認します。</p>
            <div className="demo-role-actions">
              <button
                className="button button-secondary"
                disabled={disabled}
                onClick={() => void select("scoped-admin", "attendance")}
              >
                品質保証部の担当者
              </button>
              <button
                className="button button-secondary"
                disabled={disabled}
                onClick={() => void select("manager", "attendance")}
              >
                法人営業部長
              </button>
            </div>
          </article>
          <article className="demo-role">
            <h2>
              <svg viewBox="0 0 24 24" aria-hidden="true">
                <rect x="3" y="5" width="18" height="16" rx="3" />
                <path d="M8 3v4m8-4v4M3 10h18m-12 5 2 2 4-4" />
              </svg>
              イベントとCSVを確認
            </h2>
            <p>開催日ごとに出席者を確認し、欠席者を含むCSVを出力できます。</p>
            <button
              className="button button-secondary"
              disabled={disabled}
              onClick={() => void select("organizer", "attendance")}
            >
              イベント担当者で開く
            </button>
          </article>
          <article className="demo-role">
            <h2>
              <svg viewBox="0 0 24 24" aria-hidden="true">
                <path d="m12 2 8 3v6c0 5-3 8-8 11-5-3-8-6-8-11V5Zm-3.5 10 2.5 2.5 5-5" />
              </svg>
              管理機能を見る
            </h2>
            <p>
              権限の変更と監査、QRの発行・印刷、組織同期や模擬送信を試せます。
            </p>
            <button
              className="button button-secondary"
              disabled={disabled}
              onClick={() => void select("admin", "permissions")}
            >
              管理者として開く
            </button>
          </article>
        </div>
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
              disabled={disabled}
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
