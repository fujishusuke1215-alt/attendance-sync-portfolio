import type { ReactNode } from "react";
import { Icon } from "../Icon";
import arrival from "./arrival.webp";

export function DemoIntroduction({ children }: { children: ReactNode }) {
  return (
    <div className="demo-hero">
      <img
        className="arrival-art"
        alt=""
        src={arrival}
        width="1536"
        height="1024"
        fetchPriority="high"
      />
      <div className="hero-copy">
        <p className="eyebrow">
          <Icon name="scan" /> QRコードで出社を記録
        </p>
        <h1 id="demo-entry-title">
          ZACを開かず、
          <br />
          <span>スマホで出社打刻。</span>
        </h1>
        <p className="hero-lead">
          職場のQRコードを読み取ると、出社時刻を記録します。
          <br />
          打刻は勤怠管理システム「ZAC」にまとめて送れます。
          <br />
          社内イベントの出席も、専用のQRコードで記録できます。
        </p>
        {children}
      </div>
    </div>
  );
}

export function PreparingDemo() {
  return (
    <section className="demo-home" aria-labelledby="demo-entry-title">
      <DemoIntroduction>
        <div role="status" className="demo-loading">
          <strong>体験用のデータを準備しています</strong>
          <span>
            このままお待ちください。準備ができると体験メニューが開きます。
          </span>
        </div>
      </DemoIntroduction>
    </section>
  );
}
