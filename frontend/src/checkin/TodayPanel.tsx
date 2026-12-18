import { dateLabel, timeLabel } from "../calendar";
import { Icon } from "../Icon";
import { Failure } from "../Failure";
import type { Employee } from "../identity/demoAccounts";
import { useResource } from "../useResource";
import { checkInsPath, type Today } from "./checkInApi";
import type { CheckInFeedback } from "./useQrCheckIn";

export function TodayPanel({
  employee,
  publicDemo,
  feedback,
  stamp,
  resetAccount,
  retryPunch,
}: {
  employee: Employee;
  publicDemo: boolean;
  feedback?: CheckInFeedback;
  stamp: string;
  resetAccount: () => void;
  retryPunch: () => void;
}) {
  return (
    <div className="stack">
      {feedback && (
        <PunchStatus
          feedback={feedback}
          resetAccount={resetAccount}
          retry={retryPunch}
        />
      )}
      <TodayCard
        key={stamp}
        primary={!feedback}
        publicDemo={publicDemo}
        employee={employee}
        resetAccount={resetAccount}
      />
    </div>
  );
}

function PunchStatus({
  feedback,
  retry,
  resetAccount,
}: {
  feedback: CheckInFeedback;
  retry: () => void;
  resetAccount: () => void;
}) {
  return (
    <section className="card punch-card">
      <h1>出社用QRコードの読み取り結果</h1>
      {feedback.kind === "sending" ? (
        <p role="status">出社を記録しています。</p>
      ) : feedback.kind === "error" ? (
        <Failure
          code={feedback.code}
          retry={feedback.canRetry ? retry : undefined}
          resetAccount={resetAccount}
        />
      ) : (
        <div className="notice notice-success" role="status">
          <strong>
            <Icon name="check" />
            {feedback.kind === "created"
              ? "出社を記録しました"
              : "今日は打刻済みです"}
          </strong>
          <p>
            {dateLabel(feedback.record.date)}{" "}
            <time dateTime={feedback.record.checkedAt}>
              {timeLabel(feedback.record.checkedAt)}
            </time>
          </p>
          {feedback.kind === "existing" && (
            <p>最初に記録した時刻を表示しています。</p>
          )}
        </div>
      )}
    </section>
  );
}

function TodayCard({
  primary,
  employee,
  publicDemo,
  resetAccount,
}: {
  primary: boolean;
  employee: Employee;
  publicDemo: boolean;
  resetAccount: () => void;
}) {
  const { resource, retry } = useResource<Today>(
    checkInsPath + "/today",
    employee,
  );
  const Heading = primary ? "h1" : "h2";
  return (
    <section className="card today-card">
      <Heading>今日の出社</Heading>
      {resource.kind === "loading" && (
        <p role="status">今日の打刻を確認しています。</p>
      )}
      {resource.kind === "error" && (
        <Failure
          code={resource.code}
          retry={retry}
          resetAccount={resetAccount}
        />
      )}
      {resource.kind === "success" && (
        <>
          <p className="today-date">
            {dateLabel(resource.value.date)} <span>日本時間</span>
          </p>
          {resource.value.status === "checked_in" ? (
            <div className="clock-reading">
              <span className="tag tag-good">打刻済み</span>
              <time dateTime={resource.value.checkedAt}>
                {timeLabel(resource.value.checkedAt)}
              </time>
            </div>
          ) : (
            <div className="clock-reading">
              <span className="tag tag-quiet">未打刻</span>
              <p>
                {publicDemo
                  ? "「社員を切り替える」から「新入社員として打刻を試す」を選ぶと、出社の打刻を体験できます。"
                  : "職場の出社用QRコードをスマートフォンのカメラで読み取ってください。"}
              </p>
            </div>
          )}
        </>
      )}
    </section>
  );
}
