import { useEffect, useMemo, useState } from 'react';
import {
  View, Text, ScrollView, TextInput, TouchableOpacity, StyleSheet, ActivityIndicator, Alert,
} from 'react-native';
import { useLocalSearchParams, useRouter, Stack } from 'expo-router';
import { api } from '@/lib/api';
import { getAccessToken } from '@/lib/auth';
import { RateCard, estimateTrip, rupees, carRateLine } from '@/lib/driverRates';
import { PICKUP_SLOTS, formatSlot } from '@/lib/driverCatalog';

const ACCENT = '#4f46e5';
type Service = 'DRIVER_ONLY' | 'WITH_CAR';
type Mode = 'LOCAL' | 'OUTSTATION';
const MY_CAR_TYPES = [
  { key: 'HATCHBACK', label: 'Hatchback' }, { key: 'SEDAN', label: 'Sedan' },
  { key: 'SUV', label: 'SUV / MUV' }, { key: 'LUXURY', label: 'Luxury' },
];

/**
 * Request a trip from one driver partner, priced from their rate card. The partner confirms
 * or adjusts the price, then the customer pays the advance from My bookings. The final bill
 * uses the odometer.
 */
export default function DriverPartnerScreen() {
  const { slug } = useLocalSearchParams<{ slug: string }>();
  const router = useRouter();
  const [listing, setListing] = useState<any>(null);
  const [loadError, setLoadError] = useState('');
  const card: RateCard | null = listing?.driverRates ?? null;

  const [service, setService] = useState<Service>('WITH_CAR');
  const [carId, setCarId] = useState('');
  const [mode, setMode] = useState<Mode>('LOCAL');
  const [hours, setHours] = useState(8);
  const [days, setDays] = useState(2);
  const [km, setKm] = useState('80');
  const [destination, setDestination] = useState('');
  const [myCar, setMyCar] = useState('SEDAN');
  const [gearbox, setGearbox] = useState('MANUAL');
  const [date, setDate] = useState('');
  const [slot, setSlot] = useState('');
  const [address, setAddress] = useState('');
  const [city, setCity] = useState('');
  const [pincode, setPincode] = useState('');
  const [name, setName] = useState('');
  const [phone, setPhone] = useState('');
  const [notes, setNotes] = useState('');
  const [sending, setSending] = useState(false);

  useEffect(() => {
    if (!slug) return;
    api.getStorefront(String(slug)).then((l: any) => {
      if (l?.serviceType !== 'DRIVER_HIRE') { setLoadError("This partner doesn't offer drivers."); return; }
      setListing(l);
      const c: RateCard | null = l.driverRates;
      if (c?.cars?.length) { setService('WITH_CAR'); setCarId(c.cars[0].id); }
      else if (c?.driverOnly) setService('DRIVER_ONLY');
    }).catch(() => setLoadError('Partner not found.'));
  }, [slug]);

  const kmNum = Math.max(0, Math.round(Number(km) || 0));
  const quote = useMemo(() => {
    if (!card) return { est: null as any, err: '' };
    try { return { est: estimateTrip(card, { service, carId, mode, hours, days, km: kmNum, pickupSlot: slot }), err: '' }; }
    catch (e: any) { return { est: null as any, err: e.message as string }; }
  }, [card, service, carId, mode, hours, days, kmNum, slot]);

  async function send() {
    if (!quote.est) return;
    if (!/^\d{4}-\d{2}-\d{2}$/.test(date) || !slot) { Alert.alert('Missing details', 'Enter the date (YYYY-MM-DD) and pick a pickup time.'); return; }
    if (mode === 'OUTSTATION' && destination.trim().length < 2) { Alert.alert('Missing details', 'Enter the destination.'); return; }
    if (!name || phone.length < 10 || !address || !city) { Alert.alert('Missing details', 'Fill name, phone, pickup address and city.'); return; }
    const token = await getAccessToken();
    if (!token) { router.push('/auth'); return; }
    setSending(true);
    try {
      const created = await api.bookDriverPartner(listing.id, {
        service, carId: service === 'WITH_CAR' ? carId : undefined, mode,
        hours: mode === 'LOCAL' ? hours : undefined, days: mode === 'OUTSTATION' ? days : undefined,
        estKm: kmNum, destination: mode === 'OUTSTATION' ? destination.trim() : undefined,
        customerCarType: service === 'DRIVER_ONLY' ? myCar : undefined,
        customerTransmission: service === 'DRIVER_ONLY' ? gearbox : undefined,
        date, pickupTime: slot, pickupAddress: address.trim(), city: city.trim(), pincode: pincode.trim(),
        customerName: name.trim(), customerPhone: phone, notes: notes.trim() || undefined,
      }, token);
      Alert.alert('Request sent', `${listing.businessName} will confirm the price. You'll get a notification to pay the advance.`,
        [{ text: 'View booking', onPress: () => router.replace(`/cook-booking/${created.id}?kind=event`) }]);
    } catch (e: any) {
      Alert.alert('Could not send the request', e.message ?? 'Please try again.');
    } finally {
      setSending(false);
    }
  }

  if (loadError) return <View style={styles.center}><Text style={styles.muted}>{loadError}</Text></View>;
  if (!listing) return <View style={styles.center}><ActivityIndicator color={ACCENT} size="large" /></View>;
  if (!card) return (
    <View style={styles.center}>
      <Text style={styles.muted}>{listing.businessName} hasn't published rates yet.</Text>
      <TouchableOpacity onPress={() => router.replace('/driver-book')}><Text style={styles.link}>Book a BhramanKaro driver instead</Text></TouchableOpacity>
    </View>
  );

  const Pill = ({ on, label, onPress }: { on: boolean; label: string; onPress: () => void }) => (
    <TouchableOpacity style={[styles.pill, on && styles.pillActive]} onPress={onPress}>
      <Text style={[styles.pillText, on && styles.pillTextActive]}>{label}</Text>
    </TouchableOpacity>
  );

  return (
    <ScrollView style={styles.container} contentContainerStyle={{ padding: 16, paddingBottom: 40 }}>
      <Stack.Screen options={{ title: listing.businessName }} />
      <Text style={styles.intro}>Send a request with an estimate. {listing.businessName} confirms or adjusts the price, then you pay the advance. The final bill uses the odometer.</Text>

      {card.driverOnly && card.cars.length > 0 && (
        <View style={styles.pillRow}>
          <Pill on={service === 'WITH_CAR'} label="🚘 Car with driver" onPress={() => setService('WITH_CAR')} />
          <Pill on={service === 'DRIVER_ONLY'} label="🔑 Driver for my car" onPress={() => setService('DRIVER_ONLY')} />
        </View>
      )}

      {service === 'WITH_CAR' ? (
        <>
          <Text style={styles.label}>Choose a car</Text>
          {card.cars.map(c => (
            <TouchableOpacity key={c.id} style={[styles.carRow, carId === c.id && styles.carRowOn]} onPress={() => setCarId(c.id)}>
              <Text style={styles.carName}>{c.name} <Text style={styles.carMeta}>· {c.seats} seats · {c.ac ? 'AC' : 'Non-AC'} · {c.fuelType.toLowerCase()}</Text></Text>
              <Text style={styles.carRates}>{carRateLine(c)}</Text>
            </TouchableOpacity>
          ))}
        </>
      ) : (
        <>
          <Text style={styles.label}>Your car</Text>
          <View style={styles.pillRow}>{MY_CAR_TYPES.map(o => <Pill key={o.key} on={myCar === o.key} label={o.label} onPress={() => setMyCar(o.key)} />)}</View>
          <View style={styles.pillRow}>
            <Pill on={gearbox === 'MANUAL'} label="Manual" onPress={() => setGearbox('MANUAL')} />
            <Pill on={gearbox === 'AUTOMATIC'} label="Automatic" onPress={() => setGearbox('AUTOMATIC')} />
          </View>
        </>
      )}

      <View style={styles.pillRow}>
        <Pill on={mode === 'LOCAL'} label="🏙️ In the city" onPress={() => { setMode('LOCAL'); if (kmNum > 300) setKm('80'); }} />
        <Pill on={mode === 'OUTSTATION'} label="🛣️ Outstation" onPress={() => { setMode('OUTSTATION'); if (kmNum < 100) setKm('300'); }} />
      </View>
      {mode === 'LOCAL' ? (
        <>
          <Text style={styles.label}>Hours</Text>
          <View style={styles.pillRow}>{[4, 6, 8, 10, 12, 16].map(h => <Pill key={h} on={hours === h} label={`${h}h`} onPress={() => setHours(h)} />)}</View>
        </>
      ) : (
        <View style={styles.row}>
          <Field label="Destination *" flex><TextInput style={styles.input} value={destination} onChangeText={setDestination} placeholder="e.g. Mysuru" placeholderTextColor="#9ca3af" maxLength={100} /></Field>
          <Field label="Days (incl. return)" flex><TextInput style={styles.input} value={String(days)} onChangeText={v => setDays(Math.min(15, Math.max(1, Number(v.replace(/\D/g, '')) || 1)))} keyboardType="numeric" maxLength={2} /></Field>
        </View>
      )}
      {service === 'WITH_CAR' && (
        <Field label={`Approximate total km${mode === 'OUTSTATION' ? ' (round trip)' : ''}`}>
          <TextInput style={styles.input} value={km} onChangeText={v => setKm(v.replace(/\D/g, ''))} keyboardType="numeric" maxLength={5} />
          <Text style={styles.hint}>Only for the estimate. You pay for the km actually driven.</Text>
        </Field>
      )}

      <Field label={mode === 'LOCAL' ? 'Date *' : 'Start date *'}><TextInput style={styles.input} value={date} onChangeText={setDate} placeholder="YYYY-MM-DD" placeholderTextColor="#9ca3af" /></Field>
      <Text style={styles.label}>Pickup time</Text>
      <View style={styles.pillRow}>{PICKUP_SLOTS.map(s => <Pill key={s} on={slot === s} label={formatSlot(s)} onPress={() => setSlot(s)} />)}</View>

      <Field label="Pickup address *"><TextInput style={[styles.input, styles.textarea]} value={address} onChangeText={setAddress} placeholder="Pickup address" placeholderTextColor="#9ca3af" multiline /></Field>
      <View style={styles.row}>
        <Field label="City *" flex><TextInput style={styles.input} value={city} onChangeText={setCity} placeholder="City" placeholderTextColor="#9ca3af" /></Field>
        <Field label="Pincode" flex><TextInput style={styles.input} value={pincode} onChangeText={setPincode} placeholder="6-digit" placeholderTextColor="#9ca3af" keyboardType="numeric" maxLength={6} /></Field>
      </View>
      <View style={styles.row}>
        <Field label="Your name *" flex><TextInput style={styles.input} value={name} onChangeText={setName} placeholder="Full name" placeholderTextColor="#9ca3af" /></Field>
        <Field label="Phone *" flex><TextInput style={styles.input} value={phone} onChangeText={setPhone} placeholder="10-digit" placeholderTextColor="#9ca3af" keyboardType="phone-pad" maxLength={10} /></Field>
      </View>
      <Field label="Notes"><TextInput style={[styles.input, styles.textarea]} value={notes} onChangeText={setNotes} placeholder="Route, stops, luggage" placeholderTextColor="#9ca3af" multiline maxLength={500} /></Field>

      <View style={styles.priceBox}>
        <Text style={styles.priceTitle}>Estimate</Text>
        {quote.err ? <Text style={styles.warn}>{quote.err}</Text> : null}
        {quote.est && (
          <>
            {quote.est.lines.map((l: any, i: number) => (
              <View key={i} style={styles.lineRow}><Text style={styles.lineLabel}>{l.label}</Text><Text style={styles.lineVal}>{rupees(l.paise)}</Text></View>
            ))}
            <View style={styles.lineRow}><Text style={styles.lineLabel}>GST {quote.est.gstPct}%</Text><Text style={styles.lineVal}>{rupees(quote.est.gst)}</Text></View>
            <View style={[styles.lineRow, styles.totalRow]}><Text style={styles.totalLabel}>Estimated total</Text><Text style={styles.totalLabel}>{rupees(quote.est.total)}</Text></View>
            {quote.est.notes.map((n: string) => <Text key={n} style={styles.hint}>{n}</Text>)}
            <Text style={styles.payNow}>Pay now: ₹0. You pay the advance after {listing.businessName} confirms.</Text>
          </>
        )}
        {card.terms ? <Text style={styles.hint}>{card.terms}</Text> : null}
      </View>

      <TouchableOpacity style={[styles.primaryBtn, (sending || !quote.est) && { opacity: 0.6 }]} disabled={sending || !quote.est} onPress={send}>
        {sending ? <ActivityIndicator color="#fff" /> : <Text style={styles.primaryBtnText}>Send booking request</Text>}
      </TouchableOpacity>
    </ScrollView>
  );
}

