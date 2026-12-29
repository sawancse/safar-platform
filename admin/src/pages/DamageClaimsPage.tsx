import { useCallback, useEffect, useState } from 'react';
import { Alert, Button, Image, Input, InputNumber, Modal, Popconfirm, Space, Spin, Table, Tag, Typography, message } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { adminApi } from '../lib/api';

const { Title, Text, Paragraph } = Typography;

type Row = {
  bookingId: string; bookingRef: string; customerName?: string; vendorName: string; depositPaise: number; claimPaise: number;
  status: string; claimedAt: string; answerBy: string; decidedPaise?: number;
};
type Rental = {
  bookingRef: string; depositPaise: number; items: { key: string; label: string; qty: number }[];
  photos: { id: string; stage: string; side: string; itemKey: string; url?: string; at: string }[];
  working: boolean; deliveryNote?: string; canDecide: boolean;
  claim?: { status: string; lines: { itemKey: string; label: string; kind: string; amountPaise: number; note: string }[]; amountPaise: number;
    answerBy: string; customerNote?: string; decidedPaise?: number; decidedNote?: string };
};

const rupees = (p?: number) => '₹' + ((p ?? 0) / 100).toLocaleString('en-IN');
const time = (iso: string) => new Date(iso).toLocaleString('en-IN', { day: 'numeric', month: 'short', hour: 'numeric', minute: '2-digit' });
const STATUS: Record<string, [string, string]> = {
  DISPUTED: ['red', 'Customer disagrees'], NO_ANSWER: ['orange', 'No answer in time'], WAITING: ['blue', 'Waiting for the customer'],
  AGREED: ['green', 'Customer agreed'], DECIDED: ['default', 'Decided by us'],
};
const KIND: Record<string, string> = { BROKEN: 'Broken or damaged', NOT_WORKING: 'Not working', DIRTY: 'Very dirty', MISSING: 'Missing piece' };
const errMsg = (e: any, other: string) => e?.response?.data?.detail || other;

/** Damage claims on rental deposits. The deposit stays on hold until the customer agrees or somebody decides here. */
export default function DamageClaimsPage() {
  const token = localStorage.getItem('admin_token') ?? '';
  const [rows, setRows] = useState<Row[]>([]);
  const [loading, setLoading] = useState(true);
  const [open, setOpen] = useState<string | null>(null);

  const load = useCallback(() => {
    setLoading(true);
    adminApi.listDamageClaims(token).then(setRows).catch(e => message.error(errMsg(e, 'Could not load the claims'))).finally(() => setLoading(false));
  }, [token]);
  useEffect(load, [load]);

  const todo = (s: string) => s === 'DISPUTED' || s === 'NO_ANSWER';
  const columns: ColumnsType<Row> = [
    { title: 'Booking', dataIndex: 'bookingRef' },
    { title: 'Customer', dataIndex: 'customerName', render: v => v || '—' },
    { title: 'Vendor', dataIndex: 'vendorName' },
    { title: 'Claim', render: (_, r) => <>{rupees(r.claimPaise)} <Text type="secondary">of {rupees(r.depositPaise)}</Text></> },
    { title: 'Status', dataIndex: 'status', render: (s, r) => <><Tag color={STATUS[s]?.[0]}>{STATUS[s]?.[1] ?? s}</Tag>{s === 'WAITING' && <Text type="secondary">until {time(r.answerBy)}</Text>}{s === 'DECIDED' && <Text type="secondary">vendor got {rupees(r.decidedPaise)}</Text>}</> },
    { title: 'Reported', dataIndex: 'claimedAt', render: time },
    { title: '', render: (_, r) => <Button type={todo(r.status) ? 'primary' : 'default'} onClick={() => setOpen(r.bookingId)}>{todo(r.status) ? 'Compare and decide' : 'View photos'}</Button> },
  ];

  return (
    <div style={{ padding: 24 }}>
      <Title level={3}>Damage Claims</Title>
      <Paragraph type="secondary">A vendor reported damage on rented appliances. You decide when the customer disagrees or does not answer in 48 hours.</Paragraph>
      <Table rowKey="bookingId" size="small" loading={loading} columns={columns} scroll={{ x: true }} locale={{ emptyText: 'No damage claims' }}
        dataSource={[...rows].sort((a, b) => Number(todo(b.status)) - Number(todo(a.status)))} />
      {open && <Decide key={open} id={open} token={token} onClose={changed => { setOpen(null); if (changed) load(); }} />}
    </div>
  );
}

