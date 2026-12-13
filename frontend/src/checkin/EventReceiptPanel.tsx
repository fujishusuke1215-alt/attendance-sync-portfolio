import { dateLabel, timeLabel } from "../calendar";
import { Failure } from "../Failure";
import type { EventFeedback } from "./useQrCheckIn";

export function EventReceiptPanel({
  feedback,
  retry,
  resetAccount,
}: {
  feedback: EventFeedback;
  retry: () => void;
  resetAccount: () => void;
}) {
  return (
    <section
      className="card punch-card event-receipt"
      aria-label="イベント出席受付"
    >
      <h2>イベント出席受付</h2>
      {feedback.kind === "sending" ? (
        <p role="status">出席を記録しています。</p>
      ) : feedback.kind === "error" ? (
        <Failure
          code={feedback.code}
          retry={feedback.canRetry ? retry : undefined}
          resetAccount={resetAccount}
        />
      ) : (
        <div className="notice notice-success" role="status">
          <strong>
            {feedback.kind === "created"
              ? "イベントの出席を記録しました"
              : "今日は出席受付済みです"}
          </strong>
          <p>
            {feedback.record.seriesName} ／ {feedback.record.occurrenceName}
          </p>
          <p>
            {dateLabel(feedback.record.attendanceDate)}{" "}
            <time dateTime={feedback.record.recordedAt}>
              {timeLabel(feedback.record.recordedAt)}
            </time>
          </p>
        </div>
      )}
    </section>
  );
}
