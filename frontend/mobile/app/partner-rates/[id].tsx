import { useEffect, useMemo, useState } from 'react';
import {
  View, Text, ScrollView, TextInput, TouchableOpacity, StyleSheet, ActivityIndicator, Alert, Switch,
} from 'react-native';
import { useLocalSearchParams, Stack } from 'expo-router';
import { api } from '@/lib/api';
import { getAccessToken } from '@/lib/auth';
import {
  CAR_TYPE_OPTIONS, FUEL_TYPE_OPTIONS, FUEL_MODE_OPTIONS, RateCard, CarPricing, FuelMode, estimateTrip, rupees,
} from '@/lib/driverRates';

const ACCENT = '#ea580c';

// Form state keeps rupees as strings; converted to paise on save (same as the website's rates page).
type DriverForm = { enabled: boolean; base: string; baseHours: string; extraHour: string; night: string; outDay: string; nightAllow: string };
type CarForm = {
  id: string; name: string; carType: string; seats: string; fuelType: string; ac: boolean; pricing: CarPricing;
  perKm: string; minKmLocal: string; minKmPerDay: string; daily: string; kmIncl: string; extraKm: string;
  da: string; nightAllow: string; fuel: FuelMode; kmpl: string; fuelPrice: string;
};

const toPaise = (s: string) => Math.round((Number(s) || 0) * 100);
const toRs = (p?: number) => (p == null ? '' : String(p / 100));
const newId = () => `car${Math.random().toString(36).slice(2, 8)}`;
const EMPTY_DRIVER: DriverForm = { enabled: true, base: '499', baseHours: '4', extraHour: '100', night: '200', outDay: '1199', nightAllow: '300' };
const emptyCar = (): CarForm => ({
  id: newId(), name: '', carType: 'SEDAN', seats: '4', fuelType: 'DIESEL', ac: true, pricing: 'PER_KM',
  perKm: '13', minKmLocal: '80', minKmPerDay: '250', daily: '2500', kmIncl: '250', extraKm: '12',
  da: '300', nightAllow: '300', fuel: 'INCLUDED', kmpl: '15', fuelPrice: '95',
});

function cardToForm(card?: RateCard | null): { driver: DriverForm; cars: CarForm[]; terms: string } {
  const d = card?.driverOnly;
  return {
    driver: d ? { enabled: true, base: toRs(d.hourlyBasePaise), baseHours: String(d.baseHours), extraHour: toRs(d.extraHourPaise),
      night: toRs(d.nightChargePaise), outDay: toRs(d.outstationDayPaise), nightAllow: toRs(d.nightAllowancePaise) }
      : { ...EMPTY_DRIVER, enabled: !card },
    cars: (card?.cars ?? []).map(c => ({
      id: c.id, name: c.name, carType: c.carType, seats: String(c.seats), fuelType: c.fuelType, ac: c.ac, pricing: c.pricing,
      perKm: toRs(c.perKmPaise) || '13', minKmLocal: String(c.minKmLocal ?? 80), minKmPerDay: String(c.minKmPerDay ?? 250),
      daily: toRs(c.dailyRentPaise) || '2500', kmIncl: String(c.kmIncludedPerDay ?? 250), extraKm: toRs(c.extraKmPaise) || '12',
      da: toRs(c.driverAllowancePaise), nightAllow: toRs(c.nightAllowancePaise), fuel: c.fuel,
      kmpl: c.mileageKmpl != null ? String(c.mileageKmpl) : '15', fuelPrice: toRs(c.fuelPricePaise) || '95',
    })),
    terms: card?.terms ?? '',
  };
}

