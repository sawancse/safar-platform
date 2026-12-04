// Copied from safar-web app/services/driver-hire/catalog.ts. Keep in sync (prices must match the server DriverHirePricing).
// Driver hire: a verified driver drives the customer's own car.
// Two trip modes share one booking flow — `?mode=local|outstation` on the URL.
//
// PRICES MUST MATCH the server (safar-platform services-service
// DriverHirePricing.java). The server recomputes the total and ignores the
// breakdown we send; this file only shows the customer an estimate.

export type DriverMode = 'local' | 'outstation';
export type CarType = 'HATCHBACK' | 'SEDAN' | 'SUV' | 'LUXURY';
export type Transmission = 'MANUAL' | 'AUTOMATIC';

export const LOCAL_BASE_PAISE       = 59_900;   // ₹599 / driver / first 4 hrs
export const LOCAL_BASE_HOURS       = 4;
export const LOCAL_EXTRA_HOUR_PAISE = 12_500;   // ₹125 / driver / extra hr
export const LOCAL_HOURS            = [4, 5, 6, 8, 10, 12];
export const NIGHT_CHARGE_PAISE     = 20_000;   // ₹200 / driver if shift is before 6 am or past 10 pm
export const OUTSTATION_DAY_PAISE   = 129_900;  // ₹1,299 / driver / day (up to 12 driving hrs)
export const NIGHT_ALLOWANCE_PAISE  = 30_000;   // ₹300 / driver / night away
export const OUTSTATION_MAX_DAYS    = 15;
export const LUXURY_SURCHARGE_PCT   = 25;
export const MAX_DRIVERS            = 10;
const GST_PCT = 18;
const ADVANCE_PCT = 60;

export type ModeSpec = {
  key: DriverMode;
  apiMode: 'LOCAL' | 'OUTSTATION';
  label: string;
  short: string;
  icon: string;
  tagline: string;
  priceLine: string;
  heroPhoto: string;
  inclusions: string[];
};

export const MODES: Record<DriverMode, ModeSpec> = {
  local: {
    key: 'local',
    apiMode: 'LOCAL',
    label: 'In-city driver',
    short: 'By the hour',
    icon: '🏙️',
    tagline: 'A verified driver for your own car: office runs, errands, shopping, a night out or the airport.',
    priceLine: '₹599 for 4 hours, then ₹125 an hour',
    heroPhoto: 'https://images.unsplash.com/photo-1449965408869-eaa3f722e40d?w=1000&auto=format&fit=crop',
    inclusions: ['Licensed, police-verified driver', 'Drives your car, any route in the city', 'Waits while you shop or meet', '4 to 12 hour shifts', 'OTP check-in when the driver arrives'],
  },
  outstation: {
    key: 'outstation',
    apiMode: 'OUTSTATION',
    label: 'Outstation driver',
    short: 'By the day',
    icon: '🛣️',
    tagline: 'Take your own car on a road trip and let a highway-experienced driver do the driving.',
    priceLine: '₹1,299 a day + ₹300 for each night away',
    heroPhoto: 'https://images.unsplash.com/photo-1469854523086-cc02fe5d8800?w=1000&auto=format&fit=crop',
    inclusions: ['Highway-experienced driver', 'Up to 12 driving hours a day', 'Night allowance covers the driver\'s food and stay', '1 to 15 day trips', 'Return to your pickup point'],
  },
};

export const CAR_TYPES: { key: CarType; label: string; hint: string }[] = [
  { key: 'HATCHBACK', label: 'Hatchback', hint: 'Swift, i20, Tiago' },
  { key: 'SEDAN',     label: 'Sedan',     hint: 'City, Dzire, Verna' },
  { key: 'SUV',       label: 'SUV / MUV', hint: 'Creta, Innova, XUV700' },
  { key: 'LUXURY',    label: 'Luxury',    hint: 'Mercedes, BMW, Audi (+25%)' },
];

export const TRANSMISSIONS: { key: Transmission; label: string }[] = [
  { key: 'MANUAL',    label: 'Manual' },
  { key: 'AUTOMATIC', label: 'Automatic' },
];

export const USE_CASES = [
  { key: 'CITY_ERRANDS', label: 'City errands / office', icon: '🏙️' },
  { key: 'AIRPORT',      label: 'Airport pickup / drop', icon: '✈️' },
  { key: 'NIGHT_OUT',    label: 'Party / night out',     icon: '🌙' },
  { key: 'WEDDING',      label: 'Wedding / event',       icon: '💍' },
  { key: 'ROAD_TRIP',    label: 'Road trip',             icon: '🛣️' },
  { key: 'HOSPITAL',     label: 'Hospital visit',        icon: '🏥' },
  { key: 'OTHER',        label: 'Other',                 icon: '🚗' },
];

export const PICKUP_SLOTS = [
  '05:00', '06:00', '07:00', '08:00', '09:00', '10:00', '11:00', '12:00',
  '13:00', '14:00', '15:00', '16:00', '17:00', '18:00', '19:00', '20:00',
  '21:00', '22:00',
];

export function formatSlot(hhmm: string): string {
  const [h, m] = hhmm.split(':').map(Number);
  const period = h >= 12 ? 'pm' : 'am';
  const hr12 = h % 12 === 0 ? 12 : h % 12;
  return m === 0 ? `${hr12} ${period}` : `${hr12}:${String(m).padStart(2, '0')} ${period}`;
}

/** Same rule as the server: a local shift that starts before 06:00 or runs past 22:00. */
export function isNightShift(slot: string, hours: number): boolean {
  if (!/^\d{1,2}:\d{2}$/.test(slot)) return false;
  const [h, m] = slot.split(':').map(Number);
  const start = h + m / 60;
  return start < 6 || start + hours > 22;
}

export type DriverQuote = {
  driverFee: number; luxurySurcharge: number; nightCharges: number;
  service: number; gst: number; total: number; advance: number; balance: number;
};

export function computeDriverPrice(opts: {
  mode: DriverMode; count: number; hours: number; days: number; carType: CarType; slot: string;
}): DriverQuote | null {
  const { mode, count, hours, days, carType, slot } = opts;
  if (count < 1 || count > MAX_DRIVERS) return null;
  let perDriver: number;
  let nightPerDriver: number;
  if (mode === 'local') {
    if (hours < LOCAL_BASE_HOURS || hours > 12) return null;
    perDriver = LOCAL_BASE_PAISE + Math.max(0, hours - LOCAL_BASE_HOURS) * LOCAL_EXTRA_HOUR_PAISE;
    nightPerDriver = slot && isNightShift(slot, hours) ? NIGHT_CHARGE_PAISE : 0;
  } else {
    if (days < 1 || days > OUTSTATION_MAX_DAYS) return null;
    perDriver = OUTSTATION_DAY_PAISE * days;
    nightPerDriver = NIGHT_ALLOWANCE_PAISE * (days - 1);
  }
  const driverFee = perDriver * count;
  const luxurySurcharge = carType === 'LUXURY' ? Math.floor(driverFee * LUXURY_SURCHARGE_PCT / 100) : 0;
  const nightCharges = nightPerDriver * count;
  const service = driverFee + luxurySurcharge + nightCharges;
  const gst = Math.round(service * GST_PCT / 100);
  const total = service + gst;
  const advance = Math.round(total * ADVANCE_PCT / 100);
  return { driverFee, luxurySurcharge, nightCharges, service, gst, total, advance, balance: total - advance };
}
