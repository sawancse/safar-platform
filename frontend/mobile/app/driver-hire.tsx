import { useEffect, useState } from 'react';
import { View, Text, ScrollView, TouchableOpacity, StyleSheet, ActivityIndicator } from 'react-native';
import { useRouter, Stack } from 'expo-router';
import { api } from '@/lib/api';
import { MODES } from '@/lib/driverCatalog';
import { fromPrice } from '@/lib/driverRates';

const ACCENT = '#4f46e5';

/** Driver hire: book a BhramanKaro driver at fixed rates, or a partner (car with driver too). */
export default function DriverHireScreen() {
  const router = useRouter();
  const [partners, setPartners] = useState<any[] | null>(null);

  useEffect(() => {
    api.browseServiceListings({ serviceType: 'DRIVER_HIRE' }).then(l => setPartners(Array.isArray(l) ? l : [])).catch(() => setPartners([]));
  }, []);

  return (
    <ScrollView style={styles.container} contentContainerStyle={{ padding: 16, paddingBottom: 40 }}>
      <Stack.Screen options={{ title: 'Hire a driver' }} />
      <View style={styles.hero}>
        <Text style={styles.heroEmoji}>🚗</Text>
        <Text style={styles.heroTitle}>Your car, our driver</Text>
        <Text style={styles.heroSub}>Licence and police verified drivers, manual or automatic. Fuel, tolls and parking are paid by you.</Text>
      </View>

      <Text style={styles.section}>Book a BhramanKaro driver</Text>
      {Object.values(MODES).map(m => (
        <TouchableOpacity key={m.key} style={styles.card} onPress={() => router.push(`/driver-book?mode=${m.key}`)}>
          <Text style={styles.cardTitle}>{m.icon} {m.label}</Text>
          <Text style={styles.cardSub}>{m.tagline}</Text>
          <Text style={styles.cardPrice}>{m.priceLine} →</Text>
        </TouchableOpacity>
      ))}

      <Text style={styles.section}>Or a driver partner: car with driver too</Text>
      <Text style={styles.sectionSub}>Partners set their own rates: per km or daily, with or without fuel. Send a request; pay after they confirm.</Text>
      {partners === null ? <ActivityIndicator color={ACCENT} /> : partners.length === 0 ? (
        <Text style={styles.muted}>No driver partners in your area yet.</Text>
      ) : partners.map(p => (
        <TouchableOpacity key={p.id} style={styles.card} onPress={() => router.push(`/driver-partner/${p.vendorSlug}`)}>
          <Text style={styles.cardTitle}>{p.businessName}</Text>
          {p.tagline ? <Text style={styles.cardSub}>{p.tagline}</Text> : null}
          <Text style={styles.cardMeta}>
            {p.avgRating ? `★ ${Number(p.avgRating).toFixed(1)}` : 'New'}{p.homeCity ? ` · ${p.homeCity}` : ''}
            {fromPrice(p.driverRates) ? ` · ${fromPrice(p.driverRates)}` : ''}
          </Text>
          <Text style={styles.cardPrice}>Get a quote →</Text>
        </TouchableOpacity>
      ))}
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  container:  { flex: 1, backgroundColor: '#f9fafb' },
  hero:       { backgroundColor: '#eef2ff', borderRadius: 16, padding: 18, marginBottom: 16, alignItems: 'center' },
  heroEmoji:  { fontSize: 44 },
  heroTitle:  { fontSize: 20, fontWeight: '800', color: '#111827', marginTop: 6 },
  heroSub:    { fontSize: 13, color: '#4b5563', textAlign: 'center', marginTop: 6, lineHeight: 19 },
  section:    { fontSize: 15, fontWeight: '800', color: '#111827', marginTop: 8, marginBottom: 6 },
  sectionSub: { fontSize: 12, color: '#6b7280', marginBottom: 10 },
  muted:      { fontSize: 13, color: '#9ca3af', marginVertical: 8 },
  card:       { backgroundColor: '#fff', borderRadius: 14, padding: 14, marginBottom: 10, borderWidth: 1, borderColor: '#e5e7eb' },
  cardTitle:  { fontSize: 15, fontWeight: '700', color: '#111827' },
  cardSub:    { fontSize: 12, color: '#4b5563', marginTop: 4, lineHeight: 17 },
  cardMeta:   { fontSize: 12, color: '#6b7280', marginTop: 4 },
  cardPrice:  { fontSize: 13, fontWeight: '700', color: ACCENT, marginTop: 8 },
});
