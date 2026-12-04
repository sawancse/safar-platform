import { useMemo, useState } from 'react';
import {
  View, Text, ScrollView, TextInput, TouchableOpacity, StyleSheet, ActivityIndicator, Alert, Modal,
} from 'react-native';
import { useLocalSearchParams, useRouter, Stack } from 'expo-router';
import { api } from '@/lib/api';
import { getAccessToken } from '@/lib/auth';
import { formatPaise } from '@/lib/utils';
import CookPaymentWebView from '@/components/CookPaymentWebView';
import {
  MODES, CAR_TYPES, TRANSMISSIONS, USE_CASES, PICKUP_SLOTS, LOCAL_HOURS, MAX_DRIVERS, OUTSTATION_MAX_DAYS,
  formatSlot, computeDriverPrice, isNightShift, DriverMode, CarType, Transmission,
} from '@/lib/driverCatalog';

const ACCENT = '#4f46e5';

/** Quick book a BhramanKaro driver for the customer's own car (platform rates, priced by the server). */
export default function DriverBookScreen() {
  const { mode: preMode } = useLocalSearchParams<{ mode?: string }>();
  const router = useRouter();

  const [mode, setMode] = useState<DriverMode>(preMode === 'outstation' ? 'outstation' : 'local');
  const [count, setCount] = useState(1);
  const [hours, setHours] = useState(4);
  const [days, setDays] = useState(1);
  const [destination, setDestination] = useState('');
  const [carType, setCarType] = useState<CarType>('SEDAN');
  const [transmission, setTransmission] = useState<Transmission>('MANUAL');
  const [carModel, setCarModel] = useState('');
  const [useCase, setUseCase] = useState(preMode === 'outstation' ? 'ROAD_TRIP' : 'CITY_ERRANDS');
  const [date, setDate] = useState('');
  const [slot, setSlot] = useState('');
  const [address, setAddress] = useState('');
  const [city, setCity] = useState('');
  const [pincode, setPincode] = useState('');
  const [name, setName] = useState('');
  const [phone, setPhone] = useState('');
  const [email, setEmail] = useState('');
  const [notes, setNotes] = useState('');

  const [submitting, setSubmitting] = useState(false);
  const [payOrder, setPayOrder] = useState<any>(null);
  const [done, setDone] = useState<any>(null);

  const spec = MODES[mode];
  const quote = useMemo(() => computeDriverPrice({ mode, count, hours, days, carType, slot }), [mode, count, hours, days, carType, slot]);
  const night = mode === 'local' && !!slot && isNightShift(slot, hours);
  const carObj = CAR_TYPES.find(c => c.key === carType);
  const useCaseObj = USE_CASES.find(u => u.key === useCase);

  async function submit() {
    if (!quote) return;
    if (!/^\d{4}-\d{2}-\d{2}$/.test(date) || !slot) { Alert.alert('Missing details', 'Enter the date (YYYY-MM-DD) and pick a pickup time.'); return; }
    if (mode === 'outstation' && destination.trim().length < 2) { Alert.alert('Missing details', 'Enter the destination city.'); return; }
    if (!name || phone.length < 10 || !address || !city || !pincode) {
      Alert.alert('Missing details', 'Fill name, phone, pickup address, city and pincode.'); return;
    }
    const token = await getAccessToken();
    if (!token) { router.push('/auth'); return; }
    setSubmitting(true);
    try {
      // The server recomputes the price from these fields and replaces the breakdown.
      const menuDescription = JSON.stringify({
        type: 'DRIVER_HIRE', mode: spec.apiMode, modeLabel: spec.label, count,
        ...(mode === 'local' ? { hours } : { days, destination: destination.trim() }),
        carType, carTypeLabel: carObj?.label, transmission, carModel: carModel.trim() || undefined,
        useCase, useCaseLabel: useCaseObj?.label, pickupSlot: slot, breakdown: quote,
      });
      const booking = await api.createEventBooking({
        eventType: useCase, eventDate: date, eventTime: slot,
        durationHours: mode === 'local' ? hours : days * 12, guestCount: count,
        venueAddress: address, city, pincode, customerName: name, customerPhone: phone, customerEmail: email,
        menuDescription, specialRequests: notes, decorationRequired: false, cakeRequired: false,
      }, token);
      // Charge the server's advance, not the on-screen estimate.
      const order = await api.createCookPaymentOrder(booking.id, booking.advanceAmountPaise ?? quote.advance, token);
      setPayOrder({ order, booking });
    } catch (e: any) {
      Alert.alert('Booking failed', e.message ?? 'Please try again.');
    } finally {
      setSubmitting(false);
    }
  }

  async function onPaymentSuccess(res: { paymentId: string; orderId: string }) {
    const token = await getAccessToken();
    const booking = payOrder.booking;
    try {
      if (token) await api.markEventAdvancePaid(booking.id, res.orderId, res.paymentId, token);
      setPayOrder(null);
      setDone(booking);
    } catch (e: any) {
      Alert.alert('Payment confirmation pending', (e.message ?? '') + '\nIf money was taken it is safe; your booking updates within a few minutes.');
      setPayOrder(null);
    }
  }

  if (payOrder) {
    return (
      <Modal visible animationType="slide">
        <CookPaymentWebView
          order={payOrder.order}
          prefill={{ name, email, phone }}
          onSuccess={onPaymentSuccess}
          onFailure={(err) => { Alert.alert('Payment failed', err); setPayOrder(null); }}
          onDismiss={() => setPayOrder(null)}
        />
      </Modal>
    );
  }

  if (done) {
    return (
      <View style={styles.center}>
        <Stack.Screen options={{ title: 'Booked' }} />
        <Text style={{ fontSize: 56 }}>🚗</Text>
        <Text style={styles.successTitle}>Driver booked!</Text>
        {done.bookingRef ? <Text style={styles.successRef}>Ref: {done.bookingRef}</Text> : null}
        <Text style={styles.successMsg}>We'll share the driver's details before pickup. Share your start OTP when the driver arrives. Balance is paid on the day.</Text>
        <TouchableOpacity style={styles.primaryBtn} onPress={() => router.replace('/cook-bookings')}>
          <Text style={styles.primaryBtnText}>View my bookings</Text>
        </TouchableOpacity>
      </View>
    );
  }

  const Pill = ({ on, label, onPress }: { on: boolean; label: string; onPress: () => void }) => (
    <TouchableOpacity style={[styles.pill, on && styles.pillActive]} onPress={onPress}>
      <Text style={[styles.pillText, on && styles.pillTextActive]}>{label}</Text>
    </TouchableOpacity>
  );

  return (
    <ScrollView style={styles.container} contentContainerStyle={{ padding: 16, paddingBottom: 40 }}>
      <Stack.Screen options={{ title: 'Hire a driver' }} />
      <Text style={styles.intro}>A verified driver for your own car. Fuel, tolls and parking are paid by you.</Text>

      <Text style={styles.label}>Trip type</Text>
      <View style={styles.row}>
        {Object.values(MODES).map(m => (
          <TouchableOpacity key={m.key} style={[styles.modeCard, mode === m.key && styles.modeCardOn]}
            onPress={() => { setMode(m.key); setUseCase(m.key === 'outstation' ? 'ROAD_TRIP' : 'CITY_ERRANDS'); }}>
            <Text style={styles.modeTitle}>{m.icon} {m.label}</Text>
            <Text style={styles.modeSub}>{m.priceLine}</Text>
          </TouchableOpacity>
        ))}
      </View>

      {mode === 'local' ? (
        <>
          <Text style={styles.label}>How many hours?</Text>
          <View style={styles.pillRow}>{LOCAL_HOURS.map(h => <Pill key={h} on={hours === h} label={`${h} hrs`} onPress={() => setHours(h)} />)}</View>
        </>
      ) : (
        <>
          <Field label="Destination city *"><TextInput style={styles.input} value={destination} onChangeText={setDestination} placeholder="e.g. Mysuru" placeholderTextColor="#9ca3af" maxLength={100} /></Field>
          <Text style={styles.label}>Days (incl. return): {days}</Text>
          <View style={styles.stepper}>
            <TouchableOpacity style={styles.stepBtn} onPress={() => setDays(d => Math.max(1, d - 1))}><Text style={styles.stepText}>−</Text></TouchableOpacity>
            <Text style={styles.stepVal}>{days} day{days > 1 ? 's' : ''} · {days - 1} night{days - 1 === 1 ? '' : 's'}</Text>
            <TouchableOpacity style={styles.stepBtn} onPress={() => setDays(d => Math.min(OUTSTATION_MAX_DAYS, d + 1))}><Text style={styles.stepText}>+</Text></TouchableOpacity>
          </View>
        </>
      )}

      <Text style={styles.label}>Your car</Text>
      <View style={styles.pillRow}>{CAR_TYPES.map(c => <Pill key={c.key} on={carType === c.key} label={c.label} onPress={() => setCarType(c.key)} />)}</View>
      <View style={styles.pillRow}>{TRANSMISSIONS.map(t => <Pill key={t.key} on={transmission === t.key} label={t.label} onPress={() => setTransmission(t.key)} />)}</View>
      <Field label="Car model (optional)"><TextInput style={styles.input} value={carModel} onChangeText={setCarModel} placeholder="e.g. Honda City 2021" placeholderTextColor="#9ca3af" maxLength={60} /></Field>

      <Text style={styles.label}>Drivers: {count}</Text>
      <View style={styles.stepper}>
        <TouchableOpacity style={styles.stepBtn} onPress={() => setCount(c => Math.max(1, c - 1))}><Text style={styles.stepText}>−</Text></TouchableOpacity>
        <Text style={styles.stepVal}>{count} driver{count > 1 ? 's' : ''} (one per car)</Text>
        <TouchableOpacity style={styles.stepBtn} onPress={() => setCount(c => Math.min(MAX_DRIVERS, c + 1))}><Text style={styles.stepText}>+</Text></TouchableOpacity>
      </View>

      <Text style={styles.label}>What is it for?</Text>
      <View style={styles.pillRow}>{USE_CASES.map(u => <Pill key={u.key} on={useCase === u.key} label={`${u.icon} ${u.label}`} onPress={() => setUseCase(u.key)} />)}</View>

      <Field label={mode === 'local' ? 'Date *' : 'Start date *'}><TextInput style={styles.input} value={date} onChangeText={setDate} placeholder="YYYY-MM-DD" placeholderTextColor="#9ca3af" /></Field>
      <Text style={styles.label}>Pickup time</Text>
      <View style={styles.pillRow}>{PICKUP_SLOTS.map(s => <Pill key={s} on={slot === s} label={formatSlot(s)} onPress={() => setSlot(s)} />)}</View>
      {night ? <Text style={styles.warn}>Before 6 am or past 10 pm: + ₹200 night charge per driver.</Text> : null}

      <Field label="Your name *"><TextInput style={styles.input} value={name} onChangeText={setName} placeholder="Full name" placeholderTextColor="#9ca3af" /></Field>
      <Field label="Phone *"><TextInput style={styles.input} value={phone} onChangeText={setPhone} placeholder="10-digit mobile" placeholderTextColor="#9ca3af" keyboardType="phone-pad" maxLength={10} /></Field>
      <Field label="Email (optional)"><TextInput style={styles.input} value={email} onChangeText={setEmail} placeholder="you@example.com" placeholderTextColor="#9ca3af" keyboardType="email-address" autoCapitalize="none" /></Field>
      <Field label="Pickup address *"><TextInput style={[styles.input, styles.textarea]} value={address} onChangeText={setAddress} placeholder="Where the car is parked" placeholderTextColor="#9ca3af" multiline /></Field>
      <View style={styles.row}>
        <Field label="City *" flex><TextInput style={styles.input} value={city} onChangeText={setCity} placeholder="City" placeholderTextColor="#9ca3af" /></Field>
        <Field label="Pincode *" flex><TextInput style={styles.input} value={pincode} onChangeText={setPincode} placeholder="6-digit" placeholderTextColor="#9ca3af" keyboardType="numeric" maxLength={6} /></Field>
      </View>
      <Field label="Notes for the driver"><TextInput style={[styles.input, styles.textarea]} value={notes} onChangeText={setNotes} placeholder="Stops, flight number, language" placeholderTextColor="#9ca3af" multiline maxLength={500} /></Field>

      {quote && (
        <View style={styles.priceBox}>
          <Text style={styles.priceLine}>Driver fee <Text style={styles.priceVal}>{formatPaise(quote.driverFee)}</Text></Text>
          {quote.luxurySurcharge > 0 && <Text style={styles.priceLine}>Luxury car (+25%) <Text style={styles.priceVal}>{formatPaise(quote.luxurySurcharge)}</Text></Text>}
          {quote.nightCharges > 0 && <Text style={styles.priceLine}>{mode === 'local' ? 'Night charge' : 'Night allowance'} <Text style={styles.priceVal}>{formatPaise(quote.nightCharges)}</Text></Text>}
          <Text style={styles.priceLine}>GST 18% <Text style={styles.priceVal}>{formatPaise(quote.gst)}</Text></Text>
          <Text style={[styles.priceLine, styles.priceTotal]}>Total <Text style={styles.priceVal}>{formatPaise(quote.total)}</Text></Text>
          <Text style={styles.priceLine}>Pay now (60%) <Text style={styles.priceAdvance}>{formatPaise(quote.advance)}</Text></Text>
          <Text style={styles.priceHint}>Balance {formatPaise(quote.balance)} on the day. Fuel, tolls and parking are yours.</Text>
        </View>
      )}

      <TouchableOpacity style={[styles.primaryBtn, submitting && { opacity: 0.6 }]} disabled={submitting || !quote} onPress={submit}>
        {submitting ? <ActivityIndicator color="#fff" /> : <Text style={styles.primaryBtnText}>{quote ? `Pay 60% advance (${formatPaise(quote.advance)})` : 'Choose your trip'}</Text>}
      </TouchableOpacity>
    </ScrollView>
  );
}

