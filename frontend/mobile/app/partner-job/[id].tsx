import { useCallback, useEffect, useRef, useState } from 'react';
import {
  View, Text, ScrollView, TextInput, TouchableOpacity, StyleSheet, ActivityIndicator, Alert, Linking,
} from 'react-native';
import { useLocalSearchParams, Stack } from 'expo-router';
import * as Location from 'expo-location';
import { api } from '@/lib/api';
import { getAccessToken } from '@/lib/auth';
import { formatPaise } from '@/lib/utils';
import { itemLines, parseMd, requirementRows, serviceMeta } from '@/lib/partner';

const ACCENT = '#ea580c';
const MAX_QUOTE_MULTIPLE = 5;

/** One job for the partner: respond, start with OTP, share location, close a driver trip, complete. */
export default function PartnerJobScreen() {
  const { id } = useLocalSearchParams<{ id: string }>();
  const [booking, setBooking] = useState<any>(null);
  const [asg, setAsg] = useState<any>(null);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState<string | null>(null);

  // respond
  const [quoteRs, setQuoteRs] = useState('');
  const [quoteNote, setQuoteNote] = useState('');
  const [declineOpen, setDeclineOpen] = useState(false);
  const [declineReason, setDeclineReason] = useState('');
  // start
  const [otp, setOtp] = useState('');
  // location
  const watchRef = useRef<Location.LocationSubscription | null>(null);
  const [sharing, setSharing] = useState(false);
  // driver settlement
  const [settleOpen, setSettleOpen] = useState(false);
  const [startKm, setStartKm] = useState('');
  const [endKm, setEndKm] = useState('');
  const [usedHours, setUsedHours] = useState('');
  const [usedDays, setUsedDays] = useState('');
  const [tolls, setTolls] = useState('');
  const [parking, setParking] = useState('');
  const [settleNote, setSettleNote] = useState('');

  const load = useCallback(async () => {
    if (!id) return;
    const token = await getAccessToken();
    try {
      const [b, a] = await Promise.all([
        api.getEventBookingById(String(id), token ?? undefined),
        token ? api.getVendorAssignments(token).catch(() => []) : Promise.resolve([]),
      ]);
      setBooking(b);
      setAsg((a ?? []).find((x: any) => x.bookingId === id) ?? null);
      if (b?.totalAmountPaise) setQuoteRs(String(Math.round(b.totalAmountPaise / 100)));
      const md = parseMd(b);
      if (md?.trip) {
        setUsedHours(String(md.settlement?.hours ?? md.trip.hours ?? ''));
        setUsedDays(String(md.settlement?.days ?? md.trip.days ?? ''));
      }
    } finally {
      setLoading(false);
    }
  }, [id]);

  useEffect(() => { load(); }, [load]);
  useEffect(() => () => { watchRef.current?.remove(); }, []);

  async function run(key: string, fn: (token: string) => Promise<any>, ok?: string) {
    const token = await getAccessToken();
    if (!token) return;
    setBusy(key);
    try {
      const updated = await fn(token);
      if (updated && typeof updated === 'object' && updated.id === id) setBooking((p: any) => ({ ...p, ...updated }));
      if (ok) Alert.alert('Done', ok);
      load();
    } catch (e: any) {
      Alert.alert('Could not do that', e.message ?? 'Please try again.');
    } finally {
      setBusy(null);
    }
  }

  async function toggleLocation() {
    if (sharing) { watchRef.current?.remove(); watchRef.current = null; setSharing(false); return; }
    const { status } = await Location.requestForegroundPermissionsAsync();
    if (status !== 'granted') { Alert.alert('Location needed', 'Allow location so the customer can see you on the way.'); return; }
    const token = await getAccessToken();
    if (!token) return;
    watchRef.current = await Location.watchPositionAsync(
      { accuracy: Location.Accuracy.High, timeInterval: 15000, distanceInterval: 50 },
      (pos) => { api.updateVendorEventLocation(String(id), pos.coords.latitude, pos.coords.longitude, token).catch(() => {}); },
    );
    setSharing(true);
  }

  if (loading) return <View style={styles.center}><ActivityIndicator color={ACCENT} size="large" /></View>;
  if (!booking) return <View style={styles.center}><Text style={styles.muted}>Job not found.</Text></View>;

  const md = parseMd(booking) ?? {};
  const meta = serviceMeta(booking);
  const direct = asg?.source === 'STOREFRONT';
  const awaitingMe = direct && asg?.status === 'ASSIGNED' && booking.status !== 'CANCELLED';
  const isRequest = booking.status === 'INQUIRY';
  const unpaid = booking.status === 'CONFIRMED';
  const canShare = ['CONFIRMED', 'ADVANCE_PAID', 'IN_PROGRESS'].includes(booking.status);
  const canStart = ['CONFIRMED', 'ADVANCE_PAID'].includes(booking.status) && !booking.jobStartedAt && !awaitingMe;
  const canComplete = booking.status === 'IN_PROGRESS';
  const driverTrip = md?.type === 'DRIVER_HIRE' && md?.partnerQuote;
  const st = md?.settlement;
  const canSettle = driverTrip && ['ADVANCE_PAID', 'IN_PROGRESS'].includes(booking.status) && !booking.balancePaidAt
    && !(st?.refund && st.refund.status !== 'FAILED');
  const local = md?.trip?.mode === 'LOCAL';
  const withCar = md?.trip?.service === 'WITH_CAR';
  const listedPaise = booking.totalAmountPaise ?? 0;
  const quotedPaise = Math.round((Number(quoteRs) || 0) * 100);
  const priceChanged = isRequest && quotedPaise !== listedPaise;
  const phone = String(booking.customerPhone ?? '').replace(/\D/g, '').replace(/^91/, '').replace(/^0+/, '');

  function acceptRequest() {
    if (quotedPaise < 100) { Alert.alert('Check the price', 'The quote must be at least ₹1.'); return; }
    if (listedPaise > 0 && quotedPaise > listedPaise * MAX_QUOTE_MULTIPLE) {
      Alert.alert('Check the price', `The quote can be at most ${MAX_QUOTE_MULTIPLE}× the estimate. Decline and ask the customer to rebook if the job changed.`); return;
    }
    if (priceChanged && !quoteNote.trim()) { Alert.alert('Add a note', 'Tell the customer why the price changed.'); return; }
    run('accept', t => api.acceptVendorBooking(String(id), t, priceChanged
      ? { totalPaise: quotedPaise, note: quoteNote.trim() } : (quoteNote.trim() ? { note: quoteNote.trim() } : undefined)),
      'Accepted. The customer has been sent a link to pay the advance.');
  }

  function settle() {
    const s = Number(startKm), e = Number(endKm);
    if (!startKm || !endKm || e < s) { Alert.alert('Check the readings', 'The end reading must be at or above the start.'); return; }
    run('settle', t => api.settleDriverTrip(String(id), {
      startKm: s, endKm: e,
      ...(local ? { hours: Number(usedHours) || undefined } : { days: Number(usedDays) || undefined }),
      tollsPaise: Math.round((Number(tolls) || 0) * 100), parkingPaise: Math.round((Number(parking) || 0) * 100),
      note: settleNote.trim() || undefined,
    }, t).then(r => { setSettleOpen(false); return r; }), 'Final bill saved. The customer can now pay the balance.');
  }

  const bill = st?.bill ?? md?.estimate;

  return (
    <ScrollView style={styles.container} contentContainerStyle={{ padding: 16, paddingBottom: 48 }}>
      <Stack.Screen options={{ title: `${meta.emoji} ${meta.label}` }} />
      <View style={styles.header}>
        <Text style={styles.headerTitle}>{meta.label}{direct ? ' · Direct' : ''}</Text>
        <Text style={styles.headerSub}>{booking.bookingRef} · {booking.eventDate}{booking.eventTime ? ` at ${booking.eventTime}` : ''}</Text>
        <Text style={styles.statusPill}>{booking.status}</Text>
      </View>

      {/* Respond to a request / direct booking */}
      {awaitingMe && isRequest && (
        <View style={styles.hotCard}>
          <Text style={styles.hotTitle}>📬 Booking request. Nothing paid yet</Text>
          <Text style={styles.hotText}>Keep the price or change it, then accept. The customer gets a link to pay the advance.{asg?.respondBy ? ` Respond by ${new Date(asg.respondBy).toLocaleString('en-IN', { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' })}.` : ''}</Text>
          <Text style={styles.label}>Total price (₹)</Text>
          <TextInput style={styles.input} value={quoteRs} onChangeText={v => setQuoteRs(v.replace(/[^0-9]/g, ''))} keyboardType="numeric" />
          {priceChanged ? <Text style={styles.hint}>Estimate was {formatPaise(listedPaise)}</Text> : null}
          <Text style={styles.label}>Note for the customer {priceChanged ? '(required)' : '(optional)'}</Text>
          <TextInput style={[styles.input, styles.textarea]} value={quoteNote} onChangeText={setQuoteNote} maxLength={500} multiline
            placeholder="e.g. Includes travel to Lonavala" placeholderTextColor="#9ca3af" />
          <View style={styles.row}>
            <TouchableOpacity style={[styles.outlineBtn, { flex: 1 }]} onPress={() => setDeclineOpen(true)}><Text style={styles.outlineBtnText}>Decline</Text></TouchableOpacity>
            <TouchableOpacity style={[styles.greenBtn, { flex: 2 }, busy === 'accept' && styles.dim]} disabled={!!busy} onPress={acceptRequest}>
              <Text style={styles.btnText}>{busy === 'accept' ? 'Saving…' : priceChanged ? `Accept at ${formatPaise(quotedPaise)}` : 'Accept'}</Text>
            </TouchableOpacity>
          </View>
        </View>
      )}
      {awaitingMe && !isRequest && !unpaid && (
        <View style={styles.hotCard}>
          <Text style={styles.hotTitle}>🔔 New paid booking. Please respond</Text>
          {asg?.payoutPaise ? <Text style={styles.hotText}>You earn {formatPaise(asg.payoutPaise)}.</Text> : null}
          <View style={styles.row}>
            <TouchableOpacity style={[styles.outlineBtn, { flex: 1 }]} onPress={() => setDeclineOpen(true)}><Text style={styles.outlineBtnText}>Decline</Text></TouchableOpacity>
            <TouchableOpacity style={[styles.greenBtn, { flex: 2 }, busy === 'accept' && styles.dim]} disabled={!!busy}
              onPress={() => run('accept', t => api.acceptVendorBooking(String(id), t), 'Booking accepted.')}>
              <Text style={styles.btnText}>{busy === 'accept' ? 'Saving…' : 'Accept booking'}</Text>
            </TouchableOpacity>
          </View>
        </View>
      )}
      {declineOpen && (
        <View style={styles.card}>
          <Text style={styles.label}>Reason (optional)</Text>
          <TextInput style={styles.input} value={declineReason} onChangeText={setDeclineReason} maxLength={200} placeholder="e.g. Not available that day" placeholderTextColor="#9ca3af" />
          <View style={styles.row}>
            <TouchableOpacity style={[styles.outlineBtn, { flex: 1 }]} onPress={() => setDeclineOpen(false)}><Text style={styles.outlineBtnText}>Cancel</Text></TouchableOpacity>
            <TouchableOpacity style={[styles.redBtn, { flex: 1 }]} disabled={!!busy}
              onPress={() => run('decline', t => api.declineVendorBooking(String(id), t, declineReason.trim() || undefined), 'Declined. The customer has been told.').then(() => setDeclineOpen(false))}>
              <Text style={styles.btnText}>Decline</Text>
            </TouchableOpacity>
          </View>
        </View>
      )}
      {!awaitingMe && direct && unpaid && (
        <View style={styles.infoCard}><Text style={styles.infoText}>✓ You accepted. Waiting for the customer to pay the {formatPaise(booking.advanceAmountPaise ?? 0)} advance.</Text></View>
      )}

      {/* Job actions */}
      {(canShare || canStart || canComplete) && !awaitingMe && (
        <View style={styles.card}>
          <Text style={styles.cardTitle}>Job actions</Text>
          {canShare && (
            <TouchableOpacity style={[sharing ? styles.redBtn : styles.greenBtn, { marginTop: 8 }]} onPress={toggleLocation}>
              <Text style={styles.btnText}>{sharing ? '⏹ Stop sharing location' : '📍 Share live location'}</Text>
            </TouchableOpacity>
          )}
          {canStart && (
            <>
              <Text style={styles.label}>Customer's start OTP</Text>
              <View style={styles.row}>
                <TextInput style={[styles.input, { flex: 1, letterSpacing: 6, fontWeight: '800', textAlign: 'center' }]} value={otp}
                  onChangeText={v => setOtp(v.replace(/\D/g, ''))} keyboardType="number-pad" maxLength={6} placeholder="OTP" placeholderTextColor="#9ca3af" />
                <TouchableOpacity style={[styles.primaryBtn, { flex: 1 }, (otp.length < 4 || !!busy) && styles.dim]} disabled={otp.length < 4 || !!busy}
                  onPress={() => run('start', t => api.startEventJobAsVendor(String(id), otp, t), 'Job started.')}>
                  <Text style={styles.btnText}>▶ Start job</Text>
                </TouchableOpacity>
              </View>
            </>
          )}
          {canComplete && (
            <TouchableOpacity style={[styles.blueBtn, { marginTop: 10 }, !!busy && styles.dim]} disabled={!!busy}
              onPress={() => Alert.alert('Mark complete?', 'The customer will be asked to rate you.', [
                { text: 'Cancel', style: 'cancel' },
                { text: 'Complete', onPress: () => run('complete', t => api.completeEventAsVendor(String(id), t), 'Job marked complete.') },
              ])}>
              <Text style={styles.btnText}>✓ Mark complete</Text>
            </TouchableOpacity>
          )}
        </View>
      )}

      {/* Driver trip: estimate / final bill + odometer close */}
      {driverTrip && (
        <View style={styles.card}>
          <Text style={styles.cardTitle}>🚘 Trip & bill</Text>
          {md.summary ? <Text style={styles.body}>{md.summary}</Text> : null}
          {md.car ? <Text style={styles.hint}>Fuel: {md.car.fuel === 'INCLUDED' ? 'included' : md.car.fuel === 'CUSTOMER_PAYS' ? 'customer pays at the pump' : `by mileage (${md.car.mileageKmpl} km/${md.car.fuelType === 'EV' ? 'kWh' : 'L'})`}</Text> : null}
          {bill && (
            <View style={{ marginTop: 8 }}>
              <Text style={styles.subTitle}>{st ? `Final bill: ${st.km} km (odometer ${st.startKm} → ${st.endKm})` : `Estimate (~${md.estKm} km)`}</Text>
              {(bill.lines ?? []).map((l: any, i: number) => <Line key={i} label={l.label} value={formatPaise(l.paise)} />)}
              <Line label={`GST ${bill.gstPct}%`} value={formatPaise(bill.gst ?? 0)} />
              {st?.tollsPaise > 0 ? <Line label="Tolls (actuals)" value={formatPaise(st.tollsPaise)} /> : null}
              {st?.parkingPaise > 0 ? <Line label="Parking (actuals)" value={formatPaise(st.parkingPaise)} /> : null}
              <Line label={st ? 'Final total' : 'Estimated total'} value={formatPaise(st ? st.finalTotalPaise : bill.total)} bold />
              {st ? <Line label={st.refundDuePaise ? 'Refund due to customer' : 'Balance due'} value={formatPaise(st.refundDuePaise || st.balancePaise)} bold /> : null}
              {st?.refundDuePaise > 0 ? <Text style={styles.hint}>Refund: {st.refund?.status === 'PROCESSED' ? 'sent' : st.refund?.status === 'FAILED' ? 'failed, retrying' : 'in progress'}</Text> : null}
            </View>
          )}
          {canSettle && !settleOpen && (
            <TouchableOpacity style={[styles.primaryBtn, { marginTop: 10 }]} onPress={() => setSettleOpen(true)}>
              <Text style={styles.btnText}>{st ? 'Correct the final bill' : '🧾 Enter odometer & close trip'}</Text>
            </TouchableOpacity>
          )}
          {canSettle && settleOpen && (
            <View style={{ marginTop: 10 }}>
              <View style={styles.row}>
                <Field label="Start odometer (km)"><TextInput style={styles.input} value={startKm} onChangeText={v => setStartKm(v.replace(/\D/g, ''))} keyboardType="numeric" /></Field>
                <Field label="End odometer (km)"><TextInput style={styles.input} value={endKm} onChangeText={v => setEndKm(v.replace(/\D/g, ''))} keyboardType="numeric" /></Field>
              </View>
              {startKm && endKm ? <Text style={styles.hint}>{Number(endKm) - Number(startKm) >= 0 ? `${Number(endKm) - Number(startKm)} km driven` : 'End reading must be higher'}</Text> : null}
              {local
                ? <Field label="Hours used"><TextInput style={styles.input} value={usedHours} onChangeText={v => setUsedHours(v.replace(/\D/g, ''))} keyboardType="numeric" /></Field>
                : <Field label="Days used"><TextInput style={styles.input} value={usedDays} onChangeText={v => setUsedDays(v.replace(/\D/g, ''))} keyboardType="numeric" /></Field>}
              {withCar && (
                <View style={styles.row}>
                  <Field label="Tolls you paid (₹)"><TextInput style={styles.input} value={tolls} onChangeText={v => setTolls(v.replace(/[^0-9.]/g, ''))} keyboardType="numeric" /></Field>
                  <Field label="Parking you paid (₹)"><TextInput style={styles.input} value={parking} onChangeText={v => setParking(v.replace(/[^0-9.]/g, ''))} keyboardType="numeric" /></Field>
                </View>
              )}
              <TextInput style={[styles.input, styles.textarea]} value={settleNote} onChangeText={setSettleNote} maxLength={500} multiline
                placeholder="Note for the customer (optional)" placeholderTextColor="#9ca3af" />
              <View style={[styles.row, { marginTop: 10 }]}>
                <TouchableOpacity style={[styles.outlineBtn, { flex: 1 }]} onPress={() => setSettleOpen(false)}><Text style={styles.outlineBtnText}>Cancel</Text></TouchableOpacity>
                <TouchableOpacity style={[styles.primaryBtn, { flex: 2 }, busy === 'settle' && styles.dim]} disabled={!!busy} onPress={settle}>
                  <Text style={styles.btnText}>{busy === 'settle' ? 'Saving…' : 'Save final bill'}</Text>
                </TouchableOpacity>
              </View>
              <Text style={styles.hint}>The bill is worked out from your rates with the real km. Keep toll and parking receipts.</Text>
            </View>
          )}
          {!st && booking.status === 'IN_PROGRESS' ? <Text style={styles.hint}>Close the trip with the odometer before marking it complete.</Text> : null}
        </View>
      )}

      {/* Customer + venue */}
      <View style={styles.card}>
        <Text style={styles.cardTitle}>Customer</Text>
        <Text style={styles.body}>{booking.customerName || '—'}</Text>
        {phone ? (
          <View style={styles.row}>
            <TouchableOpacity onPress={() => Linking.openURL(`tel:${phone}`)}><Text style={styles.link}>📞 Call</Text></TouchableOpacity>
            <TouchableOpacity onPress={() => Linking.openURL(`https://wa.me/91${phone}`)}><Text style={styles.link}>💬 WhatsApp</Text></TouchableOpacity>
          </View>
        ) : null}
        <Text style={[styles.cardTitle, { marginTop: 12 }]}>{driverTrip || md?.type === 'DRIVER_HIRE' ? 'Pickup' : 'Venue'}</Text>
        <Text style={styles.body}>{booking.venueAddress || '—'}{booking.city ? `, ${booking.city}` : ''}{booking.pincode ? ` ${booking.pincode}` : ''}</Text>
        {booking.venueAddress ? (
          <TouchableOpacity onPress={() => Linking.openURL(`https://www.google.com/maps/search/?api=1&query=${encodeURIComponent(`${booking.venueAddress}${booking.city ? `, ${booking.city}` : ''}`)}`)}>
            <Text style={styles.link}>🗺️ Open in Maps</Text>
          </TouchableOpacity>
        ) : null}
      </View>

      {/* What was booked */}
      <View style={styles.card}>
        <Text style={styles.cardTitle}>What the customer booked</Text>
        {requirementRows(md).map(([k, v]) => <Line key={k} label={k} value={v} />)}
        {itemLines(md).map(l => <Text key={l} style={styles.body}>• {l}</Text>)}
        {booking.specialRequests ? <Text style={[styles.body, { marginTop: 8 }]}>Notes: {booking.specialRequests}</Text> : null}
      </View>

      {/* Money */}
      <View style={styles.card}>
        <Text style={styles.cardTitle}>Pricing</Text>
        <Line label="Total" value={formatPaise(booking.totalAmountPaise ?? 0)} />
        <Line label="Advance" value={formatPaise(booking.advanceAmountPaise ?? 0)} />
        <Line label="Balance" value={formatPaise(booking.balanceAmountPaise ?? 0)} />
        <Line label="Platform fee" value={`− ${formatPaise(booking.platformFeePaise ?? 0)}`} />
        <Line label="Your earnings" value={formatPaise(booking.chefEarningsPaise ?? 0)} bold />
        {booking.balancePaidAt ? <Text style={styles.hint}>✓ Balance paid</Text> : null}
      </View>
    </ScrollView>
  );
}

