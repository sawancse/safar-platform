// Copied from safar-web lib/driver-rates.ts. Keep in sync with the server DriverRateCard.
// Driver partner rate cards + the same quote engine as the server
// (safar-platform services-service DriverRateCard.java). The server is the
// source of truth; this mirror powers the live estimate on the booking page.

export type DriverOnlyRates = {
  enabled?: boolean;
  hourlyBasePaise: number; baseHours: number; extraHourPaise: number; nightChargePaise: number;
  outstationDayPaise: number; nightAllowancePaise: number;
};

export type CarPricing = 'PER_KM' | 'DAILY';
export type FuelMode = 'INCLUDED' | 'CUSTOMER_PAYS' | 'BY_MILEAGE';

export type CarRates = {
  id: string; name: string; carType: string; seats: number; fuelType: string; ac: boolean;
  pricing: CarPricing;
  perKmPaise?: number; minKmLocal?: number; minKmPerDay?: number;
  dailyRentPaise?: number; kmIncludedPerDay?: number; extraKmPaise?: number;
  driverAllowancePaise: number; nightAllowancePaise: number;
  fuel: FuelMode; mileageKmpl?: number; fuelPricePaise?: number;
};

export type RateCard = { driverOnly?: DriverOnlyRates; cars: CarRates[]; terms?: string };

export type TripInput = {
  service: 'DRIVER_ONLY' | 'WITH_CAR'; carId?: string; mode: 'LOCAL' | 'OUTSTATION';
  hours: number; days: number; km: number; pickupSlot: string;
};

export type EstimateLine = { label: string; paise: number };
export type Estimate = { lines: EstimateLine[]; subtotal: number; gstPct: number; gst: number; total: number; notes: string[] };

export const GST_DRIVER_ONLY_PCT = 18;
export const GST_WITH_CAR_PCT = 5;

export const CAR_TYPE_OPTIONS = [
  { value: 'HATCHBACK', label: 'Hatchback' }, { value: 'SEDAN', label: 'Sedan' }, { value: 'SUV', label: 'SUV' },
  { value: 'MUV', label: 'MUV (Innova, Ertiga)' }, { value: 'LUXURY', label: 'Luxury' }, { value: 'TEMPO_TRAVELLER', label: 'Tempo Traveller' },
];
export const FUEL_TYPE_OPTIONS = [
  { value: 'PETROL', label: 'Petrol' }, { value: 'DIESEL', label: 'Diesel' }, { value: 'CNG', label: 'CNG' }, { value: 'EV', label: 'Electric' },
];
export const FUEL_MODE_OPTIONS: { value: FuelMode; label: string; hint: string }[] = [
  { value: 'INCLUDED',      label: 'Fuel included',          hint: 'Your km / daily rate already covers fuel.' },
  { value: 'CUSTOMER_PAYS', label: 'Without fuel',           hint: 'Customer fills the tank at the pump. Not on the bill.' },
  { value: 'BY_MILEAGE',    label: 'Fuel billed by mileage', hint: 'Bill = km driven ÷ your car\'s mileage × fuel price.' },
];

export const rupees = (paise: number) => {
  const r = Math.floor(paise / 100), p = paise % 100;
  const s = r.toLocaleString('en-IN');
  return `₹${p === 0 ? s : `${s}.${String(p).padStart(2, '0')}`}`;
};

export function isNightShift(slot: string, hours: number): boolean {
  if (!/^\d{1,2}:\d{2}$/.test(slot || '')) return false;
  const [h, m] = slot.split(':').map(Number);
  const start = h + m / 60;
  return start < 6 || start + hours > 22;
}

const trimNum = (d: number) => (Number.isInteger(d) ? String(d) : String(d));

