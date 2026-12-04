// Partner (vendor) section helpers: service labels and readable booking details.
// Mirrors safar-web app/vendor/dashboard + app/vendor/bookings/[id].

export const SERVICE_LABELS: Record<string, { label: string; emoji: string }> = {
  LIVE_MUSIC:       { label: 'Live Music',  emoji: '🎤' },
  EVENT_DECOR:      { label: 'Decor',       emoji: '🌸' },
  DESIGNER_CAKE:    { label: 'Cake',        emoji: '🎂' },
  CAKE_DESIGNER:    { label: 'Cake',        emoji: '🎂' },
  PANDIT_PUJA:      { label: 'Puja',        emoji: '🪔' },
  STAFF_HIRE:       { label: 'Staff Hire',  emoji: '🧑‍🍳' },
  APPLIANCE_RENTAL: { label: 'Appliance',   emoji: '📦' },
  DRIVER_HIRE:      { label: 'Driver',      emoji: '🚗' },
};

export const LISTING_TYPE_LABELS: Record<string, { label: string; emoji: string; slug: string }> = {
  CAKE_DESIGNER:    { label: 'Cake Designer', emoji: '🎂', slug: 'cake' },
  SINGER:           { label: 'Singer',        emoji: '🎤', slug: 'singer' },
  PANDIT:           { label: 'Pandit',        emoji: '🪔', slug: 'pandit' },
  DECORATOR:        { label: 'Decorator',     emoji: '🌸', slug: 'decor' },
  STAFF_HIRE:       { label: 'Staff Agency',  emoji: '🧑‍🍳', slug: 'staff-hire' },
  APPLIANCE_RENTAL: { label: 'Rentals',       emoji: '🍳', slug: 'appliance-rental' },
  DRIVER_HIRE:      { label: 'Driver',        emoji: '🚗', slug: 'driver-hire' },
};

export function parseMd(b: any): any | null {
  try { return b?.menuDescription ? JSON.parse(b.menuDescription) : null; } catch { return null; }
}

export function serviceMeta(b: any): { label: string; emoji: string } {
  const md = parseMd(b);
  return (md?.type && SERVICE_LABELS[md.type]) || { label: 'Event', emoji: '🎉' };
}

const FIELD_LABEL: Record<string, string> = {
  arrivalSlot: 'Arrival', pujaLabel: 'Puja', pujaTier: 'Tier', decorLabel: 'Decor', decorTier: 'Tier',
  cakeLabel: 'Cake', weight: 'Weight', flavour: 'Flavour', tier: 'Tier', genreLabel: 'Genre', preference: 'Setup',
  roleLabel: 'Role', count: 'People', hours: 'Hours', rentalDays: 'Rental days', deliveryDate: 'Delivery',
  pickupDate: 'Pickup', modeLabel: 'Trip', days: 'Days', destination: 'Destination', carTypeLabel: 'Car',
  transmission: 'Gearbox', carModel: 'Car model', useCaseLabel: 'For', pickupSlot: 'Pickup time',
  serviceLabel: 'Service', estKm: 'Estimated km', language: 'Language', gotra: 'Gotra', familyNames: 'Sankalp names',
};

const SKIP = new Set([
  'type', 'inclusions', 'items', 'breakdown', 'decorPhotoUrl', 'pujaPhotoUrl', 'cakePhotoUrl',
  'decorKey', 'pujaKey', 'cakeKey', 'weightKey', 'genre', 'role', 'occasion', 'occasionLabel', 'withSoundEquipment',
  'bookingMode', 'mode', 'carType', 'useCase', 'partnerQuote', 'summary', 'source', 'listingId', 'vendorSlug',
  'businessName', 'coverage', 'startDate', 'endDate', 'units',
]);

const humanizeKey = (s: string) => s.replace(/([a-z])([A-Z])/g, '$1 $2').replace(/_/g, ' ').toLowerCase().replace(/\b\w/g, c => c.toUpperCase());
const humanizeValue = (v: any) => (typeof v === 'string' && /^[A-Z][A-Z0-9_]+$/.test(v) && v.length > 1
  ? v.toLowerCase().replace(/_/g, ' ').replace(/\b\w/g, c => c.toUpperCase()) : String(v));

/** Label/value rows for what the customer booked (scalar menuDescription fields). */
export function requirementRows(md: any): [string, string][] {
  if (!md || typeof md !== 'object') return [];
  return Object.entries(md)
    .filter(([k, v]) => !SKIP.has(k) && v !== null && v !== undefined && v !== '' && typeof v !== 'object')
    .map(([k, v]) => [FIELD_LABEL[k] || humanizeKey(k), humanizeValue(v)] as [string, string]);
}

/** Storefront items with qty, for item-based bookings. */
export function itemLines(md: any): string[] {
  if (!Array.isArray(md?.items)) return [];
  return md.items.map((it: any) => `${it.label || it.key} × ${it.qty}`);
}