function Field({ label, children, flex }: { label: string; children: React.ReactNode; flex?: boolean }) {
  return <View style={[styles.field, flex && { flex: 1 }]}><Text style={styles.label}>{label}</Text>{children}</View>;
}

const styles = StyleSheet.create({
  container:   { flex: 1, backgroundColor: '#f9fafb' },
  center:      { flex: 1, backgroundColor: '#f9fafb', alignItems: 'center', justifyContent: 'center', padding: 24 },
  intro:       { fontSize: 13, color: '#4b5563', marginBottom: 12 },
  field:       { marginBottom: 14 },
  label:       { fontSize: 13, fontWeight: '700', color: '#374151', marginBottom: 6, marginTop: 4 },
  input:       { backgroundColor: '#fff', borderWidth: 1, borderColor: '#e5e7eb', borderRadius: 10, paddingHorizontal: 12, paddingVertical: 11, fontSize: 14, color: '#111827' },
  textarea:    { height: 80, textAlignVertical: 'top' },
  row:         { flexDirection: 'row', gap: 12 },
  pillRow:     { flexDirection: 'row', gap: 8, flexWrap: 'wrap', marginBottom: 10 },
  pill:        { paddingHorizontal: 12, paddingVertical: 7, borderRadius: 100, borderWidth: 1, borderColor: '#e5e7eb', backgroundColor: '#fff' },
  pillActive:  { backgroundColor: ACCENT, borderColor: ACCENT },
  pillText:    { fontSize: 12, fontWeight: '600', color: '#374151' },
  pillTextActive: { color: '#fff' },
  modeCard:    { flex: 1, backgroundColor: '#fff', borderWidth: 1, borderColor: '#e5e7eb', borderRadius: 12, padding: 12, marginBottom: 10 },
  modeCardOn:  { borderColor: ACCENT, backgroundColor: '#eef2ff' },
  modeTitle:   { fontSize: 13, fontWeight: '700', color: '#111827' },
  modeSub:     { fontSize: 11, color: '#6b7280', marginTop: 3 },
  stepper:     { flexDirection: 'row', alignItems: 'center', gap: 12, marginBottom: 12 },
  stepBtn:     { width: 40, height: 40, borderRadius: 10, backgroundColor: '#fff', borderWidth: 1, borderColor: '#e5e7eb', alignItems: 'center', justifyContent: 'center' },
  stepText:    { fontSize: 20, fontWeight: '800', color: '#374151' },
  stepVal:     { fontSize: 13, color: '#374151', fontWeight: '600' },
  warn:        { fontSize: 11, color: '#b45309', marginBottom: 10 },
  priceBox:    { backgroundColor: '#fff', borderRadius: 12, padding: 14, marginVertical: 12, borderWidth: 1, borderColor: '#f3f4f6' },
  priceLine:   { fontSize: 13, color: '#374151', marginBottom: 4 },
  priceVal:    { fontWeight: '700', color: '#111827' },
  priceTotal:  { fontSize: 15, fontWeight: '800', marginTop: 4 },
  priceAdvance:{ fontWeight: '800', color: ACCENT },
  priceHint:   { fontSize: 11, color: '#6b7280', marginTop: 6 },
  primaryBtn:  { backgroundColor: ACCENT, borderRadius: 12, paddingVertical: 15, alignItems: 'center', marginTop: 4 },
  primaryBtnText: { color: '#fff', fontSize: 16, fontWeight: '700' },
  successTitle:{ fontSize: 22, fontWeight: '800', color: '#111827', marginTop: 12 },
  successRef:  { fontSize: 14, color: '#6b7280', marginTop: 4, fontWeight: '600' },
  successMsg:  { fontSize: 14, color: '#6b7280', textAlign: 'center', marginTop: 12, marginBottom: 16, lineHeight: 20 },
});
