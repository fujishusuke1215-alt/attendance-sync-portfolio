import type { ReactNode } from "react";
import { AttendanceIllustration } from "./AttendanceIllustration";

export function DemoIntroduction({ children }: { children: ReactNode }) {
  return (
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
        {children}
      </div>
      <AttendanceIllustration />
    </article>
  );
}

export function PreparingDemo() {
  return (
    <section className="demo-home" aria-labelledby="demo-preparation-title">
      <h1 id="demo-preparation-title">出社ノートを準備しています</h1>
      <p>初回はこのブラウザー専用の架空データを用意します。</p>
      <div className="demo-quickstart">
        <DemoIntroduction>
          <div role="status" className="demo-loading">
            準備ができると画面が切り替わります。このままお待ちください。
          </div>
        </DemoIntroduction>
      </div>
    </section>
  );
}
