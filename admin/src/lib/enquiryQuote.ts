import type { FixedPriceRow } from './api';

/**
 * Price estimate and ready WhatsApp messages for a customer request.
 * The sums follow the order pages: ServicePriceList.price in services-service. All amounts are in paise.
 */
export type EnquiryInfo = { name: string; serviceType: string; city: string; area?: string; eventDate?: string; message?: string; note?: string };

/** 'Mahadevapura 560048, Bangalore'. Older requests have it all in the city. */
export const placeOf = (e: { city: string; area?: string }) => [e.area, e.city].filter(Boolean).join(', ');
export type Line = { kind: string; key: string; label: string; unit: number; qty: number; times: number };
export type Lang = 'en' | 'hi';
export type MessageKind = 'hello' | 'price' | 'reminder' | 'sorry' | 'supplier';

/** Request type → what its order page sells. Anything else has no price list: the price is typed. */
const PRICED: Record<string, { kinds: string[]; rule: string; advance: number }> = {
  APPLIANCE_RENTAL: { kinds: ['APPLIANCE'], rule: 'APPLIANCE_RENTAL', advance: 50 },
  PANDIT: { kinds: ['PUJA'], rule: 'PANDIT_PUJA', advance: 60 },
  CAKE_DESIGNER: { kinds: ['CAKE_WEIGHT', 'CAKE_DESIGN'], rule: 'DESIGNER_CAKE', advance: 100 },
  DECORATOR: { kinds: ['DECOR'], rule: 'EVENT_DECOR', advance: 60 },
  SINGER: { kinds: ['GENRE'], rule: 'LIVE_MUSIC', advance: 60 },
  STAFF_HIRE: { kinds: ['STAFF', 'STAFF_EXTRA_HOUR'], rule: 'STAFF_HIRE', advance: 60 },
};
export const hasPriceList = (type: string) => type in PRICED;
export const advancePct = (type: string) => PRICED[type]?.advance ?? 0;
/** What the second number of a line counts, if it has one */
export const timesUnit = (kind: string) => (kind === 'APPLIANCE' ? 'days' : kind === 'STAFF_EXTRA_HOUR' ? 'hours' : '');

export function choices(type: string, prices: FixedPriceRow[]): FixedPriceRow[] {
  const p = PRICED[type];
  if (!p) return [];
  return prices.filter(r => p.kinds.includes(r.kind) || (type === 'SINGER' && r.kind === 'FEE' && r.key === 'sound_equipment'));
}
export const lineFor = (r: FixedPriceRow, qty = 1, times = 1): Line => ({ kind: r.kind, key: r.key, label: r.label, unit: r.current, qty, times });
export const deliveryFee = (type: string, prices: FixedPriceRow[]) =>
  type === 'APPLIANCE_RENTAL' ? prices.find(r => r.kind === 'FEE' && r.key === 'appliance_delivery')?.current ?? 0 : 0;

const WORDS_TO_SKIP = new Set(['automatic', 'machine', 'electric', 'large', 'full', 'half', 'size', 'commercial', 'portable', 'heavy', 'duty',
  'the', 'for', 'and', 'with', 'need', 'rent', 'puja', 'pooja', 'standard', 'premium', 'cake', 'stage', 'extra', 'hour', 'item']);
const words = (s: string) => s.toLowerCase().split(/[^a-z0-9]+/).filter(w => w.length > 2 && !WORDS_TO_SKIP.has(w));

/** The first guess: what the customer wrote, matched to the price list. The admin can change all of it. */
export function guessLines(e: EnquiryInfo, prices: FixedPriceRow[]): Line[] {
  const said = `${e.message ?? ''} ${e.note ?? ''}`;
  const asked = new Set(words(e.message ?? ''));
  const number = (...patterns: RegExp[]) => {
    for (const p of patterns) {
      const n = Number(said.match(p)?.[1]);
      if (n >= 1 && n <= 500) return n;
    }
    return 1;
  };
  let best: FixedPriceRow | undefined, score = 0;
  for (const r of choices(e.serviceType, prices)) {
    if (r.kind === 'FEE' || r.kind === 'STAFF_EXTRA_HOUR' || r.kind === 'CAKE_WEIGHT') continue;
    const name = words(r.label);
    const hits = name.filter(w => asked.has(w) || asked.has(`${w}s`)).length;
    const s = hits ? hits + hits / name.length : 0;
    if (s > score) { best = r; score = s; }
  }
  if (!best) return [];
  const qty = number(/quantity:?\s*(\d+)/i, /(\d+)\s*(?:machines?|pieces?|pcs|units?)\b/i);
  const days = number(/(\d+)\s*days?\b/i, /\bdays:?\s*(\d+)(?!\d|\s*(?:to|-))/i);
  return [lineFor(best, ['APPLIANCE', 'STAFF'].includes(best.kind) ? qty : 1, best.kind === 'APPLIANCE' ? Math.min(days, 90) : 1)];
}