function formToCard(driver: DriverForm, cars: CarForm[], terms: string): RateCard {
  return {
    ...(driver.enabled ? { driverOnly: {
      enabled: true, hourlyBasePaise: toPaise(driver.base), baseHours: Number(driver.baseHours) || 0,
      extraHourPaise: toPaise(driver.extraHour), nightChargePaise: toPaise(driver.night),
      outstationDayPaise: toPaise(driver.outDay), nightAllowancePaise: toPaise(driver.nightAllow),
    } } : {}),
    cars: cars.map(c => ({
      id: c.id, name: c.name.trim(), carType: c.carType, seats: Number(c.seats) || 0, fuelType: c.fuelType, ac: c.ac, pricing: c.pricing,
      ...(c.pricing === 'PER_KM'
        ? { perKmPaise: toPaise(c.perKm), minKmLocal: Number(c.minKmLocal) || 0, minKmPerDay: Number(c.minKmPerDay) || 0 }
        : { dailyRentPaise: toPaise(c.daily), kmIncludedPerDay: Number(c.kmIncl) || 0, extraKmPaise: toPaise(c.extraKm) }),
      driverAllowancePaise: toPaise(c.da), nightAllowancePaise: toPaise(c.nightAllow), fuel: c.fuel,
      ...(c.fuel === 'BY_MILEAGE' ? { mileageKmpl: Number(c.kmpl) || 0, fuelPricePaise: toPaise(c.fuelPrice) } : {}),
    })),
    ...(terms.trim() ? { terms: terms.trim() } : {}),
  };
}

// Module-level so inputs keep focus across re-renders.
function Num({ label, value, onChange, suffix }: { label: string; value: string; onChange: (v: string) => void; suffix?: string }) {
  return (
    <View style={styles.numBox}>
      <Text style={styles.numLabel}>{label}{suffix ? ` (${suffix})` : ''}</Text>
      <TextInput style={styles.input} value={value} onChangeText={v => onChange(v.replace(/[^0-9.]/g, ''))} keyboardType="decimal-pad" />
    </View>
  );
}

function Pills<T extends string>({ value, options, onChange }: { value: T; options: { value: T; label: string }[]; onChange: (v: T) => void }) {
  return (
    <View style={styles.pillRow}>
      {options.map(o => (
        <TouchableOpacity key={o.value} style={[styles.pill, value === o.value && styles.pillOn]} onPress={() => onChange(o.value)}>
          <Text style={[styles.pillText, value === o.value && styles.pillTextOn]}>{o.label}</Text>
        </TouchableOpacity>
      ))}
    </View>
  );
}

