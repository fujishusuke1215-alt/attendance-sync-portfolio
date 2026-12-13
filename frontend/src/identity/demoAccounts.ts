export const employees = {
  a: { name: "社員A", initials: "A", description: "東日本営業課" },
  b: { name: "社員B", initials: "B", description: "基盤開発課" },
  manager: {
    name: "法人営業部長",
    initials: "M",
    description: "法人営業部と配下の営業課",
  },
  admin: { name: "管理者", initials: "管", description: "操作権限のみ" },
  "scoped-admin": {
    name: "閲覧範囲付き管理者",
    initials: "閲",
    description: "品質保証部を手動で閲覧",
  },
  unassigned: {
    name: "部署未割当社員",
    initials: "未",
    description: "部署・閲覧割当なし",
  },
  "section-manager": {
    name: "東日本営業課長",
    initials: "課",
    description: "東日本営業課と配下のみ閲覧",
  },
  "division-head": {
    name: "技術本部長",
    initials: "本",
    description: "技術本部と配下のみ閲覧",
  },
  "team-lead": {
    name: "主任",
    initials: "主",
    description: "役職による閲覧範囲なし",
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
    description: "Entra ID認証済み・ZAC連携待ち",
  },
};

export type Employee = keyof typeof employees;

export function isEmployee(value: unknown): value is Employee {
  return typeof value === "string" && Object.hasOwn(employees, value);
}
