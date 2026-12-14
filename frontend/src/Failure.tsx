const messages: Record<string, [string, string]> = {
  preview_required: [
    "開発デモのQRが必要です",
    "パソコンに表示された現在の接続用QRを標準カメラで読み取ってください。",
  ],
  authentication_required: [
    "疑似ログインを確認できません",
    "社員を選び直し、打刻する場合はQRを読み取り直してください。",
  ],
  access_denied: [
    "この社員では操作できません",
    "この操作に必要な権限がある架空社員を選び直してください。",
  ],
  last_administrator: [
    "最後の有効な管理者は解除できません",
    "先に別の社員へ管理者権限を付与してください。",
  ],
  organization_snapshot_rejected: [
    "組織データを同期できません",
    "完全な架空データを確認できませんでした。データを変更せずに中止しました。",
  ],
  permission_target_not_found: [
    "対象の社員または部署が見つかりません",
    "設定を読み直してから、対象を選び直してください。",
  ],
  invalid_qr: ["このQRは無効です", "新しい掲示QRを読み取り直してください。"],
  qr_state_changed: [
    "QRの発行状態が変わりました",
    "発行状態を確認してから、必要に応じて更新してください。",
  ],
  invalid_qr_print_design: [
    "印刷設定を保存できません",
    "用紙の幅と高さ、文字数、QRの位置と大きさを確認してください。",
  ],
  qr_print_design_changed: [
    "印刷設定が更新されています",
    "保存済みの設定を読み込み、内容を確認してから編集し直してください。",
  ],
  qr_print_unissued: [
    "印刷できるQRがありません",
    "QR管理で発行状態を確認してください。",
  ],
  event_occurrence_ended: [
    "開催期間が終了しました",
    "印刷デザインの編集・保存はできません。保存済みのデザインは保持されています。画面を閉じてください。",
  ],
  qr_print_png_failed: [
    "印刷用PNGを生成できません",
    "用紙の大きさを確認し、もう一度お試しください。",
  ],
  invalid_qr_background: [
    "背景画像を登録できません",
    "画像の形式・寸法と登録名を確認してください。",
  ],
  qr_background_too_large: [
    "画像が大きすぎます",
    "5 MiB以下の画像を選んでください。",
  ],
  qr_background_not_found: [
    "背景画像が見つかりません",
    "背景の一覧を更新し、現在の画像を選び直してください。",
  ],
  event_unavailable: [
    "イベントは受付期間外です",
    "掲示の開催日を確認し、日本時間の開催期間中に読み取ってください。",
  ],
  event_qr_ended: [
    "開催期間が終了しました",
    "終了した開催回のQRは発行・更新できません。発行済みのQRは確認できます。",
  ],
  event_occurrence_hidden: [
    "この開催回は非表示です",
    "一覧を更新し、必要な場合は非表示の開催回から復元してください。",
  ],
  event_series_hidden: [
    "このシリーズは非表示です",
    "先に「非表示のシリーズ」からシリーズを復元し、最新の一覧から操作し直してください。",
  ],
  event_edit_conflict: [
    "別の操作が先に保存されました",
    "最新の一覧を読み込み、内容を確認してから編集し直してください。",
  ],
  event_edit_start_locked: [
    "開催期間中は開始日を変更できません",
    "最新の一覧を読み込み、変更できる項目を確認してください。",
  ],
  event_edit_end_shortened: [
    "開催期間中は終了日を早められません",
    "最新の一覧を読み込み、終了日を維持するか延長してください。",
  ],
  event_edit_period_ended: [
    "開催期間が終了しています",
    "最新の一覧を読み込むと、名前を編集できます。",
  ],
  event_edit_past_date: [
    "今日より前に開催日を変更できません",
    "最新の一覧を読み込み、日本時間の今日以降を指定してください。",
  ],
  event_occurrence_not_found: [
    "開催回が見つかりません",
    "一覧を確認してから、開催回を選び直してください。",
  ],
  invalid_qr_format: [
    "QRの形式が正しくありません",
    "開発デモの打刻用QRを読み取り直してください。",
  ],
  invalid_request: [
    "入力を確認してください",
    "選択した項目や入力内容を確認して、もう一度操作してください。",
  ],
  invalid_date: [
    "日付を確認してください",
    "日本時間の今日までの日付を選んでください。",
  ],
  invalid_event: [
    "イベントの入力を確認してください",
    "名前は1〜200文字で入力してください。終了日は開始日以降の日付を指定してください。",
  ],
  invalid_event_date: [
    "出席を見る日付を確認してください",
    "開催期間内で、日本時間の今日までの日付を選んでください。",
  ],
  csv_download_failed: [
    "CSVをダウンロードできませんでした",
    "開催回と日付を確認し、もう一度お試しください。",
  ],
  invalid_access_log_csv: [
    "CSVを読み取れません",
    "UTF-8またはShift_JISのCSVか確認し、期間と3つの見出しを確認してください。行の詳細は保存・表示しません。",
  ],
  access_log_too_large: [
    "CSVが大きすぎます",
    "20 MiB以下のCSVを選んでください。",
  ],
  invalid_access_log_range: [
    "照合期間を確認してください",
    "開始日から終了日までの有効な期間を62日以内で指定してください。",
  ],
  access_scope_required: [
    "閲覧範囲がありません",
    "出勤管理と同じ部署の閲覧範囲が割り当てられているか、管理者に確認してください。",
  ],
  event_series_not_found: [
    "イベントシリーズが見つかりません",
    "シリーズを確認してから、開催回を追加してください。",
  ],
  connection: [
    "接続を確認できません",
    "パソコンと同じネットワークに接続し、検証用プレビューが起動していることを確認してください。",
  ],
  service_unavailable: [
    "打刻サービスに接続できません",
    "検証用プレビューが起動していることを確認して、もう一度お試しください。",
  ],
  database_unavailable: [
    "打刻サービスに接続できません",
    "検証用データベースの起動を確認して、もう一度お試しください。",
  ],
  demo_capacity: [
    "デモ利用が混み合っています",
    "しばらく待ってからページを再読み込みしてください。古い匿名ワークスペースは順次整理されます。",
  ],
  demo_unavailable: [
    "デモの準備を完了できませんでした",
    "しばらく待ってからページを再読み込みしてください。業務データや外部サービスには接続していません。",
  ],
};

export function Failure({
  code,
  retry,
  resetAccount,
}: {
  code: string;
  retry?: () => void;
  resetAccount?: () => void;
}) {
  const [title, detail] = messages[code] ?? [
    "操作を完了できませんでした",
    "少し時間をおいて、もう一度お試しください。",
  ];
  const change = code === "authentication_required" || code === "access_denied";
  const rescan =
    code === "preview_required" ||
    code === "invalid_qr" ||
    code === "invalid_qr_format";
  return (
    <div className="notice notice-error" role="alert">
      <strong>{title}</strong>
      <p>{detail}</p>
      {change && resetAccount && (
        <button className="text-button" onClick={resetAccount}>
          社員を選び直す
        </button>
      )}
      {!change && !rescan && retry && (
        <button className="text-button" onClick={retry}>
          もう一度試す
        </button>
      )}
    </div>
  );
}
