const paths = {
  arrow: "M4 12h16m-7-7 7 7-7 7",
  swap: "M3 7h17l-4-4m5 14H4l4 4",
  scan: "M3 8V5a2 2 0 012-2h3m8 0h3a2 2 0 012 2v3m0 8v3a2 2 0 01-2 2h-3m-8 0H5a2 2 0 01-2-2v-3m5-4 3 3 5-6",
  team: "M15 21v-2a5 5 0 00-5-5H7a5 5 0 00-5 5v2M12 7.5a3.5 3.5 0 11-7 0 3.5 3.5 0 017 0M16 4.2a3.5 3.5 0 010 6.6M22 21v-2a5 5 0 00-4-4.9",
  calendar:
    "M5 5h14a2 2 0 012 2v12a2 2 0 01-2 2H5a2 2 0 01-2-2V7a2 2 0 012-2M8 3v4m8-4v4M3 10h18m-12 5 2 2 4-4",
  settings:
    "M3 6h4m4 0h10M3 12h10m4 0h4M3 18h4m4 0h10M11 6a2 2 0 11-4 0 2 2 0 014 0m6 6a2 2 0 11-4 0 2 2 0 014 0m-6 6a2 2 0 11-4 0 2 2 0 014 0",
  clock: "M21 12a9 9 0 11-18 0 9 9 0 0118 0M12 7v5l3.5 2",
  info: "M21 12a9 9 0 11-18 0 9 9 0 0118 0M12 16v-5m0-3v-.2",
  check: "M20 6 9 17l-5-5",
  send: "m21 3-7 18-3.5-7.5L3 10l18-7Zm0 0L10.5 13.5",
  download: "M12 3v12m-5-5 5 5 5-5M4 16v3a2 2 0 002 2h12a2 2 0 002-2v-3",
};

export function Icon({ name }: { name: keyof typeof paths }) {
  return (
    <svg
      className="icon"
      aria-hidden="true"
      width="20"
      height="20"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.9"
      strokeLinecap="round"
      strokeLinejoin="round"
    >
      <path d={paths[name]} />
    </svg>
  );
}
