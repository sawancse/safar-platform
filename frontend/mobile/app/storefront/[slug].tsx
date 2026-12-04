import { useEffect, useState } from 'react';
import {
  View, Text, ScrollView, StyleSheet, ActivityIndicator, Image,
  Modal, FlatList, Pressable, Linking, useWindowDimensions, TouchableOpacity,
} from 'react-native';
import { useLocalSearchParams, useRouter, Stack } from 'expo-router';
import { carRateLine, rupees } from '@/lib/driverRates';
import { api } from '@/lib/api';
import { formatPaise } from '@/lib/utils';
import {
  LINK_META, initials, itemPhotos, lineupSummary, readArtists, readIncludes, readLinks, safeUrl,
  type Artist,
} from '@/lib/item-extras';

/** Re-check before opening: vendor-supplied, so only ever http(s). */
function openLink(url: string) {
  const safe = safeUrl(url);
  if (safe) Linking.openURL(safe).catch(() => {});
}

function ArtistAvatar({ artist, size }: { artist: Artist; size: number }) {
  return (
    <View style={[styles.avatar, { width: size, height: size, borderRadius: size / 2 }]}>
      {artist.photoUrl
        ? <Image source={{ uri: artist.photoUrl }} style={{ width: size, height: size }} resizeMode="cover" />
        : <Text style={[styles.avatarText, { fontSize: Math.max(9, size * 0.32) }]}>{initials(artist.name)}</Text>}
    </View>
  );
}

/** Full-screen item sheet: swipeable gallery, artists, description, includes, links. */
function ItemSheet({ item, onClose }: { item: any; onClose: () => void }) {
  const { width } = useWindowDimensions();
  const photos = itemPhotos(item);
  const artists = readArtists(item.options);
  const includes = readIncludes(item.options);
  const links = readLinks(item.options);
  const [idx, setIdx] = useState(0);

  return (
    <Modal visible animationType="slide" onRequestClose={onClose} presentationStyle="pageSheet">
      <View style={styles.sheet}>
        <View style={styles.sheetHeader}>
          <Text style={styles.sheetTitle} numberOfLines={1}>{item.title}</Text>
          <Pressable onPress={onClose} hitSlop={12} accessibilityRole="button" accessibilityLabel="Close">
            <Text style={styles.close}>✕</Text>
          </Pressable>
        </View>

        <ScrollView contentContainerStyle={{ paddingBottom: 40 }}>
          {photos.length > 0 ? (
            <View>
              <FlatList
                data={photos}
                keyExtractor={(p) => p}
                horizontal
                pagingEnabled
                showsHorizontalScrollIndicator={false}
                onMomentumScrollEnd={(e) => setIdx(Math.round(e.nativeEvent.contentOffset.x / width))}
                renderItem={({ item: uri }) => (
                  <Image source={{ uri }} style={{ width, height: width * 0.8, backgroundColor: '#111' }} resizeMode="contain" />
                )}
              />
              {photos.length > 1 ? (
                <View style={styles.counter}><Text style={styles.counterText}>{idx + 1}/{photos.length}</Text></View>
              ) : null}
              {photos.length > 1 ? (
                <View style={styles.dots}>
                  {photos.map((p, i) => <View key={p} style={[styles.dot, i === idx && styles.dotActive]} />)}
                </View>
              ) : null}
            </View>
          ) : null}

          <View style={styles.body}>
            <Text style={styles.sheetPrice}>
              {formatPaise(item.basePricePaise ?? 0)}
              {item.leadTimeHours ? <Text style={styles.itemLead}>{`  · ${item.leadTimeHours}h notice`}</Text> : null}
            </Text>

            {artists.length > 0 ? (
              <>
                <Text style={styles.sectionTitle}>Artists</Text>
                <ScrollView horizontal showsHorizontalScrollIndicator={false} contentContainerStyle={{ gap: 14, paddingRight: 8 }}>
                  {artists.map((a, i) => (
                    <Pressable key={i} disabled={!a.link} onPress={() => a.link && openLink(a.link)}
                      style={styles.artistCell} accessibilityRole={a.link ? 'link' : undefined}
                      accessibilityLabel={a.role ? `${a.name}, ${a.role}` : a.name}>
                      <ArtistAvatar artist={a} size={76} />
                      <Text style={styles.artistName} numberOfLines={2}>{a.name}</Text>
                      {a.role ? <Text style={styles.artistRole} numberOfLines={1}>{a.role}</Text> : null}
                    </Pressable>
                  ))}
                </ScrollView>
              </>
            ) : null}

            {item.descriptionMd ? (
              <>
                <Text style={styles.sectionTitle}>About this</Text>
                <Text style={styles.about}>{item.descriptionMd}</Text>
              </>
            ) : null}

            {includes.length > 0 ? (
              <>
                <Text style={styles.sectionTitle}>What's included</Text>
                {includes.map((s, i) => (
                  <Text key={i} style={styles.includeRow}><Text style={styles.check}>✓  </Text>{s}</Text>
                ))}
              </>
            ) : null}

            {links.length > 0 ? (
              <>
                <Text style={styles.sectionTitle}>See their work</Text>
                <View style={styles.linkRow}>
                  {links.map((l, i) => (
                    <Pressable key={i} onPress={() => openLink(l.url)} style={styles.linkChip} accessibilityRole="link">
                      <Text style={styles.linkChipText}>{LINK_META[l.type].icon} {LINK_META[l.type].label} ↗</Text>
                    </Pressable>
                  ))}
                </View>
              </>
            ) : null}

            {Array.isArray(item.occasionTags) && item.occasionTags.length > 0 ? (
              <View style={[styles.tagRow, { marginTop: 16 }]}>
                {item.occasionTags.map((t: string) => <Text key={t} style={styles.tag}>{t}</Text>)}
              </View>
            ) : null}
          </View>
        </ScrollView>
      </View>
    </Modal>
  );
}