export type Estimate = { subtotal: number; dateCharge: number; dateReason: string; delivery: number; gst: number; total: number; advance: number };

export function estimate(type: string, lines: Line[], delivery: number, date: string | undefined, prices: FixedPriceRow[]): Estimate {
  const subtotal = lines.reduce((sum, l) => sum + l.unit * l.qty * (timesUnit(l.kind) ? l.times : 1), 0);
  const rule = PRICED[type]?.rule;
  const rate = (kind: string, key = rule) => prices.find(r => r.kind === kind && r.key === key)?.current ?? 0;
  let weekend = 0, muhurat = 0;
  if (date && rule) {
    const day = new Date(`${date}T00:00:00Z`).getUTCDay();
    if (day === 0 || day === 6) weekend = rate('WEEKEND_PCT');
    if (rate('MUHURAT_DATE', date)) muhurat = rate('MUHURAT_PCT');
  }
  const dateCharge = Math.round(subtotal * Math.max(weekend, muhurat) / 1_000_000) * 100;   // whole rupees, as the server does
  const before = subtotal + dateCharge + delivery;
  const gst = Math.round(before * 0.18);
  const total = before + gst;
  return { subtotal, dateCharge, dateReason: muhurat >= weekend ? 'Muhurat day' : 'Weekend', delivery, gst, total, advance: Math.round(total * advancePct(type) / 100) };
}

export type SupplierLead = { id: string; phone: string; businessName?: string; serviceType: string; city?: string; locality?: string; optedIn?: boolean };
export type WhatsAppConsent = { phone: string; action: 'OPT_IN' | 'OPT_OUT'; name?: string; category?: string; city?: string; pincode?: string };

/** Business kinds on the bhramankaro.com/whatsapp form ('other' fits no service). */
const OPT_IN_TYPE: Record<string, string> = {
  pg: 'STAY', stay: 'STAY', venue: 'VENUE', tent: 'TENT_HOUSE', decorate: 'DECORATOR', mehndi: 'MEHENDI', makeup: 'MAKEUP_ARTIST',
  cook: 'COOK', photo: 'PHOTOGRAPHER', driver: 'DRIVER_HIRE', rental: 'APPLIANCE_RENTAL',
};

const cityWords = (s: string) => ` ${s.toLowerCase().replace(/[^a-z\u0900-\u097f]+/g, ' ').trim()} `
  .replace(' bengaluru ', ' bangalore ').replace(' new delhi ', ' delhi ').replace(' bombay ', ' mumbai ');

/**
 * WhatsApp opt-ins, then vendor leads, for the same service in the customer's city ('Powai, Mumbai 400076' is in 'Mumbai').
 * One per phone; numbers that asked us to stop are left out.
 */
export function suppliersFor(e: EnquiryInfo, leads: { lead: SupplierLead; stage: string }[], consents: WhatsAppConsent[]): SupplierLead[] {
  const place = cityWords(placeOf(e)), seen = new Set(consents.filter(c => c.action === 'OPT_OUT').map(c => c.phone));
  const optedIn = consents.filter(c => c.action === 'OPT_IN').map((c): SupplierLead => ({
    id: `optin-${c.phone}`, phone: c.phone, businessName: c.name, serviceType: OPT_IN_TYPE[c.category ?? ''] ?? '', city: c.city,
    locality: [c.city, c.pincode].filter(Boolean).join(' '), optedIn: true,
  }));
  const usable = leads.filter(v => !['NOT_INTERESTED', 'INVALID'].includes(v.stage)).map(v => v.lead);
  return [...optedIn, ...usable].filter(l => l.serviceType === e.serviceType && !!l.city?.trim() && place.includes(cityWords(l.city)))
    .filter(l => !seen.has(l.phone) && !!seen.add(l.phone));
}

export const rupees = (paise: number) => '₹' + (paise / 100).toLocaleString('en-IN', { maximumFractionDigits: 2 });

const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
/** '2027-01-05', 3 days → '5 Jan 2027 to 7 Jan 2027 (3 days)' */
export function when(date: string | undefined, days: number, lang: Lang): string {
  if (!date) return '';
  const show = (d: Date) => `${d.getUTCDate()} ${MONTHS[d.getUTCMonth()]} ${d.getUTCFullYear()}`;
  const from = new Date(`${date}T00:00:00Z`);
  if (days <= 1) return show(from);
  const to = show(new Date(from.getTime() + (days - 1) * 86_400_000));
  return lang === 'hi' ? `${show(from)} से ${to} (${days} दिन)` : `${show(from)} to ${to} (${days} days)`;
}