function Field({ label, children, flex }: { label: string; children: React.ReactNode; flex?: boolean }) {
  return <View style={[styles.field, flex && { flex: 1 }]}><Text style={styles.label}>{label}</Text>{children}</View>;
}

const styles = StyleSheet.create({
  container:  { flex: 1, backgroundColor: '#f9fafb' },
  center:     { flex: 1, backgroundColor: '#f9fafb', alignItems: 'center', justifyContent: 'center', padding: 24 },
  muted:      { fontSize: 14, color: '#6b7280', textAlign: 'center' },
  link:       { color: ACCENT, fontWeight: '700', marginTop: 12 },
  intro:      { fontSize: 13, color: '#4b5563', marginBottom: 12 },
  field:      { marginBottom: 14 },
  label:      { fontSize: 13, fontWeight: '700', color: '#374151', marginBottom: 6, marginTop: 4 },
  input:      { backgroundColor: '#fff', borderWidth: 1, borderColor: '#e5e7eb', borderRadius: 10, paddingHorizontal: 12, paddingVertical: 11, fontSize: 14, color: '#111827' },
  textarea:   { height: 70, textAlignVertical: 'top' },
  row:        { flexDirection: 'row', gap: 12 },
  pillRow:    { flexDirection: 'row', gap: 8, flexWrap: 'wrap', marginBottom: 10 },
  pill:       { paddingHorizontal: 12, paddingVertical: 7, borderRadius: 100, borderWidth: 1, borderColor: '#e5e7eb', backgroundColor: '#fff' },
  pillActive: { backgroundColor: ACCENT, borderColor: ACCENT },
  pillText:   { fontSize: 12, fontWeight: '600', color: '#374151' },
  pillTextActive: { color: '#fff' },
  carRow:     { backgroundColor: '#fff', borderRadius: 12, padding: 12, marginBottom: 8, borderWidth: 1, borderColor: '#e5e7eb' },
  carRowOn:   { borderColor: ACCENT, backgroundColor: '#eef2ff' },
  carName:    { fontSize: 14, fontWeight: '700', color: '#111827' },
  carMeta:    { fontSize: 11, fontWeight: '400', color: '#6b7280' },
  carRates:   { fontSize: 11, color: '#4b5563', marginTop: 3 },
  hint:       { fontSize: 11, color: '#6b7280', marginTop: 4 },
  warn:       { fontSize: 12, color: '#b45309', marginBottom: 6 },
  priceBox:   { backgroundColor: '#fff', borderRadius: 12, padding: 14, marginVertical: 12, borderWidth: 1, borderColor: '#f3f4f6' },
  priceTitle: { fontSize: 14, fontWeight: '800', color: '#111827', marginBottom: 8 },
  lineRow:    { flexDirection: 'row', justifyContent: 'space-between', gap: 10, marginBottom: 4 },
  lineLabel:  { fontSize: 12, color: '#4b5563', flex: 1 },
  lineVal:    { fontSize: 12, fontWeight: '700', color: '#111827' },
  totalRow:   { borderTopWidth: 1, borderTopColor: '#e5e7eb', paddingTop: 6, marginTop: 4 },
  totalLabel: { fontSize: 14, fontWeight: '800', color: '#111827' },
  payNow:     { fontSize: 11, color: ACCENT, backgroundColor: '#eef2ff', padding: 8, borderRadius: 8, marginTop: 8 },
  primaryBtn: { backgroundColor: ACCENT, borderRadius: 12, paddingVertical: 15, alignItems: 'center', marginTop: 4 },
  primaryBtnText: { color: '#fff', fontSize: 16, fontWeight: '700' },
});