const TYPE_EMOJI: Record<string, string> = {
  CAKE_DESIGNER: '🎂', SINGER: '🎤', PANDIT: '🪔', DECORATOR: '🌸',
  STAFF_HIRE: '🧑‍🍳', COOK: '👨‍🍳', APPLIANCE_RENTAL: '🍳', DRIVER_HIRE: '🚗',
};

const TRUST_BADGE: Record<string, { label: string; bg: string; text: string }> = {
  LISTED:         { label: 'Listed', bg: '#f3f4f6', text: '#374151' },
  SAFAR_VERIFIED: { label: '✓ BhramanKaro Verified', bg: '#dbeafe', text: '#1e40af' },
  TOP_RATED:      { label: '★ Top Rated', bg: '#fef3c7', text: '#92400e' },
};

function stars(n: number) {
  const r = Math.max(0, Math.min(5, Math.round(n)));
  return '★'.repeat(r) + '☆'.repeat(5 - r);
}

export default function StorefrontScreen() {
  const { slug } = useLocalSearchParams<{ slug: string }>();
  const router = useRouter();
  const [loading, setLoading] = useState(true);
  const [listing, setListing] = useState<any>(null);
  const [items, setItems] = useState<any[]>([]);
  const [reviews, setReviews] = useState<any[]>([]);
  const [openItem, setOpenItem] = useState<any | null>(null);

  useEffect(() => {
    (async () => {
      if (!slug) return;
      try {
        const l = await api.getStorefront(slug);
        setListing(l);
        if (l?.id) {
          const [it, rv] = await Promise.all([
            api.getStorefrontItems(l.id),
            api.getStorefrontReviews(l.id),
          ]);
          setItems(it ?? []);
          setReviews(rv ?? []);
        }
      } catch {
        setListing(null);
      } finally {
        setLoading(false);
      }
    })();
  }, [slug]);

  if (loading) {
    return <View style={styles.center}><ActivityIndicator size="large" color="#f97316" /></View>;
  }
  if (!listing) {
    return (
      <View style={styles.center}>
        <Text style={styles.emptyIcon}>🔍</Text>
        <Text style={styles.emptyTitle}>Storefront not found</Text>
      </View>
    );
  }

  const badge = TRUST_BADGE[listing.trustTier] ?? TRUST_BADGE.LISTED;
  const emoji = TYPE_EMOJI[listing.serviceType] ?? '🛍️';

  return (
    <ScrollView style={styles.container} contentContainerStyle={{ paddingBottom: 40 }}>
      <Stack.Screen options={{ title: listing.businessName ?? 'Storefront' }} />

      {listing.heroImageUrl ? (
        <Image source={{ uri: listing.heroImageUrl }} style={styles.hero} resizeMode="cover" />
      ) : null}

      <View style={styles.body}>
        <View style={styles.headerRow}>
          <View style={styles.emojiBox}><Text style={styles.emoji}>{emoji}</Text></View>
          <View style={{ flex: 1 }}>
            <Text style={styles.bizName}>{listing.businessName}</Text>
            {listing.tagline ? <Text style={styles.tagline}>{listing.tagline}</Text> : null}
          </View>
        </View>

        <View style={styles.trustRow}>
          <View style={[styles.badge, { backgroundColor: badge.bg }]}><Text style={[styles.badgeText, { color: badge.text }]}>{badge.label}</Text></View>
          {listing.ratingCount > 0 ? (
            <Text style={styles.metaText}>★ {Number(listing.avgRating ?? 0).toFixed(1)} ({listing.ratingCount})</Text>
          ) : null}
          {listing.completedBookingsCount ? <Text style={styles.metaText}>· {listing.completedBookingsCount} completed</Text> : null}
          {listing.homeCity ? <Text style={styles.metaText}>· {listing.homeCity}</Text> : null}
          {listing.outstationCapable ? <Text style={styles.metaGreen}>· travels outstation</Text> : null}
        </View>

        {listing.aboutMd ? (
          <>
            <Text style={styles.sectionTitle}>About</Text>
            <Text style={styles.about}>{listing.aboutMd}</Text>
          </>
        ) : null}

        {/* Driver partners: rate card + quote request instead of items */}
        {listing.serviceType === 'DRIVER_HIRE' ? (
          <View>
            <Text style={styles.sectionTitle}>Rates</Text>
            {listing.driverRates?.driverOnly ? (
              <Text style={styles.about}>
                🔑 Driver for your car: {rupees(listing.driverRates.driverOnly.hourlyBasePaise)} for {listing.driverRates.driverOnly.baseHours} hrs,
                then {rupees(listing.driverRates.driverOnly.extraHourPaise)}/hr
              </Text>
            ) : null}
            {(listing.driverRates?.cars ?? []).map((c: any) => (
              <Text key={c.id} style={styles.about}>🚘 {c.name}: {carRateLine(c)}</Text>
            ))}
            {!listing.driverRates ? <Text style={styles.muted}>This partner hasn't published rates yet.</Text> : (
              <TouchableOpacity style={{ backgroundColor: '#4f46e5', borderRadius: 12, paddingVertical: 14, alignItems: 'center', marginTop: 10 }}
                onPress={() => router.push(`/driver-partner/${listing.vendorSlug}`)}>
                <Text style={{ color: '#fff', fontWeight: '700', fontSize: 15 }}>Get a quote</Text>
              </TouchableOpacity>
            )}
          </View>
        ) : null}

        {/* Items */}
        {listing.serviceType !== 'DRIVER_HIRE' && <>
        <Text style={styles.sectionTitle}>{`What ${listing.businessName} offers`}</Text>
        {items.length === 0 ? (
          <Text style={styles.muted}>This vendor takes direct booking requests.</Text>
        ) : (
          items.map((it) => {
            const photos = itemPhotos(it);
            const artists = readArtists(it.options);
            const links = readLinks(it.options);
            return (
            <Pressable key={it.id} style={({ pressed }) => [styles.itemCard, pressed && { opacity: 0.85 }]}
              onPress={() => setOpenItem(it)} accessibilityRole="button" accessibilityLabel={`View ${it.title}`}>
              {photos[0] ? (
                <View>
                  <Image source={{ uri: photos[0] }} style={styles.itemPhoto} resizeMode="cover" />
                  {photos.length > 1 ? (
                    <View style={styles.photoBadge}><Text style={styles.photoBadgeText}>📷 {photos.length}</Text></View>
                  ) : null}
                </View>
              ) : <View style={[styles.itemPhoto, styles.itemPhotoPlaceholder]}><Text style={styles.emoji}>{emoji}</Text></View>}
              <View style={styles.itemBody}>
                <Text style={styles.itemTitle} numberOfLines={2}>{it.title}</Text>
                {artists.length > 0 ? (
                  <View style={styles.lineupRow}>
                    <View style={{ flexDirection: 'row' }}>
                      {artists.slice(0, 3).map((a, i) => (
                        <View key={i} style={{ marginLeft: i === 0 ? 0 : -8 }}><ArtistAvatar artist={a} size={22} /></View>
                      ))}
                    </View>
                    <Text style={styles.lineupText} numberOfLines={1}>ft. {lineupSummary(artists)}</Text>
                  </View>
                ) : null}
                {it.descriptionMd ? <Text style={styles.itemDesc} numberOfLines={2}>{it.descriptionMd}</Text> : null}
                {links.length > 0 ? (
                  <Text style={styles.linkIcons}>{links.slice(0, 4).map(l => LINK_META[l.type].icon).join('  ')}</Text>
                ) : null}
                <Text style={styles.itemPrice}>{formatPaise(it.basePricePaise ?? 0)}</Text>
                {it.leadTimeHours ? <Text style={styles.itemLead}>{it.leadTimeHours}h lead time</Text> : null}
                {Array.isArray(it.occasionTags) && it.occasionTags.length > 0 ? (
                  <View style={styles.tagRow}>
                    {it.occasionTags.slice(0, 3).map((t: string) => <Text key={t} style={styles.tag}>{t}</Text>)}
                  </View>
                ) : null}
                <Text style={styles.viewMore}>View details ›</Text>
              </View>
            </Pressable>
            );
          })
        )}
        </>}

        {/* Reviews */}
        {reviews.length > 0 ? (
          <>
            <Text style={styles.sectionTitle}>Reviews ({reviews.length})</Text>
            {reviews.map((r, idx) => (
              <View key={idx} style={styles.reviewCard}>
                <View style={styles.reviewHead}>
                  <View style={styles.reviewAvatar}><Text style={styles.reviewAvatarText}>{(r.reviewerName ?? 'V').charAt(0).toUpperCase()}</Text></View>
                  <View style={{ flex: 1 }}>
                    <Text style={styles.reviewName}>{r.reviewerName ?? 'Verified customer'}</Text>
                    {(r.eventType || r.date) ? (
                      <Text style={styles.reviewMeta}>{[r.eventType, r.date ? new Date(r.date).toLocaleDateString('en-IN') : null].filter(Boolean).join(' · ')}</Text>
                    ) : null}
                  </View>
                  <Text style={styles.reviewStars}>{stars(r.rating ?? 0)}</Text>
                </View>
                <Text style={r.comment ? styles.reviewComment : styles.reviewNoComment}>{r.comment || '(No written comment)'}</Text>
              </View>
            ))}
          </>
        ) : null}

        {/* Service area & policy */}
        <Text style={styles.sectionTitle}>Service area</Text>
        <Text style={styles.about}>
          {Array.isArray(listing.cities) && listing.cities.length > 0 ? listing.cities.join(', ') : (listing.homeCity ?? 'Local only')}
        </Text>
        {listing.outstationCapable ? <Text style={styles.metaGreen}>✓ Available for outstation events</Text> : null}
        {listing.cancellationPolicy ? (
          <>
            <Text style={styles.sectionTitle}>Cancellation</Text>
            <Text style={styles.about}>{listing.cancellationPolicy}</Text>
          </>
        ) : null}
      </View>

      {openItem ? <ItemSheet item={openItem} onClose={() => setOpenItem(null)} /> : null}
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  container:    { flex: 1, backgroundColor: '#f9fafb' },
  center:       { flex: 1, alignItems: 'center', justifyContent: 'center', backgroundColor: '#f9fafb', padding: 24 },
  emptyIcon:    { fontSize: 44, marginBottom: 10 },
  emptyTitle:   { fontSize: 17, fontWeight: '700', color: '#374151' },
  hero:         { width: '100%', height: 180, backgroundColor: '#e5e7eb' },
  body:         { padding: 16 },
  headerRow:    { flexDirection: 'row', alignItems: 'center', gap: 12 },
  emojiBox:     { width: 56, height: 56, borderRadius: 14, backgroundColor: '#fff7ed', alignItems: 'center', justifyContent: 'center' },
  emoji:        { fontSize: 28 },
  bizName:      { fontSize: 20, fontWeight: '800', color: '#111827' },
  tagline:      { fontSize: 13, color: '#6b7280', marginTop: 2 },
  trustRow:     { flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center', gap: 8, marginTop: 12 },
  badge:        { paddingHorizontal: 10, paddingVertical: 4, borderRadius: 100 },
  badgeText:    { fontSize: 11, fontWeight: '700' },
  metaText:     { fontSize: 12, color: '#6b7280', fontWeight: '600' },
  metaGreen:    { fontSize: 12, color: '#16a34a', fontWeight: '600' },
  sectionTitle: { fontSize: 16, fontWeight: '700', color: '#111827', marginTop: 22, marginBottom: 8 },
  about:        { fontSize: 13, color: '#374151', lineHeight: 20 },
  muted:        { fontSize: 13, color: '#9ca3af' },
  itemCard:     { flexDirection: 'row', gap: 12, backgroundColor: '#fff', borderRadius: 14, padding: 12, marginBottom: 10, borderWidth: 1, borderColor: '#f3f4f6' },
  itemPhoto:    { width: 84, height: 84, borderRadius: 10, backgroundColor: '#f3f4f6' },
  itemPhotoPlaceholder: { alignItems: 'center', justifyContent: 'center' },
  itemBody:     { flex: 1 },
  itemTitle:    { fontSize: 14, fontWeight: '700', color: '#111827' },
  itemDesc:     { fontSize: 12, color: '#6b7280', marginTop: 2, lineHeight: 16 },
  itemPrice:    { fontSize: 14, fontWeight: '800', color: '#f97316', marginTop: 6 },
  itemLead:     { fontSize: 11, color: '#9ca3af', marginTop: 2 },
  tagRow:       { flexDirection: 'row', flexWrap: 'wrap', gap: 6, marginTop: 6 },
  tag:          { fontSize: 10, color: '#6b7280', backgroundColor: '#f3f4f6', paddingHorizontal: 8, paddingVertical: 3, borderRadius: 100, overflow: 'hidden' },
  reviewCard:   { backgroundColor: '#fff', borderRadius: 14, padding: 14, marginBottom: 10, borderWidth: 1, borderColor: '#f3f4f6' },
  reviewHead:   { flexDirection: 'row', alignItems: 'center', gap: 10 },
  reviewAvatar: { width: 34, height: 34, borderRadius: 17, backgroundColor: '#f97316', alignItems: 'center', justifyContent: 'center' },
  reviewAvatarText: { color: '#fff', fontWeight: '700', fontSize: 14 },
  reviewName:   { fontSize: 13, fontWeight: '700', color: '#111827' },
  reviewMeta:   { fontSize: 11, color: '#9ca3af', marginTop: 1 },
  reviewStars:  { fontSize: 13, color: '#f59e0b' },
  reviewComment:{ fontSize: 13, color: '#374151', marginTop: 8, lineHeight: 19 },
  reviewNoComment: { fontSize: 13, color: '#9ca3af', fontStyle: 'italic', marginTop: 8 },

  photoBadge:   { position: 'absolute', right: 4, bottom: 4, backgroundColor: 'rgba(0,0,0,0.6)', borderRadius: 100, paddingHorizontal: 6, paddingVertical: 1 },
  photoBadgeText: { color: '#fff', fontSize: 10, fontWeight: '700' },
  lineupRow:    { flexDirection: 'row', alignItems: 'center', gap: 6, marginTop: 4 },
  lineupText:   { flex: 1, fontSize: 11, color: '#4b5563' },
  linkIcons:    { fontSize: 13, marginTop: 4 },
  viewMore:     { fontSize: 11, color: '#f97316', fontWeight: '700', marginTop: 6 },
  avatar:       { overflow: 'hidden', backgroundColor: '#ffedd5', alignItems: 'center', justifyContent: 'center', borderWidth: 2, borderColor: '#fff' },
  avatarText:   { color: '#c2410c', fontWeight: '800' },

  sheet:        { flex: 1, backgroundColor: '#fff' },
  sheetHeader:  { flexDirection: 'row', alignItems: 'center', gap: 12, paddingHorizontal: 16, paddingVertical: 14, borderBottomWidth: 1, borderBottomColor: '#f3f4f6' },
  sheetTitle:   { flex: 1, fontSize: 16, fontWeight: '800', color: '#111827' },
  close:        { fontSize: 20, color: '#6b7280' },
  sheetPrice:   { fontSize: 18, fontWeight: '800', color: '#f97316' },
  counter:      { position: 'absolute', top: 10, right: 12, backgroundColor: 'rgba(0,0,0,0.6)', borderRadius: 100, paddingHorizontal: 8, paddingVertical: 2 },
  counterText:  { color: '#fff', fontSize: 11, fontWeight: '700' },
  dots:         { flexDirection: 'row', justifyContent: 'center', gap: 6, paddingVertical: 8 },
  dot:          { width: 6, height: 6, borderRadius: 3, backgroundColor: '#d1d5db' },
  dotActive:    { backgroundColor: '#f97316', width: 14 },
  artistCell:   { width: 88, alignItems: 'center' },
  artistName:   { fontSize: 12, fontWeight: '700', color: '#111827', marginTop: 6, textAlign: 'center' },
  artistRole:   { fontSize: 11, color: '#6b7280', textAlign: 'center' },
  includeRow:   { fontSize: 13, color: '#374151', lineHeight: 22 },
  check:        { color: '#16a34a', fontWeight: '800' },
  linkRow:      { flexDirection: 'row', flexWrap: 'wrap', gap: 8 },
  linkChip:     { borderWidth: 1, borderColor: '#d1d5db', borderRadius: 100, paddingHorizontal: 12, paddingVertical: 6 },
  linkChipText: { fontSize: 13, color: '#1f2937', fontWeight: '600' },
});
