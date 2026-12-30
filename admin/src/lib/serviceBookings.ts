/**
 * Cook-at-home bookings and event bookings (cakes, puja, appliances, ...) are two tables in the
 * database but one kind of work for our team. This puts both in the same shape for one list.
 */
export type Kind = 'booking' | 'event';   // booking = cook at home

export type Row = {
  id: string; kind: Kind; raw: any;
  ref: string; category: string; date: string; endDate: string; time: string;
  city: string; address: string; people: number | null;
  stage: string; closed: boolean; paid: boolean;
};

export const CATEGORIES: { key: string; label: string; emoji: string }[] = [
  { key: 'COOK_HOME', label: 'Cook at home', emoji: '👨‍🍳' },
  { key: 'COOK', label: 'Cook for event', emoji: '🍳' },
  { key: 'PANDIT_PUJA', label: 'Pandit', emoji: '🪔' },
  { key: 'CAKE_DESIGNER', label: 'Cake', emoji: '🎂' },
  { key: 'EVENT_DECOR', label: 'Decor', emoji: '🎀' },
  { key: 'LIVE_MUSIC', label: 'Singer', emoji: '🎤' },
  { key: 'STAFF_HIRE', label: 'Staff', emoji: '🤝' },
  { key: 'APPLIANCE_RENTAL', label: 'Appliance', emoji: '🍽️' },
  { key: 'DRIVER_HIRE', label: 'Driver', emoji: '🚗' },
  { key: 'VENUE', label: 'Venue', emoji: '🏛️' },
  { key: 'TENT_HOUSE', label: 'Tent House', emoji: '⛺' },
  { key: 'MEHENDI', label: 'Mehndi', emoji: '🌿' },
  { key: 'MAKEUP_ARTIST', label: 'Makeup', emoji: '💄' },
  { key: 'CARPENTER', label: 'Carpenter', emoji: '🪚' },
  { key: 'INTERIOR_DESIGNER', label: 'Interiors', emoji: '🛋️' },
];
const VENDOR_TYPES = new Set(CATEGORIES.map(c => c.key).filter(k => k !== 'COOK' && k !== 'COOK_HOME'));

/** The vendor kind an event booking needs, or null for a cook. The cake page writes DESIGNER_CAKE. */
export function vendorType(menuDescription?: string): string | null {
  try {
    const t = JSON.parse(menuDescription || 'null')?.type;
    const n = t === 'DESIGNER_CAKE' ? 'CAKE_DESIGNER' : t;
    return VENDOR_TYPES.has(n) ? n : null;
  } catch { return null; }   // old bookings have plain text here
}

/** One set of words for both kinds. A CONFIRMED event still waits for its advance; a CONFIRMED home booking is paid. */
export const STAGES: Record<string, string> = {
  'New request': 'default', 'Waiting for advance': 'gold', 'Advance paid': 'cyan', 'Cook said yes': 'blue',
  'In progress': 'purple', 'Completed': 'green', 'Cancelled': 'red', 'No show': 'volcano',
};
const STAGE_OF: Record<Kind, Record<string, string>> = {
  booking: { PENDING_PAYMENT: 'Waiting for advance', PENDING: 'Advance paid', CONFIRMED: 'Cook said yes',
    IN_PROGRESS: 'In progress', COMPLETED: 'Completed', CANCELLED: 'Cancelled', NO_SHOW: 'No show' },
  event: { INQUIRY: 'New request', QUOTED: 'Waiting for advance', CONFIRMED: 'Waiting for advance',
    ADVANCE_PAID: 'Advance paid', IN_PROGRESS: 'In progress', COMPLETED: 'Completed', CANCELLED: 'Cancelled' },
};

export const addDays = (iso: string, n: number) => {
  const d = new Date(`${iso}T00:00:00Z`);
  d.setUTCDate(d.getUTCDate() + n);
  return d.toISOString().slice(0, 10);
};
export const todayIst = () => new Date().toLocaleDateString('en-CA', { timeZone: 'Asia/Kolkata' });

