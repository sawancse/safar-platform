import { useCallback, useEffect, useRef, useState } from 'react';
import axios from 'axios';
import { isOverdue, toRow } from './serviceBookings';

/** Something waiting for a person. `page` is the menu page where it is handled. */
export type Work = { id: string; page: string; one: string; many: string; urgent?: boolean; count: number | null };

const BASE = (import.meta.env.VITE_API_URL || '') + '/api/v1';
const EVERY_MS = 5 * 60_000;
const MIN_GAP_MS = 60_000;

const list = async (path: string): Promise<any[]> => {
  const { data } = await axios.get(BASE + path, {
    headers: { Authorization: `Bearer ${localStorage.getItem('admin_token') ?? ''}` },
  });
  if (Array.isArray(data)) return data;
  if (Array.isArray(data?.content)) return data.content;
  throw new Error('Unexpected answer');
};

type Source = Omit<Work, 'count'> & { load: () => Promise<number> };

/** Order = order on the dashboard. A failed check is shown as unknown, never as zero. */
const SOURCES: Source[] = [
  { id: 'payouts', page: '/payouts', one: 'failed payout', many: 'failed payouts', urgent: true,
    load: async () => (await list('/admin/payouts')).filter(p => p.status === 'FAILED' || p.status === 'REVERSED').length },
  { id: 'refunds', page: '/refunds', one: 'failed refund', many: 'failed refunds', urgent: true,
    load: async () => (await Promise.all([list('/admin/bookings/cancel-refunds'), list('/chef-events/admin/cancel-refunds')]))
      .flat().filter(r => r.status === 'FAILED').length },
  { id: 'overdue', page: '/service-bookings', one: 'paid service booking past its date', many: 'paid service bookings past their date', urgent: true,
    load: async () => {
      const [events, home] = await Promise.all(['chef-events', 'chef-bookings'].map(p => list(`/${p}/admin/all?size=200&sort=createdAt,desc`)));
      return [...events.map(e => toRow('event', e)), ...home.map(b => toRow('booking', b))].filter(r => isOverdue(r)).length;
    } },
  { id: 'enquiries', page: '/enquiries', one: 'customer to call back', many: 'customers to call back', urgent: true,
    load: async () => (await list('/services/admin/enquiries')).filter(e => e.status === 'NEW').length },
  { id: 'kyc', page: '/kyc', one: 'KYC to check', many: 'KYCs to check',
    load: async () => (await list('/admin/kyc?status=SUBMITTED')).length },
  { id: 'listings', page: '/listings', one: 'stay listing to review', many: 'stay listings to review',
    load: async () => (await list('/admin/listings/pending')).length },
  { id: 'service-listings', page: '/service-listings', one: 'service listing to review', many: 'service listings to review',
    load: async () => (await Promise.all([list('/services/admin/listings?status=PENDING_REVIEW'), list('/services/admin/listings/pending-changes')]))
      .flat().length },
  { id: 'vendor-docs', page: '/service-listings', one: 'vendor document to check', many: 'vendor documents to check',
    load: async () => (await list('/services/admin/kyc-documents?status=PENDING')).length },
];

export type WorkState = { work: Work[]; loading: boolean; refresh: () => void };

/** Checks what is waiting: now, every five minutes while the tab is visible, and when `trigger` changes. */
export function useWorkCounts(trigger: string): WorkState {
  const [work, setWork] = useState<Work[]>([]);
  const [loading, setLoading] = useState(true);
  const last = useRef(0);
  const busy = useRef(false);

  const refresh = useCallback(async () => {
    if (busy.current) return;
    busy.current = true;
    last.current = Date.now();
    setLoading(true);
    try {
      setWork(await Promise.all(SOURCES.map(async ({ load, ...s }) => ({ ...s, count: await load().catch(() => null) }))));
    } finally {
      busy.current = false;
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    if (Date.now() - last.current > MIN_GAP_MS) refresh();
  }, [trigger, refresh]);

  useEffect(() => {
    const check = () => { if (!document.hidden && Date.now() - last.current >= EVERY_MS) refresh(); };
    const t = setInterval(check, 60_000);
    document.addEventListener('visibilitychange', check);
    return () => { clearInterval(t); document.removeEventListener('visibilitychange', check); };
  }, [refresh]);

  return { work, loading, refresh };
}
