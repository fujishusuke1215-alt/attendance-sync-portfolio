export const adminApi = "/api/v1/admin";

export type Department = {
  id: string;
  displayName: string;
  parentId: string | null;
  active: boolean;
};
export type Directory = {
  actorId: string;
  employees: {
    id: string;
    displayName: string;
    administrator: boolean;
    eventOrganizer: boolean;
    departmentGrants: string[];
    organizationDepartmentGrants: string[];
  }[];
  departments: Department[];
};

export type PermissionTarget =
  | { kind: "administrator" }
  | { kind: "event-organizer" }
  | { kind: "view-grants"; departmentId: string };

export function permissionPath(employeeId: string, target: PermissionTarget) {
  const path =
    adminApi +
    "/employees/" +
    encodeURIComponent(employeeId) +
    "/" +
    target.kind;
  return target.kind === "view-grants"
    ? path + "/" + encodeURIComponent(target.departmentId)
    : path;
}

export type AuditPage = {
  entries: {
    id: string;
    occurredAt: string;
    actorId: string | null;
    actorName: string | null;
    targetEmployeeId: string | null;
    targetEmployeeName: string | null;
    departmentId: string | null;
    departmentName: string | null;
    action: string;
    outcome: string;
  }[];
  nextBefore: string | null;
};