/** Driver partner edits their rates: driver for the customer's car and/or their own cars. */
export default function PartnerRatesScreen() {
  const { id } = useLocalSearchParams<{ id: string }>();
  const [listing, setListing] = useState<any>(null);
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [driver, setDriver] = useState<DriverForm>(EMPTY_DRIVER);
  const [cars, setCars] = useState<CarForm[]>([]);
  const [terms, setTerms] = useState('');

  function hydrate(l: any) {
    setListing(l);
    const f = cardToForm(l.driverRates);
    setDriver(f.driver); setCars(f.cars); setTerms(f.terms);
  }

  useEffect(() => {
    (async () => {
      const token = await getAccessToken();
      if (!token) { setLoading(false); return; }
      try {
        const mine = await api.getMyServiceListings(token);
        const l = (mine ?? []).find((x: any) => x.id === id);
        if (l) hydrate(l);
      } finally { setLoading(false); }
    })();
  }, [id]);

  const setCar = (i: number, patch: Partial<CarForm>) => setCars(cs => cs.map((c, j) => (j === i ? { ...c, ...patch } : c)));

  const samples = useMemo(() => {
    try {
      const card = formToCard(driver, cars, terms);
      const out: { label: string; total: number }[] = [];
      if (card.driverOnly) out.push({ label: 'Driver only, 8 hrs in the city', total: estimateTrip(card, { service: 'DRIVER_ONLY', mode: 'LOCAL', hours: 8, days: 1, km: 0, pickupSlot: '10:00' }).total });
      for (const c of card.cars.slice(0, 3)) {
        if (!c.name) continue;
        out.push({ label: `${c.name}, 2-day outstation, 600 km`, total: estimateTrip(card, { service: 'WITH_CAR', carId: c.id, mode: 'OUTSTATION', hours: 0, days: 2, km: 600, pickupSlot: '06:00' }).total });
      }
      return out;
    } catch { return []; }
  }, [driver, cars, terms]);

  async function save() {
    if (!driver.enabled && cars.length === 0) { Alert.alert('Nothing offered', 'Offer driver-only service, at least one car, or both.'); return; }
    const missing = cars.findIndex(c => !c.name.trim());
    if (missing >= 0) { Alert.alert('Car model missing', `Car ${missing + 1}: enter the car model.`); return; }
    const token = await getAccessToken();
    if (!token) return;
    setSaving(true);
    try {
      hydrate(await api.setDriverRates(String(id), formToCard(driver, cars, terms), token));
      Alert.alert('Saved', 'New quotes use these rates straight away.');
    } catch (e: any) {
      Alert.alert('Could not save', e.message ?? 'Please check the values.');
    } finally { setSaving(false); }
  }

  if (loading) return <View style={styles.center}><ActivityIndicator color={ACCENT} size="large" /></View>;
  if (!listing) return <View style={styles.center}><Text style={styles.muted}>Listing not found in your account.</Text></View>;

  return (
    <ScrollView style={styles.container} contentContainerStyle={{ padding: 16, paddingBottom: 48 }}>
      <Stack.Screen options={{ title: 'Your rates' }} />
      <Text style={styles.intro}>{listing.businessName}: customers get an estimate from these rates. You confirm or change it before they pay. The final bill uses the odometer.</Text>

      <View style={styles.card}>
        <View style={styles.switchRow}>
          <View style={{ flex: 1 }}>
            <Text style={styles.cardTitle}>Driver for the customer's car</Text>
            <Text style={styles.hint}>You send a driver; the customer's car, fuel and tolls.</Text>
          </View>
          <Switch value={driver.enabled} onValueChange={v => setDriver({ ...driver, enabled: v })} />
        </View>
        {driver.enabled && (
          <View style={styles.grid}>
            <Num label="Base price" suffix="₹" value={driver.base} onChange={v => setDriver({ ...driver, base: v })} />
            <Num label="Hours in base" suffix="hrs" value={driver.baseHours} onChange={v => setDriver({ ...driver, baseHours: v })} />
            <Num label="Each extra hour" suffix="₹" value={driver.extraHour} onChange={v => setDriver({ ...driver, extraHour: v })} />
            <Num label="Night charge" suffix="₹" value={driver.night} onChange={v => setDriver({ ...driver, night: v })} />
            <Num label="Outstation / day (0 = none)" suffix="₹" value={driver.outDay} onChange={v => setDriver({ ...driver, outDay: v })} />
            <Num label="Night allowance" suffix="₹" value={driver.nightAllow} onChange={v => setDriver({ ...driver, nightAllow: v })} />
          </View>
        )}
      </View>

      <View style={styles.card}>
        <View style={styles.switchRow}>
          <View style={{ flex: 1 }}>
            <Text style={styles.cardTitle}>Your cars, with driver</Text>
            <Text style={styles.hint}>Per km or daily rental, with or without fuel.</Text>
          </View>
          <TouchableOpacity style={[styles.addBtn, cars.length >= 10 && { opacity: 0.4 }]} disabled={cars.length >= 10} onPress={() => setCars(cs => [...cs, emptyCar()])}>
            <Text style={styles.addBtnText}>+ Add car</Text>
          </TouchableOpacity>
        </View>
        {cars.length === 0 ? <Text style={styles.hint}>No cars yet.</Text> : null}
        {cars.map((c, i) => (
          <View key={c.id} style={styles.carBox}>
            <View style={styles.switchRow}>
              <TextInput style={[styles.input, { flex: 1, fontWeight: '700' }]} value={c.name} onChangeText={v => setCar(i, { name: v })}
                placeholder="Car model, e.g. Toyota Innova Crysta" placeholderTextColor="#9ca3af" maxLength={60} />
              <TouchableOpacity onPress={() => setCars(cs => cs.filter((_, j) => j !== i))}><Text style={styles.remove}>Remove</Text></TouchableOpacity>
            </View>
            <Text style={styles.numLabel}>Type</Text>
            <Pills value={c.carType} options={CAR_TYPE_OPTIONS} onChange={v => setCar(i, { carType: v })} />
            <Text style={styles.numLabel}>Fuel type</Text>
            <Pills value={c.fuelType} options={FUEL_TYPE_OPTIONS} onChange={v => setCar(i, { fuelType: v })} />
            <View style={styles.grid}>
              <Num label="Seats (excl. driver)" value={c.seats} onChange={v => setCar(i, { seats: v })} />
              <View style={[styles.numBox, styles.switchRow]}><Text style={styles.numLabel}>AC</Text><Switch value={c.ac} onValueChange={v => setCar(i, { ac: v })} /></View>
            </View>
            <Pills value={c.pricing} options={[{ value: 'PER_KM', label: 'Per km' }, { value: 'DAILY', label: 'Daily rental' }]} onChange={v => setCar(i, { pricing: v as CarPricing })} />
            {c.pricing === 'PER_KM' ? (
              <View style={styles.grid}>
                <Num label="Rate per km" suffix="₹" value={c.perKm} onChange={v => setCar(i, { perKm: v })} />
                <Num label="Min km, local trip" value={c.minKmLocal} onChange={v => setCar(i, { minKmLocal: v })} />
                <Num label="Min km / outstation day" value={c.minKmPerDay} onChange={v => setCar(i, { minKmPerDay: v })} />
              </View>
            ) : (
              <View style={styles.grid}>
                <Num label="Rent per day" suffix="₹" value={c.daily} onChange={v => setCar(i, { daily: v })} />
                <Num label="Km included / day" value={c.kmIncl} onChange={v => setCar(i, { kmIncl: v })} />
                <Num label="Each extra km" suffix="₹" value={c.extraKm} onChange={v => setCar(i, { extraKm: v })} />
              </View>
            )}
            <View style={styles.grid}>
              <Num label="Driver allowance / day" suffix="₹" value={c.da} onChange={v => setCar(i, { da: v })} />
              <Num label="Night allowance" suffix="₹" value={c.nightAllow} onChange={v => setCar(i, { nightAllow: v })} />
            </View>
            <Text style={styles.numLabel}>Fuel</Text>
            {FUEL_MODE_OPTIONS.map(f => (
              <TouchableOpacity key={f.value} style={[styles.fuelOpt, c.fuel === f.value && styles.fuelOptOn]} onPress={() => setCar(i, { fuel: f.value })}>
                <Text style={styles.fuelTitle}>{f.label}</Text>
                <Text style={styles.hint}>{f.hint}</Text>
              </TouchableOpacity>
            ))}
            {c.fuel === 'BY_MILEAGE' && (
              <View style={styles.grid}>
                <Num label={`Mileage (km/${c.fuelType === 'EV' ? 'kWh' : 'L'})`} value={c.kmpl} onChange={v => setCar(i, { kmpl: v })} />
                <Num label={`Fuel price / ${c.fuelType === 'EV' ? 'kWh' : 'L'}`} suffix="₹" value={c.fuelPrice} onChange={v => setCar(i, { fuelPrice: v })} />
              </View>
            )}
          </View>
        ))}
      </View>

      <View style={styles.card}>
        <Text style={styles.cardTitle}>Terms (optional)</Text>
        <TextInput style={[styles.input, { height: 80, textAlignVertical: 'top', marginTop: 8 }]} value={terms} onChangeText={setTerms} multiline maxLength={1000}
          placeholder="e.g. Toll, parking and state permit at actuals." placeholderTextColor="#9ca3af" />
      </View>

      {samples.length > 0 && (
        <View style={styles.card}>
          <Text style={styles.cardTitle}>What customers will see (incl. GST)</Text>
          {samples.map(s => (
            <View key={s.label} style={styles.sampleRow}><Text style={styles.hint}>{s.label}</Text><Text style={styles.sampleVal}>{rupees(s.total)}</Text></View>
          ))}
        </View>
      )}

      <TouchableOpacity style={[styles.saveBtn, saving && { opacity: 0.6 }]} disabled={saving || listing.status === 'SUSPENDED'} onPress={save}>
        <Text style={styles.saveText}>{saving ? 'Saving…' : 'Save rates'}</Text>
      </TouchableOpacity>
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  container: { flex: 1, backgroundColor: '#f9fafb' },
  center:    { flex: 1, alignItems: 'center', justifyContent: 'center', padding: 24 },
  muted:     { fontSize: 14, color: '#6b7280' },
  intro:     { fontSize: 12, color: '#4b5563', marginBottom: 12, lineHeight: 18 },
  card:      { backgroundColor: '#fff', borderRadius: 14, padding: 14, marginBottom: 12, borderWidth: 1, borderColor: '#e5e7eb' },
  cardTitle: { fontSize: 14, fontWeight: '800', color: '#111827' },
  hint:      { fontSize: 11, color: '#6b7280', marginTop: 2 },
  switchRow: { flexDirection: 'row', alignItems: 'center', gap: 10 },
  grid:      { flexDirection: 'row', flexWrap: 'wrap', gap: 10, marginTop: 8 },
  numBox:    { width: '47%' },
  numLabel:  { fontSize: 11, fontWeight: '700', color: '#4b5563', marginTop: 8, marginBottom: 4 },
  input:     { backgroundColor: '#fff', borderWidth: 1, borderColor: '#e5e7eb', borderRadius: 10, paddingHorizontal: 10, paddingVertical: 9, fontSize: 14, color: '#111827' },
  pillRow:   { flexDirection: 'row', flexWrap: 'wrap', gap: 6, marginTop: 4 },
  pill:      { paddingHorizontal: 10, paddingVertical: 6, borderRadius: 100, borderWidth: 1, borderColor: '#e5e7eb', backgroundColor: '#fff' },
  pillOn:    { backgroundColor: ACCENT, borderColor: ACCENT },
  pillText:  { fontSize: 12, color: '#374151', fontWeight: '600' },
  pillTextOn:{ color: '#fff' },
  carBox:    { borderTopWidth: 1, borderTopColor: '#f3f4f6', marginTop: 12, paddingTop: 12 },
  remove:    { color: '#dc2626', fontWeight: '700', fontSize: 12 },
  addBtn:    { backgroundColor: ACCENT, borderRadius: 8, paddingHorizontal: 12, paddingVertical: 8 },
  addBtnText:{ color: '#fff', fontWeight: '700', fontSize: 12 },
  fuelOpt:   { borderWidth: 1, borderColor: '#e5e7eb', borderRadius: 10, padding: 10, marginTop: 6 },
  fuelOptOn: { borderColor: ACCENT, backgroundColor: '#fff7ed' },
  fuelTitle: { fontSize: 13, fontWeight: '700', color: '#111827' },
  sampleRow: { flexDirection: 'row', justifyContent: 'space-between', marginTop: 6, gap: 10 },
  sampleVal: { fontSize: 13, fontWeight: '800', color: '#111827' },
  saveBtn:   { backgroundColor: ACCENT, borderRadius: 12, paddingVertical: 15, alignItems: 'center' },
  saveText:  { color: '#fff', fontSize: 16, fontWeight: '700' },
});
