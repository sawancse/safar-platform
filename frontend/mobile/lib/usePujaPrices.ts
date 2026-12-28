import { useEffect, useState } from 'react';
import { api } from '@/lib/api';
import type { PujaService } from '@/lib/panditCatalog';

/** Puts the current puja prices on catalog items; the standard price shows until they are loaded. */
export function usePujaPrices(): (pujas: PujaService[]) => PujaService[] {
  const [prices, setPrices] = useState<Record<string, number>>({});
  useEffect(() => {
    let cancelled = false;
    api.getFixedPrices().then(p => { if (!cancelled) setPrices(p.PUJA ?? {}); }).catch(() => {});
    return () => { cancelled = true; };
  }, []);
  return pujas => pujas.map(p => ({ ...p, pricePaise: prices[p.key] ?? p.pricePaise }));
}
