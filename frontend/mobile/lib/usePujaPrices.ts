import { useEffect, useState } from 'react';
import { api } from '@/lib/api';
import type { PujaService } from '@/lib/panditCatalog';

type Prices = Record<string, Record<string, number>>;

/** Puts the current puja prices on catalog items; the standard price shows until they are loaded. */
export function usePujaPrices() {
  const [prices, setPrices] = useState<Prices>({});
  useEffect(() => {
    let cancelled = false;
    api.getFixedPrices().then(p => { if (!cancelled) setPrices(p); }).catch(() => {});
    return () => { cancelled = true; };
  }, []);

  const withPrices = (pujas: PujaService[]) => pujas.map(p => ({ ...p, pricePaise: prices.PUJA?.[p.key] ?? p.pricePaise }));

  /** Weekend or muhurat extra, only the higher one. Same rule and rounding as ServicePriceList on the server. */
  const datePrice = (isoDate: string, paise: number) => {
    const day = new Date(`${isoDate}T00:00:00Z`).getUTCDay();
    const weekend = day === 0 || day === 6 ? prices.WEEKEND_PCT?.PANDIT_PUJA ?? 0 : 0;
    const muhurat = prices.MUHURAT_DATE?.[isoDate] ? prices.MUHURAT_PCT?.PANDIT_PUJA ?? 0 : 0;
    const rate = Math.max(weekend, muhurat);
    return {
      charge: Math.round(paise * rate / 1_000_000) * 100,
      label: `${muhurat >= weekend ? 'Muhurat day' : 'Weekend'} price (+${rate / 100}%)`,
    };
  };

  return { withPrices, datePrice };
}
