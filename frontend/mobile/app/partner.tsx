import { useCallback, useState } from 'react';
import {
  View, Text, ScrollView, TouchableOpacity, StyleSheet, ActivityIndicator, RefreshControl, Alert,
} from 'react-native';
import { useFocusEffect, useRouter, Stack } from 'expo-router';
import * as WebBrowser from 'expo-web-browser';
import { api } from '@/lib/api';
import { getAccessToken } from '@/lib/auth';
import { formatPaise } from '@/lib/utils';
import { LISTING_TYPE_LABELS, serviceMeta } from '@/lib/partner';

const ACCENT = '#ea580c';
const WEB = 'https://bhramankaro.com';
type Tab = 'jobs' | 'open' | 'listings';

/** Partner dashboard: incoming requests, jobs, open jobs to claim, and the partner's listings. */
export default function PartnerScreen() {
  const router = useRouter();
  const [tab, setTab] = useState<Tab>('jobs');
  const [loading, setLoading] = useState(true);
  const [refreshing, setRefreshing] = useState(false);
  const [needsAuth, setNeedsAuth] = useState(false);
  const [listings, setListings] = useState<any[]>([]);
  const [bookings, setBookings] = useState<any[]>([]);
  const [inquiries, setInquiries] = useState<any[]>([]);
  const [assignments, setAssignments] = useState<Record<string, any>>({});
  const [claiming, setClaiming] = useState<string | null>(null);

  const load = useCallback(async () => {
    const token = await getAccessToken();
    if (!token) { setNeedsAuth(true); setLoading(false); return; }
    setNeedsAuth(false);
    try {
      const [l, b, i, a] = await Promise.all([
        api.getMyServiceListings(token).catch(() => []),
        api.getMyVendorBookings(token).catch(() => []),
        api.getVendorOpenInquiries(token).catch(() => []),
        api.getVendorAssignments(token).catch(() => []),
      ]);
      setListings(l ?? []);
      setBookings(b ?? []);
      setInquiries(i ?? []);
      const byBooking: Record<string, any> = {};
      (a ?? []).forEach((x: any) => { byBooking[x.bookingId] = x; });
      setAssignments(byBooking);
    } finally {
      setLoading(false);
      setRefreshing(false);
    }
  }, []);

  useFocusEffect(useCallback(() => { load(); }, [load]));

  async function claim(id: string) {
    const token = await getAccessToken();
    if (!token) return;
    setClaiming(id);
    try {
      await api.claimEventBooking(id, token);
      Alert.alert('Claimed', 'The job is now in your Jobs tab.');
      setTab('jobs');
      load();
    } catch (e: any) {
      Alert.alert('Could not claim', e.message ?? 'It may have been taken by another partner.');
    } finally {
      setClaiming(null);
    }
  }

  if (needsAuth) {
    return (
      <View style={styles.center}>
        <Stack.Screen options={{ title: 'Partner' }} />
        <Text style={styles.muted}>Sign in to see your partner dashboard.</Text>
        <TouchableOpacity style={styles.primaryBtn} onPress={() => router.push('/auth')}><Text style={styles.primaryBtnText}>Sign in</Text></TouchableOpacity>
      </View>
    );
  }
  if (loading) return <View style={styles.center}><ActivityIndicator color={ACCENT} size="large" /></View>;

  if (listings.length === 0) {
    return (
      <View style={styles.center}>
        <Stack.Screen options={{ title: 'Partner' }} />
        <Text style={{ fontSize: 44 }}>🤝</Text>
        <Text style={styles.title}>Become a BhramanKaro partner</Text>
        <Text style={styles.muted}>Sign up as a driver, pandit, decorator, singer, cake designer, staff agency or rental partner.</Text>
        <TouchableOpacity style={styles.primaryBtn} onPress={() => router.push('/become-a-partner')}><Text style={styles.primaryBtnText}>See partner options</Text></TouchableOpacity>
      </View>
    );
  }

  const awaiting = bookings.filter(b => assignments[b.id]?.source === 'STOREFRONT' && assignments[b.id]?.status === 'ASSIGNED'
    && b.status !== 'CANCELLED' && b.status !== 'CONFIRMED').length;
  const active = bookings.filter(b => !['COMPLETED', 'CANCELLED'].includes(b.status));
  const past = bookings.filter(b => ['COMPLETED', 'CANCELLED'].includes(b.status));

  function jobCard(b: any) {
    const meta = serviceMeta(b);
    const asg = assignments[b.id];
    const direct = asg?.source === 'STOREFRONT';
    const awaitingMe = direct && asg?.status === 'ASSIGNED' && b.status !== 'CANCELLED';
    const note = awaitingMe
      ? (b.status === 'CONFIRMED' ? 'Waiting for the customer to pay the advance'
        : b.status === 'INQUIRY' ? '📬 Booking request: review the price and accept' : '🔔 New paid booking: please accept')
      : direct && asg?.status === 'CONFIRMED' && b.status === 'CONFIRMED' ? 'Accepted. Waiting for the customer to pay'
      : b.status === 'IN_PROGRESS' ? 'In progress' : null;
    return (
      <TouchableOpacity key={b.id} style={[styles.card, awaitingMe && b.status !== 'CONFIRMED' && styles.cardHot]}
        onPress={() => router.push(`/partner-job/${b.id}`)}>
        <View style={styles.cardTop}>
          <Text style={styles.cardEmoji}>{meta.emoji}</Text>
          <View style={{ flex: 1 }}>
            <Text style={styles.cardTitle}>{meta.label}{direct ? '  · Direct' : ''}</Text>
            <Text style={styles.cardSub}>{b.bookingRef} · {b.eventDate}{b.eventTime ? ` ${b.eventTime}` : ''}{b.city ? ` · ${b.city}` : ''}</Text>
          </View>
          <View style={{ alignItems: 'flex-end' }}>
            <Text style={styles.amount}>{formatPaise(b.totalAmountPaise ?? 0)}</Text>
            <Text style={styles.status}>{b.status}</Text>
          </View>
        </View>
        {note ? <Text style={[styles.note, awaitingMe && b.status !== 'CONFIRMED' && styles.noteHot]}>{note}</Text> : null}
      </TouchableOpacity>
    );
  }

  return (
    <View style={styles.container}>
      <Stack.Screen options={{ title: 'Partner dashboard' }} />
      <View style={styles.tabBar}>
        {([['jobs', `Jobs${awaiting ? ` (${awaiting})` : ''}`], ['open', `Open (${inquiries.length})`], ['listings', 'My listings']] as [Tab, string][]).map(([t, label]) => (
          <TouchableOpacity key={t} style={[styles.tab, tab === t && styles.tabActive]} onPress={() => setTab(t)}>
            <Text style={[styles.tabText, tab === t && styles.tabTextActive]}>{label}</Text>
          </TouchableOpacity>
        ))}
      </View>
      <ScrollView contentContainerStyle={{ padding: 16, paddingBottom: 40 }}
        refreshControl={<RefreshControl refreshing={refreshing} onRefresh={() => { setRefreshing(true); load(); }} />}>
        {tab === 'jobs' && (
          <>
            {active.length === 0 ? <Text style={styles.muted}>No active jobs. Open jobs near you are in the Open tab.</Text> : active.map(jobCard)}
            {past.length > 0 && <Text style={styles.section}>Past</Text>}
            {past.slice(0, 20).map(jobCard)}
          </>
        )}

        {tab === 'open' && (
          inquiries.length === 0 ? <Text style={styles.muted}>No open jobs in your area right now.</Text> : inquiries.map(i => {
            const meta = serviceMeta(i);
            return (
              <View key={i.id} style={styles.card}>
                <View style={styles.cardTop}>
                  <Text style={styles.cardEmoji}>{meta.emoji}</Text>
                  <View style={{ flex: 1 }}>
                    <Text style={styles.cardTitle}>{meta.label}</Text>
                    <Text style={styles.cardSub}>{i.eventDate}{i.eventTime ? ` ${i.eventTime}` : ''}{i.city ? ` · ${i.city}` : ''}</Text>
                  </View>
                  <Text style={styles.amount}>{formatPaise(i.totalAmountPaise ?? 0)}</Text>
                </View>
                <TouchableOpacity style={[styles.smallBtn, claiming === i.id && { opacity: 0.5 }]} disabled={claiming === i.id} onPress={() => claim(i.id)}>
                  <Text style={styles.smallBtnText}>{claiming === i.id ? 'Claiming…' : 'Claim this job'}</Text>
                </TouchableOpacity>
              </View>
            );
          })
        )}

        {tab === 'listings' && (
          <>
            {listings.map(l => {
              const t = LISTING_TYPE_LABELS[l.serviceType] ?? { label: l.serviceType, emoji: '🛍️', slug: '' };
              const live = l.status === 'VERIFIED';
              return (
                <View key={l.id} style={styles.card}>
                  <View style={styles.cardTop}>
                    <Text style={styles.cardEmoji}>{t.emoji}</Text>
                    <View style={{ flex: 1 }}>
                      <Text style={styles.cardTitle}>{l.businessName}</Text>
                      <Text style={styles.cardSub}>{t.label} · {l.status}</Text>
                    </View>
                  </View>
                  <View style={styles.linkRow}>
                    {l.serviceType === 'DRIVER_HIRE' && (
                      <TouchableOpacity onPress={() => router.push(`/partner-rates/${l.id}`)}>
                        <Text style={styles.link}>{l.driverRates ? 'Your rates' : 'Set your rates'} ›</Text>
                      </TouchableOpacity>
                    )}
                    {live && l.vendorSlug ? (
                      <TouchableOpacity onPress={() => router.push(`/storefront/${l.vendorSlug}`)}><Text style={styles.link}>View storefront ›</Text></TouchableOpacity>
                    ) : null}
                    <TouchableOpacity onPress={() => WebBrowser.openBrowserAsync(`${WEB}/vendor/dashboard`)}>
                      <Text style={styles.link}>Edit on website ›</Text>
                    </TouchableOpacity>
                  </View>
                </View>
              );
            })}
            <TouchableOpacity onPress={() => router.push('/become-a-partner')}><Text style={styles.link}>+ Add another service</Text></TouchableOpacity>
          </>
        )}
      </ScrollView>
    </View>
  );
}