const NAMES: Record<string, [string, string]> = {
  STAY: ['a hotel or stay', 'होटल या रहने की जगह'], OTHER: ['your request', 'आपकी ज़रूरत'], VENUE: ['a venue', 'वेन्यू'],
  TENT_HOUSE: ['a tent house', 'टेंट हाउस'], COOK: ['a cook', 'कुक'], DECORATOR: ['decoration', 'डेकोरेशन'], CAKE_DESIGNER: ['a cake', 'केक'],
  PHOTOGRAPHER: ['a photographer', 'फोटोग्राफर'], MAKEUP_ARTIST: ['a makeup artist', 'मेकअप आर्टिस्ट'], CARPENTER: ['a carpenter', 'कारपेंटर'],
  INTERIOR_DESIGNER: ['interior design', 'इंटीरियर डिज़ाइन'], MEHENDI: ['mehndi', 'मेहंदी'], DJ: ['a DJ', 'डीजे'], SINGER: ['live music', 'लाइव म्यूज़िक'],
  PANDIT: ['a pandit', 'पंडित जी'], STAFF_HIRE: ['event staff', 'इवेंट स्टाफ'], APPLIANCE_RENTAL: ['appliances on rent', 'किराए पर मशीन'],
  DRIVER_HIRE: ['a driver', 'ड्राइवर'],
};
const listed = (lines: Line[]) => lines.map(l => (l.qty > 1 ? `${l.qty} × ${l.label}` : l.label)).join(', ');

/** What we still have to ask. */
function questions(e: EnquiryInfo, lines: Line[], lang: Lang): string[] {
  const q: [string, string][] = [];
  if (!e.eventDate) q.push(['Which date do you need it?', 'आपको किस तारीख को चाहिए?']);
  switch (e.serviceType) {
    case 'APPLIANCE_RENTAL':
      if (!lines.length) q.push(['Which machine, and how many?', 'कौन सी मशीन और कितनी चाहिए?']);
      q.push(lines.some(l => l.times > 1) ? ['About how many guests?', 'लगभग कितने मेहमान हैं?']
        : ['For how many days, and about how many guests?', 'कितने दिन के लिए और लगभग कितने मेहमान हैं?'],
        ['The delivery address and time?', 'डिलीवरी का पता और समय क्या है?']); break;
    case 'STAY': q.push(['How many nights, people and rooms?', 'कितनी रात, कितने लोग और कितने कमरे?'], ['Your budget per night?', 'एक रात का बजट कितना है?']); break;
    case 'PANDIT': q.push(['Which puja, and at what time?', 'कौन सी पूजा और किस समय?'], ['The address or area?', 'पता या इलाका क्या है?']); break;
    case 'CAKE_DESIGNER': q.push(['The weight, flavour and design?', 'वज़न, फ्लेवर और डिज़ाइन?'], ['The delivery address and time?', 'डिलीवरी का पता और समय?']); break;
    case 'STAFF_HIRE': q.push(['How many staff, for which work and how many hours?', 'कितने लोग, किस काम के लिए और कितने घंटे?'], ['The address and start time?', 'पता और शुरू होने का समय?']); break;
    case 'DRIVER_HIRE': q.push(['From where to where, and for how many days?', 'कहाँ से कहाँ और कितने दिन?'], ['Do you need the car too, or only a driver?', 'गाड़ी भी चाहिए या सिर्फ ड्राइवर?']); break;
    case 'CARPENTER': case 'INTERIOR_DESIGNER': q.push(['What work do you need done?', 'क्या काम करवाना है?'], ['The address, and a photo if you have one?', 'पता, और हो सके तो एक फोटो?']); break;
    default: q.push(['The occasion, time and number of guests?', 'कौन सा कार्यक्रम, किस समय और कितने मेहमान?'], ['The address and your budget?', 'पता और आपका बजट क्या है?']);
  }
  return q.map(x => x[lang === 'hi' ? 1 : 0]);
}

