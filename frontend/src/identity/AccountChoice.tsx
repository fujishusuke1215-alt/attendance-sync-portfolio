import { employees, type Employee } from "./demoAccounts";

export function AccountChoice({
  qrScope,
  busy,
  select,
}: {
  qrScope: "office" | "event" | null;
  busy: boolean;
  select: (employee: Employee) => Promise<void>;
}) {
  return (
    <section className="card intro">
      {qrScope && <span className="tag tag-quiet">QRから開いています</span>}
      <h1>利用する社員を選ぶ</h1>
      <p>
        {qrScope === "event"
          ? "社員を選ぶと、疑似ログイン後にイベントの出席を記録します。"
          : qrScope === "office"
            ? "社員を選ぶと、疑似ログイン後にその社員の出社を自動で記録します。"
            : "架空の社員を選んで疑似ログインします。"}
      </p>
      <div className="employee-grid">
        {(Object.keys(employees) as Employee[]).map((employee) => (
          <button
            className="employee-option"
            aria-label={employees[employee].name}
            aria-describedby={"account-" + employee}
            disabled={busy}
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
      {busy && (
        <p className="loading" role="status">
          疑似ログインしています。
        </p>
      )}
    </section>
  );
}
