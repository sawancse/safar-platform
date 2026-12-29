import { useEffect, useMemo, useState } from 'react';
import { Alert, Button, DatePicker, Input, InputNumber, Modal, Radio, Select, Space, Typography, message } from 'antd';
import { CloseOutlined, WhatsAppOutlined } from '@ant-design/icons';
import dayjs from 'dayjs';
import { adminApi, type FixedPriceRow } from '../lib/api';
import {
  advancePct, choices, deliveryFee, estimate, guessLines, hasPriceList, lineFor, rupees, timesUnit, writeMessage,
  type EnquiryInfo, type Lang, type Line, type MessageKind,
} from '../lib/enquiryQuote';

const { Text } = Typography;

export type EnquiryToAnswer = EnquiryInfo & { id: number; phone: string; email?: string; status: string };

const KINDS: { value: MessageKind; label: string }[] = [
  { value: 'hello', label: 'Hello + questions' }, { value: 'price', label: 'Price estimate' }, { value: 'reminder', label: 'Reminder' },
  { value: 'sorry', label: 'Not available' }, { value: 'supplier', label: 'Ask a supplier' },
];
const money = { min: 0, max: 1_000_000, precision: 2, prefix: '₹', controls: false } as const;

/** Price estimate and ready messages for one request. Nothing is sent from here: WhatsApp opens and the admin presses send. */
export default function EnquiryMessageModal({ row, token, onSave, onClose }: {
  row: EnquiryToAnswer; token: string; onSave: (change: { status?: string; note?: string }) => Promise<void>; onClose: () => void;
}) {
  const listed = hasPriceList(row.serviceType);
  const [prices, setPrices] = useState<FixedPriceRow[]>([]);
  const [loading, setLoading] = useState(listed);
  const [error, setError] = useState('');
  const [lines, setLines] = useState<Line[]>([]);
  const [delivery, setDelivery] = useState(0);
  const [date, setDate] = useState(row.eventDate);
  const [typed, setTyped] = useState(0);
  const [cost, setCost] = useState(0);
  const [kind, setKind] = useState<MessageKind>('hello');
  const [lang, setLang] = useState<Lang>('en');
  const [edited, setEdited] = useState<string | null>(null);

  useEffect(() => {
    if (!listed) return;
    let gone = false;
    adminApi.listFixedPrices(token).then(p => {
      if (gone) return;
      setPrices(p); setLines(guessLines(row, p)); setDelivery(deliveryFee(row.serviceType, p));
    }).catch(e => { if (!gone) setError(e?.response?.data?.detail || 'Could not load the price list'); })
      .finally(() => { if (!gone) setLoading(false); });
    return () => { gone = true; };
    // Only when another request is opened: a saved note must not undo the admin's changes.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [row.id, token, listed]);

  const est = useMemo(() => estimate(row.serviceType, lines, delivery, date, prices), [row.serviceType, lines, delivery, date, prices]);
  const total = listed ? (lines.length ? est.total : 0) : typed;
  const written = writeMessage(kind, lang, { ...row, eventDate: date }, lines, est, typed);
  const text = edited ?? written;
  const noPrice = kind === 'price' && !total;
  const ready = !noPrice && !!text.trim() && !loading;
  const beforeGst = listed ? total - est.gst : total;
  const change = (i: number, part: Partial<Line>) => setLines(ls => ls.map((l, n) => (n === i ? { ...l, ...part } : l)));
  // A supplier is chosen inside WhatsApp, so that message has no number.
  const to = kind === 'supplier' ? '' : row.phone.replace(/\D/g, '');
  const quote = `Estimate ${rupees(total)}`;
  const note = [(row.note ?? '').replace(/\s*Estimate ₹[\d,.]*\d/g, '').trim(), quote].filter(Boolean).join(' ');

  async function copy() {
    try {
      await navigator.clipboard.writeText(text);
      message.success('Message copied');
    } catch {
      message.error('Could not copy. Select the text and copy it.');
    }
  }

  return (
    <Modal open title={`${row.name}: message and price`} onCancel={onClose} width={700} footer={<Button onClick={onClose}>Close</Button>}>
      <Space direction="vertical" size={14} style={{ width: '100%' }}>
        {row.message && <Text type="secondary">They wrote: “{row.message}”</Text>}
        {error && <Alert type="error" showIcon message={error} />}

        <div style={{ background: '#f9fafb', padding: 12, borderRadius: 8 }}>
          <Space wrap style={{ marginBottom: 8 }}>
            <Text strong>Price estimate</Text>
            <DatePicker aria-label="Date" placeholder="Date" format="D MMM YYYY" value={date ? dayjs(date) : null}
              onChange={d => setDate(d ? d.format('YYYY-MM-DD') : undefined)} />
          </Space>
          {listed ? (
            <Space direction="vertical" size={8} style={{ width: '100%' }}>
              {lines.map((l, i) => (
                <Space key={l.kind + l.key} wrap size={6}>
                  <Text style={{ display: 'inline-block', width: 190 }}>{l.label}</Text>
                  <InputNumber {...money} aria-label={`Price of ${l.label}`} style={{ width: 110 }} value={l.unit / 100} onChange={v => change(i, { unit: Math.round((v ?? 0) * 100) })} />
                  <InputNumber aria-label={`Quantity of ${l.label}`} addonBefore="Qty" min={1} max={500} precision={0} style={{ width: 105 }} value={l.qty} onChange={v => change(i, { qty: v ?? 1 })} />
                  {timesUnit(l.kind) && <InputNumber aria-label={`${timesUnit(l.kind)} for ${l.label}`} addonAfter={timesUnit(l.kind)} min={1} max={90} precision={0} style={{ width: 110 }} value={l.times} onChange={v => change(i, { times: v ?? 1 })} />}
                  <Button type="text" icon={<CloseOutlined />} aria-label={`Remove ${l.label}`} onClick={() => setLines(ls => ls.filter((_, n) => n !== i))} />
                </Space>
              ))}
              <Select showSearch optionFilterProp="label" loading={loading} value={null} placeholder="+ Add from the price list" style={{ width: 300 }}
                options={choices(row.serviceType, prices).filter(r => !lines.some(l => l.kind === r.kind && l.key === r.key))
                  .map(r => ({ value: `${r.kind}|${r.key}`, label: `${r.label} · ${rupees(r.current)}` }))}
                onChange={(v: string | null) => {
                  const r = prices.find(p => `${p.kind}|${p.key}` === v);
                  if (r) setLines(ls => [...ls, lineFor(r, 1, r.kind === 'APPLIANCE' ? ls.find(l => l.kind === 'APPLIANCE')?.times ?? 1 : 1)]);
                }} />
              {row.serviceType === 'APPLIANCE_RENTAL' && (
                <Space><Text>Delivery and pickup</Text>
                  <InputNumber {...money} aria-label="Delivery and pickup" style={{ width: 110 }} value={delivery / 100} onChange={v => setDelivery(Math.round((v ?? 0) * 100))} /></Space>
              )}
              {lines.length > 0 && (
                <Text data-testid="sum">
                  {rupees(est.subtotal)}{est.dateCharge > 0 && ` + ${est.dateReason.toLowerCase()} ${rupees(est.dateCharge)}`}{est.delivery > 0 && ` + delivery ${rupees(est.delivery)}`} + GST {rupees(est.gst)} = <Text strong>{rupees(est.total)}</Text>
                  <br />Advance {advancePct(row.serviceType)}%: {rupees(est.advance)}
                </Text>
              )}
            </Space>
          ) : (
            <Space wrap>
              <Text>Total for the customer, with any GST</Text>
              <InputNumber {...money} aria-label="Total for the customer" style={{ width: 130 }} value={typed ? typed / 100 : null} onChange={v => setTyped(Math.round((v ?? 0) * 100))} />
            </Space>
          )}
          {total > 0 && (
            <Space wrap style={{ marginTop: 8 }}>
              <Text>Supplier asks</Text>
              <InputNumber {...money} aria-label="Supplier price" style={{ width: 120 }} value={cost ? cost / 100 : null} onChange={v => setCost(Math.round((v ?? 0) * 100))} />
              {cost > 0 && (beforeGst >= cost
                ? <Text type="success">{rupees(beforeGst - cost)} left for us{listed && ', before GST'}</Text>
                : <Text type="danger">We lose {rupees(cost - beforeGst)}. Raise the price.</Text>)}
              <Button size="small" disabled={note.length > 300} onClick={() => onSave({ note })}>Save estimate in note</Button>
            </Space>
          )}
        </div>

        <Space wrap>
          <Select aria-label="Message" value={kind} style={{ width: 190 }} options={KINDS} onChange={k => { setKind(k); setEdited(null); }} />
          <Radio.Group value={lang} onChange={e => { setLang(e.target.value); setEdited(null); }} optionType="button"
            options={[{ value: 'en', label: 'English' }, { value: 'hi', label: 'हिंदी' }]} />
        </Space>
        {noPrice && <Alert type="info" showIcon message={listed ? 'Add an item above to get a price.' : 'Enter the total above first.'} />}
        {edited !== null && <Alert type="warning" message="You changed this message, so new prices or dates are not added to it."
          action={<Button size="small" onClick={() => setEdited(null)}>Write it again</Button>} />}
        <Input.TextArea aria-label="Message text" value={noPrice ? '' : text} disabled={noPrice} autoSize={{ minRows: 6, maxRows: 16 }} maxLength={1500}
          onChange={e => setEdited(e.target.value)} />
        <Space wrap>
          <Button type="primary" icon={<WhatsAppOutlined />} disabled={!ready} target="_blank" rel="noopener noreferrer"
            href={ready ? `https://wa.me/${to}?text=${encodeURIComponent(text)}` : undefined}>Open WhatsApp</Button>
          <Button disabled={!ready} onClick={copy}>Copy message</Button>
          {row.email && kind !== 'supplier' && <Button disabled={!ready}
            href={ready ? `mailto:${row.email}?subject=${encodeURIComponent('Your BhramanKaro request')}&body=${encodeURIComponent(text)}` : undefined}>Email</Button>}
          {row.status === 'NEW' && <Button onClick={() => onSave({ status: 'CONTACTED' })}>Mark as contacted</Button>}
        </Space>
        <Text type="secondary" style={{ fontSize: 12 }}>
          {kind === 'supplier' ? 'WhatsApp opens and you choose the supplier. The customer’s name and number are not in this message.' : 'WhatsApp opens with this message. Check it, then press send.'}
        </Text>
      </Space>
    </Modal>
  );
}