export function writeMessage(kind: MessageKind, lang: Lang, e: EnquiryInfo, lines: Line[], est: Estimate, typedTotal: number): string {
  const hi = lang === 'hi';
  const [en, hin] = NAMES[e.serviceType] ?? NAMES.OTHER;
  const what = lines.length ? listed(lines) : hi ? hin : en;
  const days = Math.max(1, ...lines.filter(l => l.kind === 'APPLIANCE').map(l => l.times));
  const date = when(e.eventDate, days, lang);
  const greet = hi ? `नमस्ते ${e.name}, मैं BhramanKaro से हूँ।` : `Hello ${e.name}, this is BhramanKaro.`;
  const about = hi ? `${what}, ${placeOf(e)}${date ? `, ${date}` : ''}` : `${what} in ${placeOf(e)}${date ? `, ${date}` : ''}`;
  if (kind === 'hello') {
    const ask = questions(e, lines, lang).map(q => `• ${q}`).join('\n');
    return hi ? `${greet} आपने हमसे पूछा था: ${about}।\n\nकृपया बताइए:\n${ask}\n\nइसके बाद हम आपको कीमत बताएँगे।`
      : `${greet} You asked us about ${about}.\n\nPlease tell us:\n${ask}\n\nWe will then send you the price.`;
  }
  if (kind === 'reminder') {
    return hi ? `${greet} हमने आपको ${about} के लिए मैसेज किया था। क्या आपको अभी भी चाहिए? हाँ या नहीं लिख दीजिए।`
      : `${greet} We messaged you about ${about}. Do you still need it? Please reply yes or no.`;
  }
  if (kind === 'sorry') {
    return hi ? `${greet} माफ़ कीजिए, ${about} के लिए अभी हमारे पास कोई उपलब्ध नहीं है। क्या दूसरी तारीख या कोई और विकल्प चलेगा?`
      : `${greet} Sorry, we could not arrange ${about}. Would another date or another option work for you?`;
  }
  if (kind === 'supplier') {
    // Goes to other businesses, so nothing about who the customer is.
    const need = lines.length ? listed(lines) : hi ? hin : en;
    const rent = e.serviceType === 'APPLIANCE_RENTAL';
    return hi ? `नमस्ते, BhramanKaro से। हमें ${rent ? 'किराए पर ' : ''}चाहिए: ${need}।\nजगह: ${placeOf(e)}${date ? `\nतारीख: ${date}` : ''}\n\nकृपया भेजिए:\n• कुल कीमत${rent ? ', डिलीवरी और वापस ले जाने का खर्च' : ''}\n• ${rent ? 'डिपॉज़िट, साइज़ और मशीन की फोटो' : 'क्या उस तारीख को खाली हैं, और काम की फोटो'}`
      : `Hello, this is BhramanKaro. We need${rent ? ' on rent' : ''}: ${need}.\nPlace: ${placeOf(e)}${date ? `\nDate: ${date}` : ''}\n\nPlease send:\n• Your total price${rent ? ', with delivery and pickup' : ''}\n• ${rent ? 'Deposit, size and a photo of the machine' : 'If you are free on that date, and photos of your work'}`;
  }
  // price
  const rows: string[] = [];
  let total = typedTotal;
  if (hasPriceList(e.serviceType)) {
    total = est.total;
    for (const l of lines) {
      const t = timesUnit(l.kind);
      const unit = t && l.times > 1 ? ` × ${l.times} ${hi ? (t === 'days' ? 'दिन' : 'घंटे') : t}` : '';
      rows.push(`${l.label}${l.qty > 1 ? ` × ${l.qty}` : ''}${unit}: ${rupees(l.unit * l.qty * (t ? l.times : 1))}`);
    }
    if (est.dateCharge) rows.push(`${hi ? (est.dateReason === 'Weekend' ? 'वीकेंड' : 'मुहूर्त का दिन') : est.dateReason}: ${rupees(est.dateCharge)}`);
    if (est.delivery) rows.push(`${hi ? 'डिलीवरी और वापसी' : 'Delivery and pickup'}: ${rupees(est.delivery)}`);
    rows.push(`GST 18%: ${rupees(est.gst)}`);
  }
  rows.push(`*${hi ? 'कुल' : 'Total'}: ${rupees(total)}*`);
  const pct = advancePct(e.serviceType);
  const pay = !pct ? '' : pct === 100 ? (hi ? 'ऑर्डर पर पूरा पेमेंट होगा। ' : 'Full payment when you order. ')
    : hi ? `बुक करने के लिए एडवांस: ${rupees(est.advance)}। ` : `Advance to book: ${rupees(est.advance)}. `;
  return hi ? `${greet} ${about} के लिए अनुमानित कीमत:\n\n${rows.join('\n')}\n\n${pay}बुकिंग पक्की करने से पहले हम उपलब्धता और अंतिम कीमत बताएँगे। आगे बढ़ना हो तो हाँ लिखिए।`
    : `${greet} Here is our estimate for ${about}:\n\n${rows.join('\n')}\n\n${pay}We will confirm availability and the final price before you book. Reply YES to go ahead.`;
}