function Line({ label, value, bold }: { label: string; value: string; bold?: boolean }) {
  return (
    <View style={styles.lineRow}>
      <Text style={[styles.lineLabel, bold && styles.bold]}>{label}</Text>
      <Text style={[styles.lineVal, bold && styles.bold]}>{value}</Text>
    </View>
  );
}

function Field({ label, children }: { label: string; children: React.ReactNode }) {
  return <View style={{ flex: 1, marginBottom: 8 }}><Text style={styles.label}>{label}</Text>{children}</View>;
}

const styles = StyleSheet.create({
  container:  { flex: 1, backgroundColor: '#f9fafb' },
  center:     { flex: 1, alignItems: 'center', justifyContent: 'center', padding: 24 },
  muted:      { fontSize: 14, color: '#6b7280' },
  header:     { marginBottom: 12 },
  headerTitle:{ fontSize: 20, fontWeight: '800', color: '#111827' },
  headerSub:  { fontSize: 12, color: '#6b7280', marginTop: 2 },
  statusPill: { alignSelf: 'flex-start', marginTop: 6, fontSize: 11, fontWeight: '700', color: '#374151', backgroundColor: '#e5e7eb', paddingHorizontal: 10, paddingVertical: 3, borderRadius: 100, overflow: 'hidden' },
  card:       { backgroundColor: '#fff', borderRadius: 14, padding: 14, marginBottom: 12, borderWidth: 1, borderColor: '#e5e7eb' },
  hotCard:    { backgroundColor: '#fff7ed', borderRadius: 14, padding: 14, marginBottom: 12, borderWidth: 1, borderColor: '#fdba74' },
  hotTitle:   { fontSize: 15, fontWeight: '800', color: '#9a3412' },
  hotText:    { fontSize: 12, color: '#9a3412', marginTop: 4 },
  infoCard:   { backgroundColor: '#eff6ff', borderRadius: 12, padding: 12, marginBottom: 12 },
  infoText:   { fontSize: 13, color: '#1d4ed8' },
  cardTitle:  { fontSize: 14, fontWeight: '800', color: '#111827' },
  subTitle:   { fontSize: 12, fontWeight: '700', color: '#374151', marginBottom: 4 },
  body:       { fontSize: 13, color: '#374151', marginTop: 4, lineHeight: 19 },
  hint:       { fontSize: 11, color: '#6b7280', marginTop: 6 },
  label:      { fontSize: 12, fontWeight: '700', color: '#374151', marginTop: 10, marginBottom: 4 },
  input:      { backgroundColor: '#fff', borderWidth: 1, borderColor: '#e5e7eb', borderRadius: 10, paddingHorizontal: 12, paddingVertical: 10, fontSize: 14, color: '#111827' },
  textarea:   { height: 70, textAlignVertical: 'top', marginTop: 8 },
  row:        { flexDirection: 'row', gap: 10, alignItems: 'center', marginTop: 8 },
  link:       { color: ACCENT, fontWeight: '700', fontSize: 13, marginTop: 6, marginRight: 16 },
  lineRow:    { flexDirection: 'row', justifyContent: 'space-between', gap: 10, marginTop: 4 },
  lineLabel:  { fontSize: 12, color: '#4b5563', flex: 1 },
  lineVal:    { fontSize: 12, color: '#111827', fontWeight: '600' },
  bold:       { fontWeight: '800', color: '#111827', fontSize: 13 },
  primaryBtn: { backgroundColor: ACCENT, borderRadius: 10, paddingVertical: 12, alignItems: 'center' },
  greenBtn:   { backgroundColor: '#16a34a', borderRadius: 10, paddingVertical: 12, alignItems: 'center' },
  blueBtn:    { backgroundColor: '#2563eb', borderRadius: 10, paddingVertical: 12, alignItems: 'center' },
  redBtn:     { backgroundColor: '#dc2626', borderRadius: 10, paddingVertical: 12, alignItems: 'center' },
  outlineBtn: { borderWidth: 1, borderColor: '#d1d5db', borderRadius: 10, paddingVertical: 12, alignItems: 'center', backgroundColor: '#fff' },
  outlineBtnText: { color: '#374151', fontWeight: '700' },
  btnText:    { color: '#fff', fontWeight: '700', fontSize: 14 },
  dim:        { opacity: 0.5 },
});
