import { Icon } from "../Icon";
import { Failure } from "../Failure";
import { DemoIntroduction } from "./DemoIntroduction";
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
      {guided ? (
        <>
          <DemoIntroduction>
            <div className="hero-action">
              <button
                className="button"
                disabled={disabled}
                onClick={startOfficeCheckIn}
              >
                {startingOffice ? "打刻の準備中…" : "新入社員として打刻を試す"}
                <Icon name="arrow" />
              </button>
              <span>
                <Icon name="clock" /> 約2分
              </span>
            </div>
            <p className="hero-caption">デモでは、登録もカメラも不要です。</p>
          </DemoIntroduction>

          <section className="demo-story" aria-labelledby="story-title">
            <h2 id="story-title">名簿に載る前でも打刻できます</h2>
            <ol>
              <li>
                <span>1</span>入社初日に打刻
              </li>
              <li>
                <span>2</span>管理者がZACから名簿を取り込む
              </li>
              <li>
                <span>3</span>初日の打刻もZACに送る
              </li>
            </ol>
          </section>
          <section aria-labelledby="other-features">
            <h2 id="other-features">ほかの機能を試す</h2>
            <div className="role-grid">
              <article className="demo-role">
                <h3>
                  <Icon name="team" /> 部署の出勤状況
                </h3>
                <p>
                  担当部署の社員が何時に出社したかを、日付を選んで確認できます。
                </p>
                <div className="demo-role-actions">
                  <button
                    className="button button-secondary"
                    disabled={disabled}
                    onClick={() => void select("manager", "attendance")}
                  >
                    法人営業部を見る
                  </button>
                  <button
                    className="button button-secondary"
                    disabled={disabled}
                    onClick={() => void select("scoped-admin", "attendance")}
                  >
                    品質保証部を見る
                  </button>
                </div>
              </article>
              <article className="demo-role">
                <h3>
                  <Icon name="calendar" /> 社内イベントの出欠
                </h3>
                <p>
                  当日の出席者を一覧で確認し、欠席者を含む出欠表をCSVで保存できます。
                </p>
                <button
                  className="button button-secondary"
                  disabled={disabled}
                  onClick={() => void select("organizer", "attendance")}
                >
                  イベント担当者として開く
                  <Icon name="arrow" />
                </button>
              </article>
              <article className="demo-role">
                <h3>
                  <Icon name="settings" /> QR発行と権限設定
                </h3>
                <p>
                  掲示用のQRコードを作成したり、社員ごとに閲覧できる部署を設定したりできます。
                </p>
                <button
                  className="button button-secondary"
                  disabled={disabled}
                  onClick={() => void select("admin", "permissions")}
                >
                  管理者として開く
                  <Icon name="arrow" />
                </button>
              </article>
            </div>
          </section>
        </>
      ) : (
        <>
          {qrScope && (
            <span className="tag tag-quiet">
              {qrScope === "office" ? "出社用QRコード" : "イベント用QRコード"}
            </span>
          )}
          <h1 id="demo-entry-title">
            {qrScope ? "利用する社員を選ぶ" : "出社ノートを試す"}
          </h1>
          <p>
            {qrScope === "event"
              ? "選んだ社員としてログインし、イベントへの出席を自動で記録します。出社の打刻は行いません。"
              : qrScope === "office"
                ? "選んだ社員としてログインし、出社時刻を自動で記録します。"
                : "架空の社員を選ぶと、その人の打刻履歴や役割に応じたメニューが開きます。"}
          </p>
        </>
      )}
      {experienceError && <Failure code={experienceError} />}

      <details
        className="demo-account-list"
        open={!publicDemo || Boolean(qrScope)}
      >
        <summary>{qrScope ? "架空の社員を選ぶ" : "社員を一覧から選ぶ"}</summary>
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
            ? "出社用のQRコードを確認しています。"
            : "選んだ社員に切り替えています。"}
        </p>
      )}
    </section>
  );
}