/** Mirrors DriverRateCard.estimate. Throws Error with a readable message. */
export function estimateTrip(card: RateCard, t: TripInput): Estimate {
  const local = t.mode === 'LOCAL';
  const days = local ? 1 : t.days;
  if (!local && (days < 1 || days > 15)) throw new Error('Outstation trips are 1 to 15 days');
  if (local && (t.hours < 1 || t.hours > 16)) throw new Error('In-city trips are 1 to 16 hours');
  if (t.km < 0 || t.km > 1500 * days) throw new Error('Check the distance (km)');
  const nights = days - 1;
  const lines: EstimateLine[] = [];
  const notes: string[] = [];
  let gstPct: number;

  if (t.service === 'DRIVER_ONLY') {
    const d = card.driverOnly;
    if (!d) throw new Error("This partner doesn't offer a driver for your car");
    gstPct = GST_DRIVER_ONLY_PCT;
    if (local) {
      lines.push({ label: `Driver, first ${d.baseHours} hrs`, paise: d.hourlyBasePaise });
      const extra = Math.max(0, t.hours - d.baseHours);
      if (extra > 0) lines.push({ label: `Extra ${extra} hr${extra > 1 ? 's' : ''} × ${rupees(d.extraHourPaise)}`, paise: extra * d.extraHourPaise });
      if (d.nightChargePaise > 0 && isNightShift(t.pickupSlot, t.hours)) lines.push({ label: 'Night charge', paise: d.nightChargePaise });
    } else {
      if (d.outstationDayPaise <= 0) throw new Error("This partner's drivers don't take outstation trips");
      lines.push({ label: `Driver, ${days} day${days > 1 ? 's' : ''} × ${rupees(d.outstationDayPaise)}`, paise: days * d.outstationDayPaise });
      if (nights > 0 && d.nightAllowancePaise > 0) lines.push({ label: `Night allowance, ${nights} × ${rupees(d.nightAllowancePaise)}`, paise: nights * d.nightAllowancePaise });
    }
    notes.push('Your car. Fuel, tolls and parking are paid by you.');
  } else {
    const c = card.cars.find(x => x.id === t.carId);
    if (!c) throw new Error("Choose one of the partner's cars");
    gstPct = GST_WITH_CAR_PCT;
    if (c.pricing === 'PER_KM') {
      const min = local ? (c.minKmLocal ?? 0) : (c.minKmPerDay ?? 0) * days;
      const chargeable = Math.max(t.km, min);
      const why = chargeable > t.km ? ` (minimum ${min} km)` : '';
      lines.push({ label: `${chargeable} km × ${rupees(c.perKmPaise ?? 0)}${why}`, paise: chargeable * (c.perKmPaise ?? 0) });
    } else {
      const incl = (c.kmIncludedPerDay ?? 0) * days;
      lines.push({ label: `Car rent, ${days} day${days > 1 ? 's' : ''} × ${rupees(c.dailyRentPaise ?? 0)} (${incl} km included)`, paise: days * (c.dailyRentPaise ?? 0) });
      const extraKm = Math.max(0, t.km - incl);
      if (extraKm > 0) lines.push({ label: `Extra ${extraKm} km × ${rupees(c.extraKmPaise ?? 0)}`, paise: extraKm * (c.extraKmPaise ?? 0) });
    }
    if (c.driverAllowancePaise > 0) lines.push({ label: `Driver allowance, ${days} day${days > 1 ? 's' : ''} × ${rupees(c.driverAllowancePaise)}`, paise: days * c.driverAllowancePaise });
    if (nights > 0 && c.nightAllowancePaise > 0) lines.push({ label: `Night allowance, ${nights} × ${rupees(c.nightAllowancePaise)}`, paise: nights * c.nightAllowancePaise });
    if (c.fuel === 'INCLUDED') notes.push('Fuel included.');
    else if (c.fuel === 'CUSTOMER_PAYS') notes.push('Fuel not included: you pay for fuel at the pump.');
    else {
      const unit = c.fuelType === 'EV' ? 'kWh' : 'L';
      const fuel = Math.round(t.km / (c.mileageKmpl || 1) * (c.fuelPricePaise ?? 0));
      lines.push({ label: `Fuel, ${t.km} km ÷ ${trimNum(c.mileageKmpl ?? 0)} km/${unit} × ${rupees(c.fuelPricePaise ?? 0)}/${unit}`, paise: fuel });
    }
    notes.push('Tolls, parking and state permits are extra, at actuals.');
  }
  const subtotal = lines.reduce((s, l) => s + l.paise, 0);
  const gst = Math.round(subtotal * gstPct / 100);
  return { lines, subtotal, gstPct, gst, total: subtotal + gst, notes };
}

/** One-line "from" price for listing cards. */
export function fromPrice(card?: RateCard | null): string | null {
  if (!card) return null;
  const perKm = card.cars.filter(c => c.pricing === 'PER_KM').map(c => c.perKmPaise ?? 0).filter(Boolean);
  if (perKm.length) return `from ${rupees(Math.min(...perKm))}/km`;
  const daily = card.cars.filter(c => c.pricing === 'DAILY').map(c => c.dailyRentPaise ?? 0).filter(Boolean);
  if (daily.length) return `from ${rupees(Math.min(...daily))}/day`;
  if (card.driverOnly) return `driver from ${rupees(card.driverOnly.hourlyBasePaise)} / ${card.driverOnly.baseHours} hrs`;
  return null;
}

/** Plain-language summary of one car's rates. */
export function carRateLine(c: CarRates): string {
  const base = c.pricing === 'PER_KM'
    ? `${rupees(c.perKmPaise ?? 0)}/km · min ${c.minKmLocal ?? 0} km local, ${c.minKmPerDay ?? 0} km/day outstation`
    : `${rupees(c.dailyRentPaise ?? 0)}/day incl. ${c.kmIncludedPerDay ?? 0} km · extra ${rupees(c.extraKmPaise ?? 0)}/km`;
  const fuel = c.fuel === 'INCLUDED' ? 'fuel included'
    : c.fuel === 'CUSTOMER_PAYS' ? 'without fuel'
    : `fuel by mileage (${c.mileageKmpl} km/${c.fuelType === 'EV' ? 'kWh' : 'L'} × ${rupees(c.fuelPricePaise ?? 0)})`;
  const da = c.driverAllowancePaise ? ` · driver allowance ${rupees(c.driverAllowancePaise)}/day` : '';
  return `${base} · ${fuel}${da}`;
}