function Decide({ id, token, onClose }: { id: string; token: string; onClose: (changed: boolean) => void }) {
  const [r, setR] = useState<Rental | null>(null);
  const [error, setError] = useState('');
  const [keep, setKeep] = useState<number | null>(null);
  const [note, setNote] = useState('');
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    adminApi.getRental(id, token).then(setR).catch(e => setError(errMsg(e, 'Could not load the photos')));
  }, [id, token]);

  const claim = r?.claim;
  const keepPaise = Math.round((keep ?? 0) * 100);
  const valid = keep !== null && !!claim && keepPaise <= claim.amountPaise && note.trim().length >= 5;

  async function decide() {
    setSaving(true);
    try {
      await adminApi.decideDamageClaim(id, { keepPaise, note: note.trim() }, token);
      message.success('Decided. The refund is on its way to the customer.');
      onClose(true);
    } catch (e: any) {
      message.error(errMsg(e, 'Could not save'));
    } finally {
      setSaving(false);
    }
  }

  const photos = (item: string, stage: string) => {
    const list = r!.photos.filter(p => p.itemKey === item && p.stage === stage);
    return (
      <div style={{ flex: '1 1 260px', minWidth: 0 }}>
        <Text strong>{stage === 'DELIVERY' ? 'At delivery' : 'At return'}</Text>
        {!list.length && <div><Text type="secondary">No photos</Text></div>}
        <div style={{ display: 'flex', flexWrap: 'wrap', gap: 8, marginTop: 4 }}>
          {list.map(p => (
            <div key={p.id} style={{ width: 120, fontSize: 12 }}>
              {p.url ? <Image src={p.url} width={120} height={120} style={{ objectFit: 'cover', borderRadius: 6 }} alt={`${stage.toLowerCase()} photo`} /> : 'Photo not available now'}
              <div>{p.side === 'VENDOR' ? 'Vendor' : 'Customer'}</div><Text type="secondary" style={{ fontSize: 12 }}>{time(p.at)}</Text>
            </div>
          ))}
        </div>
      </div>
    );
  };

  return (
    <Modal open width={860} title={r ? `${r.bookingRef}: damage claim` : 'Damage claim'} onCancel={() => onClose(false)} footer={<Button onClick={() => onClose(false)}>Close</Button>}>
      {error && <Alert type="error" showIcon message={error} />}
      {!r && !error && <Spin />}
      {r && claim && (
        <Space direction="vertical" size={16} style={{ width: '100%' }}>
          <div>
            <Text strong>The vendor asks for {rupees(claim.amountPaise)} of the {rupees(r.depositPaise)} deposit</Text>
            <ul style={{ margin: '4px 0', paddingLeft: 20 }}>{claim.lines.map((l, i) => <li key={i}>{l.label}: {KIND[l.kind] ?? l.kind}, {rupees(l.amountPaise)}. “{l.note}”</li>)}</ul>
            <div>Customer: {claim.customerNote ? `“${claim.customerNote}”` : 'no message'}</div>
            <Text type="secondary">{r.working ? 'Shown working at delivery.' : 'Not recorded as working at delivery.'}{r.deliveryNote && ` Vendor's note at delivery: “${r.deliveryNote}”`}</Text>
          </div>
          <Image.PreviewGroup>
            {r.items.map(i => (
              <div key={i.key} style={{ borderTop: '1px solid #f0f0f0', paddingTop: 12 }}>
                <Text strong>{i.label}{i.qty > 1 && ` × ${i.qty}`}</Text>
                <div style={{ display: 'flex', flexWrap: 'wrap', gap: 16, marginTop: 8 }}>{photos(i.key, 'DELIVERY')}{photos(i.key, 'RETURN')}</div>
              </div>
            ))}
          </Image.PreviewGroup>
          {r.canDecide && (
            <div style={{ background: '#f9fafb', padding: 12, borderRadius: 8 }}>
              <Space direction="vertical" style={{ width: '100%' }}>
                <Space wrap>
                  <Text strong>The vendor gets</Text>
                  <InputNumber aria-label="Amount for the vendor" prefix="₹" min={0} max={claim.amountPaise / 100} precision={2} controls={false} value={keep} onChange={setKeep} style={{ width: 140 }} />
                  <Button size="small" onClick={() => setKeep(0)}>Nothing</Button>
                  <Button size="small" onClick={() => setKeep(claim.amountPaise / 100)}>All of it</Button>
                  {keep !== null && <Text>Customer gets back {rupees(r.depositPaise - keepPaise)}</Text>}
                </Space>
                <Input.TextArea aria-label="Reason" rows={2} maxLength={500} value={note} onChange={e => setNote(e.target.value)} placeholder="Why (the customer and the vendor both see this)" />
                <Popconfirm title={`Vendor gets ${rupees(keepPaise)}, customer gets ${rupees(r.depositPaise - keepPaise)}?`} description="The refund is sent at once." onConfirm={decide} disabled={!valid}>
                  <Button type="primary" disabled={!valid} loading={saving}>Decide</Button>
                </Popconfirm>
              </Space>
            </div>
          )}
          {claim.status === 'DECIDED' && <Alert type="info" message={`Decided: the vendor got ${rupees(claim.decidedPaise)}. “${claim.decidedNote}”`} />}
        </Space>
      )}
    </Modal>
  );
}
