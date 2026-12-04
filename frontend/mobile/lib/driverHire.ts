// Copied from safar-web lib/driver-hire.ts.
// Display helpers for driver-hire bookings (menuDescription.type = 'DRIVER_HIRE').
// Shared by the customer booking list, booking detail and cooks dashboard.

/** "2 drivers · Outstation to Mysuru" / "1 driver · 6 hrs in the city" */
export function driverHeading(md: any): string {
  const n = Number(md?.count) || 1;
  const who = `${n} driver${n > 1 ? 's' : ''}`;
  if (md?.mode === 'OUTSTATION') {
    return md.destination ? `${who} · Outstation to ${md.destination}` : `${who} · Outstation`;
  }
  return md?.hours ? `${who} · ${md.hours} hrs in the city` : `${who} · In the city`;
}

/** Label/value rows for a read-only details panel. Empty values are dropped. */
export function driverRows(md: any): [string, string][] {
  const rows: [string, string | null | undefined][] = [
    ['Trip', md?.modeLabel || (md?.mode === 'OUTSTATION' ? 'Outstation driver' : 'In-city driver')],
    ['Drivers', md?.count != null ? String(md.count) : null],
    ['Hours', md?.mode !== 'OUTSTATION' && md?.hours ? `${md.hours} hrs` : null],
    ['Days', md?.mode === 'OUTSTATION' && md?.days ? `${md.days} day${md.days > 1 ? 's' : ''}` : null],
    ['Destination', md?.destination],
    ['Car', [md?.carTypeLabel, md?.transmission ? (md.transmission === 'AUTOMATIC' ? 'Automatic' : 'Manual') : null].filter(Boolean).join(' · ') || null],
    ['Car model', md?.carModel],
    ['For', md?.useCaseLabel],
  ];
  return rows.filter((r): r is [string, string] => !!r[1]);
}
