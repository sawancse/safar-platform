/**
 * Mobile copy of safar-web lib/item-extras.ts: vendor-supplied extras for a
 * storefront service item, stored in the item's `options` JSON.
 *
 *   options.links    — [{ type, url }] social / video / website links
 *   options.includes — ["Stage setup", ...]
 *   options.artists  — [{ name, role?, photoUrl?, link? }] line-up
 *
 * Vendor input shown publicly, so every link/image goes through safeUrl /
 * safeImageUrl (http/https only) before it's rendered or opened.
 *
 * Uses regex instead of `new URL()` — React Native's URL polyfill doesn't
 * implement `hostname`/`protocol` reliably on Expo SDK 51.
 */

export const MAX_ITEM_LINKS = 6;
export const MAX_ITEM_INCLUDES = 12;
export const MAX_ITEM_ARTISTS = 20;

export type LinkType = 'INSTAGRAM' | 'YOUTUBE' | 'FACEBOOK' | 'WHATSAPP' | 'WEBSITE' | 'OTHER';
export type ItemLink = { type: LinkType; url: string };
export type Artist = { name: string; role?: string; photoUrl?: string; link?: string };

export const LINK_META: Record<LinkType, { label: string; icon: string }> = {
  INSTAGRAM: { label: 'Instagram', icon: '📸' },
  YOUTUBE:   { label: 'YouTube',   icon: '▶️' },
  FACEBOOK:  { label: 'Facebook',  icon: '👍' },
  WHATSAPP:  { label: 'WhatsApp',  icon: '💬' },
  WEBSITE:   { label: 'Website',   icon: '🌐' },
  OTHER:     { label: 'Link',      icon: '🔗' },
};
const LINK_TYPES = Object.keys(LINK_META) as LinkType[];

// scheme://host[:port][/rest] — host must not contain spaces, slashes, @ or quotes.
const HTTP_URL = /^(https?):\/\/([^\s/?#@"'<>\\]+)([/?#][^\s"'<>\\]*)?$/i;

function hostOf(url: string): string | null {
  const m = HTTP_URL.exec(url);
  return m ? m[2].replace(/:\d+$/, '').toLowerCase() : null;
}

/** Normalised http(s) web link, or null. Bare "instagram.com/x" gets https://. */
export function safeUrl(raw: unknown): string | null {
  if (typeof raw !== 'string') return null;
  let s = raw.trim();
  if (!s) return null;
  if (!/^[a-z][a-z0-9+.-]*:/i.test(s)) s = `https://${s}`;
  const host = hostOf(s);
  if (!host || !host.includes('.')) return null;
  return s;
}

/** Uploaded-image URL: http(s) only (localhost allowed for dev uploads). */
export function safeImageUrl(raw: unknown): string | null {
  if (typeof raw !== 'string') return null;
  const s = raw.trim();
  return s && hostOf(s) ? s : null;
}

export function detectLinkType(url: string): LinkType {
  const host = hostOf(safeUrl(url) ?? '') ?? '';
  if (/(^|\.)instagram\.com$|(^|\.)instagr\.am$/.test(host)) return 'INSTAGRAM';
  if (/(^|\.)youtube\.com$|(^|\.)youtu\.be$/.test(host)) return 'YOUTUBE';
  if (/(^|\.)facebook\.com$|(^|\.)fb\.(com|watch)$/.test(host)) return 'FACEBOOK';
  if (/(^|\.)wa\.me$|(^|\.)whatsapp\.com$/.test(host)) return 'WHATSAPP';
  return 'WEBSITE';
}

export function readLinks(options: Record<string, any> | null | undefined): ItemLink[] {
  const raw = options?.links;
  if (!Array.isArray(raw)) return [];
  const out: ItemLink[] = [];
  for (const l of raw) {
    const url = safeUrl(l?.url);
    if (!url) continue;
    out.push({ type: LINK_TYPES.includes(l?.type) ? l.type : detectLinkType(url), url });
    if (out.length >= MAX_ITEM_LINKS) break;
  }
  return out;
}

export function readIncludes(options: Record<string, any> | null | undefined): string[] {
  const raw = options?.includes;
  if (!Array.isArray(raw)) return [];
  return raw.filter((s): s is string => typeof s === 'string' && !!s.trim())
    .map(s => s.trim().slice(0, 120)).slice(0, MAX_ITEM_INCLUDES);
}

export function readArtists(options: Record<string, any> | null | undefined): Artist[] {
  const raw = options?.artists;
  if (!Array.isArray(raw)) return [];
  const out: Artist[] = [];
  for (const a of raw) {
    const name = typeof a?.name === 'string' ? a.name.trim().slice(0, 80) : '';
    if (!name) continue;
    const role = typeof a?.role === 'string' && a.role.trim() ? a.role.trim().slice(0, 60) : undefined;
    out.push({
      name, role,
      photoUrl: safeImageUrl(a?.photoUrl) ?? undefined,
      link: safeUrl(a?.link) ?? undefined,
    });
    if (out.length >= MAX_ITEM_ARTISTS) break;
  }
  return out;
}

export function lineupSummary(artists: Artist[], show = 2): string {
  if (!artists.length) return '';
  const names = artists.slice(0, show).map(a => a.name).join(', ');
  return artists.length > show ? `${names} +${artists.length - show}` : names;
}

export function initials(name: string): string {
  return name.split(/\s+/).filter(Boolean).slice(0, 2).map(w => w[0]!.toUpperCase()).join('') || '?';
}

/** All photos, cover first, de-duplicated, unsafe URLs dropped. */
export function itemPhotos(item: { heroPhotoUrl?: string | null; photos?: string[] | null }): string[] {
  const all = [item.heroPhotoUrl, ...(item.photos ?? [])]
    .map(p => safeImageUrl(p))
    .filter((p): p is string => !!p);
  return Array.from(new Set(all));
}