const styles = StyleSheet.create({
  container: { flex: 1, backgroundColor: '#f9fafb' },
  center:    { flex: 1, backgroundColor: '#f9fafb', alignItems: 'center', justifyContent: 'center', padding: 24 },
  title:     { fontSize: 20, fontWeight: '800', color: '#111827', marginTop: 10, textAlign: 'center' },
  muted:     { fontSize: 13, color: '#6b7280', textAlign: 'center', marginVertical: 12, lineHeight: 19 },
  section:   { fontSize: 13, fontWeight: '800', color: '#374151', marginTop: 12, marginBottom: 8 },
  tabBar:    { flexDirection: 'row', backgroundColor: '#fff', borderBottomWidth: 1, borderBottomColor: '#e5e7eb' },
  tab:       { flex: 1, paddingVertical: 12, alignItems: 'center', borderBottomWidth: 2, borderBottomColor: 'transparent' },
  tabActive: { borderBottomColor: ACCENT },
  tabText:   { fontSize: 13, fontWeight: '600', color: '#6b7280' },
  tabTextActive: { color: ACCENT },
  card:      { backgroundColor: '#fff', borderRadius: 14, padding: 14, marginBottom: 10, borderWidth: 1, borderColor: '#e5e7eb' },
  cardHot:   { borderColor: '#fb923c', backgroundColor: '#fff7ed' },
  cardTop:   { flexDirection: 'row', alignItems: 'center', gap: 10 },
  cardEmoji: { fontSize: 26 },
  cardTitle: { fontSize: 15, fontWeight: '700', color: '#111827' },
  cardSub:   { fontSize: 12, color: '#6b7280', marginTop: 2 },
  amount:    { fontSize: 14, fontWeight: '800', color: '#111827' },
  status:    { fontSize: 10, color: '#6b7280', marginTop: 2 },
  note:      { fontSize: 12, color: '#4b5563', marginTop: 8 },
  noteHot:   { color: '#c2410c', fontWeight: '700' },
  smallBtn:  { backgroundColor: ACCENT, borderRadius: 10, paddingVertical: 10, alignItems: 'center', marginTop: 10 },
  smallBtnText: { color: '#fff', fontWeight: '700', fontSize: 13 },
  linkRow:   { flexDirection: 'row', flexWrap: 'wrap', gap: 16, marginTop: 10 },
  link:      { color: ACCENT, fontWeight: '700', fontSize: 13, marginTop: 4 },
  primaryBtn: { backgroundColor: ACCENT, borderRadius: 12, paddingVertical: 14, paddingHorizontal: 24, alignItems: 'center', marginTop: 8 },
  primaryBtnText: { color: '#fff', fontSize: 15, fontWeight: '700' },
});