export function toRow(kind: Kind, r: any): Row {
  const home = kind === 'booking';
  const date = (home ? r.serviceDate : r.eventDate) || '';
  return {
    id: r.id, kind, raw: r, ref: r.bookingRef || '',
    category: home ? 'COOK_HOME' : vendorType(r.menuDescription) || 'COOK',
    date, endDate: home && r.serviceType === 'MONTHLY' && date ? addDays(date, 29) : date,
    time: (home ? r.serviceTime : r.eventTime) || '',
    city: r.city || '',
    address: [home ? r.address : r.venueAddress, r.locality, r.city, r.pincode].filter(Boolean).join(', '),
    people: (home ? r.guestsCount : r.guestCount) ?? null,
    stage: STAGE_OF[kind][r.status] || r.status,
    closed: ['COMPLETED', 'CANCELLED', 'NO_SHOW'].includes(r.status),
    paid: home ? !!r.paymentStatus && r.paymentStatus !== 'UNPAID'
      : ['ADVANCE_PAID', 'IN_PROGRESS', 'COMPLETED'].includes(r.status) || !!r.advanceRazorpayPaymentId || !!r.advanceCashAt,
  };
}

/** Paid, still open, and the day is over. */
export const isOverdue = (r: Row, today = todayIst()) => !r.closed && r.paid && !!r.date && r.endDate < today;

/** `job` = the vendor's assignment: null when nobody has it, undefined while unknown. */
export const VIEWS: { key: string; label: string; hint: string; urgent?: boolean; has: (r: Row, job: any, today: string) => boolean }[] = [
  { key: 'open', label: 'Open', hint: 'Everything not finished or cancelled', has: r => !r.closed },
  { key: 'vendor', label: 'Needs a vendor', hint: 'Nobody has this job yet', urgent: true,
    has: (r, job) => !r.closed && job === null && !r.raw.chefName },
  { key: 'answer', label: 'Waiting for yes', hint: 'The vendor has not accepted yet', urgent: true,
    has: (r, job) => !r.closed && job?.status === 'ASSIGNED' },
  { key: 'soon', label: 'Today & tomorrow', hint: 'Jobs on these two days', has: (r, _j, t) => !r.closed && (r.date === t || r.date === addDays(t, 1)) },
  { key: 'past', label: 'Past its date', hint: 'The day is over: complete or cancel it', urgent: true,
    has: (r, _j, t) => !r.closed && !!r.date && r.endDate < t },
  { key: 'payout', label: 'Pay the vendor', hint: 'Work delivered, payout not recorded', urgent: true,
    has: (r, job) => r.stage !== 'Cancelled' && job?.status === 'DELIVERED' && job.payoutStatus !== 'PAID' },
  { key: 'closed', label: 'Finished & cancelled', hint: 'Completed, cancelled or no show', has: r => r.closed },
  { key: 'all', label: 'All', hint: 'Every booking', has: () => true },
];

export function matches(r: Row, job: any, search: string): boolean {
  const q = search.trim().toLowerCase();
  if (!q) return true;
  const digits = q.replace(/\D/g, '');
  const b = r.raw;
  return [r.ref, b.customerName, b.customerEmail, b.chefName, job?.vendorBusinessName, r.address, b.eventType]
    .some(x => String(x || '').toLowerCase().includes(q))
    || (digits.length >= 4 && [b.customerPhone, job?.vendorPhone].some(x => String(x || '').replace(/\D/g, '').includes(digits)));
}

/** Open work: the next date first. Finished work: the newest first. */
export function inOrder(rows: Row[], view: string): Row[] {
  const newest = view === 'closed' || view === 'all';
  return [...rows].sort((a, b) => newest
    ? String(b.raw.createdAt || '').localeCompare(String(a.raw.createdAt || ''))
    : (a.date || '9999').localeCompare(b.date || '9999') || a.time.localeCompare(b.time));
}
