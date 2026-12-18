export const employees = {
  a: { name: "社員A", initials: "A", description: "東日本営業課" },
  b: { name: "社員B", initials: "B", description: "基盤開発課" },
  manager: {
    name: "法人営業部長",
    initials: "M",
    description: "法人営業部と配下の営業課",
  },
  admin: {
    name: "管理者",
    initials: "管",
    description: "QR発行・権限設定・社員名簿の取り込み",
  },
  "scoped-admin": {
    name: "閲覧範囲付き管理者",
    initials: "閲",
    description: "品質保証部の出勤確認と管理者の操作",
  },
  unassigned: {
    name: "部署未割当社員",
    initials: "未",
    description: "所属部署なし・本人の記録のみ",
  },
  "section-manager": {
    name: "東日本営業課長",
    initials: "課",
    description: "東日本営業課の出勤状況",
  },
  "division-head": {
    name: "技術本部長",
    initials: "本",
    description: "技術本部の各部・各課の出勤状況",
  },
  "team-lead": {
    name: "主任",
    initials: "主",
    description: "ほかの社員の出勤は閲覧不可",
  },
  organizer: {
    name: "イベント担当者",
    initials: "イ",
    description: "全社のイベント出席",
  },
  combined: {
    name: "法人営業部長兼イベント担当者",
    initials: "兼",
    description: "法人営業部と配下・全社のイベント出席",
  },
  pending: {
    name: "架空の新入社員",
    initials: "新",
    description: "社員名簿に載る前の打刻と履歴の確認",
  },
};

export type Employee = keyof typeof employees;

export function isEmployee(value: unknown): value is Employee {
  return typeof value === "string" && Object.hasOwn(employees, value);
}
