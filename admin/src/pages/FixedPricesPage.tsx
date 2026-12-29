import { useEffect, useState } from 'react';
import dayjs, { type Dayjs } from 'dayjs';
import { Button, DatePicker, Input, InputNumber, Modal, Popconfirm, Space, Table, Tabs, Tag, Typography, message } from 'antd';
import { EditOutlined } from '@ant-design/icons';
import type { ColumnsType } from 'antd/es/table';
import { adminApi, type FixedPriceRow } from '../lib/api';

const { Title, Paragraph, Text } = Typography;

const COMMISSION = 'COMMISSION';
const DATES = 'MUHURAT_DATE';
/** Shown and typed as a percentage */
const isPct = (kind: string) => [COMMISSION, 'WEEKEND_PCT', 'MUHURAT_PCT'].includes(kind);

/** kind → tab, what the amount is per, and which commission applies */
const KINDS: { key: string; label: string; per: string; commission?: string }[] = [
  { key: 'PUJA',             label: 'Puja',               per: 'per puja', commission: 'PANDIT_PUJA' },
  { key: 'CAKE_WEIGHT',      label: 'Cake weights',       per: 'per cake', commission: 'DESIGNER_CAKE' },
  { key: 'CAKE_DESIGN',      label: 'Cake designs',       per: 'extra for the design', commission: 'DESIGNER_CAKE' },
  { key: 'DECOR',            label: 'Decoration',         per: 'per decoration', commission: 'EVENT_DECOR' },
  { key: 'GENRE',            label: 'Live music',         per: 'per performance', commission: 'LIVE_MUSIC' },
  { key: 'STAFF',            label: 'Event staff',        per: 'per person, first 4 hours', commission: 'STAFF_HIRE' },
  { key: 'STAFF_EXTRA_HOUR', label: 'Staff extra hours',  per: 'per person per hour', commission: 'STAFF_HIRE' },
  { key: 'APPLIANCE',        label: 'Appliances',         per: 'per piece per day', commission: 'APPLIANCE_RENTAL' },
  { key: 'APPLIANCE_DEPOSIT', label: 'Appliance deposits', per: 'refundable, per piece' },
  { key: 'FEE',              label: 'Extra charges',      per: 'per booking' },
  { key: 'WEEKEND_PCT',      label: 'Weekend extra',      per: 'extra on Saturday and Sunday' },
  { key: 'MUHURAT_PCT',      label: 'Muhurat extra',      per: 'extra on muhurat dates' },
  { key: DATES,              label: 'Muhurat dates',      per: '' },
  { key: COMMISSION,         label: 'Our commission',     per: 'of the booking total' },
];

const GST = 0.18;
const rupees = (paise: number) => '₹' + (paise / 100).toLocaleString('en-IN', { maximumFractionDigits: 2 });
const show = (kind: string, amount: number) => (isPct(kind) ? `${amount / 100}%` : rupees(amount));

export default function FixedPricesPage() {
  const token = localStorage.getItem('admin_token') ?? '';
  const [rows, setRows] = useState<FixedPriceRow[]>([]);
  const [loading, setLoading] = useState(true);
  const [kind, setKind] = useState('PUJA');
  const [search, setSearch] = useState('');
  const [editing, setEditing] = useState<FixedPriceRow | null>(null);
  const [value, setValue] = useState<number | null>(null);
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    adminApi.listFixedPrices(token)
      .then(setRows)
      .catch(err => message.error(err?.response?.data?.detail || 'Could not load the prices'))
      .finally(() => setLoading(false));
  }, [token]);

  const replace = (row: FixedPriceRow) =>
    setRows(all => all.map(r => (r.kind === row.kind && r.key === row.key ? row : r)));

  async function save() {
    if (!editing || value == null) return;
    setSaving(true);
    try {
      const row = await adminApi.setFixedPrice(editing.kind, editing.key, Math.round(value * 100), token);
      replace(row);
      setEditing(null);
      message.success(`${row.label}: ${show(row.kind, row.current)} for new bookings`);
    } catch (err: any) {
      message.error(err?.response?.data?.detail || 'Could not save');
    } finally {
      setSaving(false);
    }
  }

  async function reset(r: FixedPriceRow) {
    try {
      replace(await adminApi.resetFixedPrice(r.kind, r.key, token));
      message.success(`${r.label} is back to the standard ${isPct(r.kind) ? 'rate' : 'price'}`);
    } catch (err: any) {
      message.error(err?.response?.data?.detail || 'Could not reset');
    }
  }

  async function addDate(d: Dayjs | null) {
    if (!d) return;
    const key = d.format('YYYY-MM-DD');
    setSaving(true);
    try {
      const row = await adminApi.setFixedPrice(DATES, key, 1, token);
      setRows(all => [...all.filter(r => !(r.kind === DATES && r.key === key)), row]);
      message.success(`${d.format('D MMMM YYYY')} added`);
    } catch (err: any) {
      message.error(err?.response?.data?.detail || 'Could not add the date');
    } finally {
      setSaving(false);
    }
  }

  async function removeDate(key: string) {
    try {
      await adminApi.resetFixedPrice(DATES, key, token);
      setRows(all => all.filter(r => !(r.kind === DATES && r.key === key)));
    } catch (err: any) {
      message.error(err?.response?.data?.detail || 'Could not remove the date');
    }
  }

  const dates = rows.filter(r => r.kind === DATES).map(r => r.key).sort();
  const tab = KINDS.find(k => k.key === kind)!;
  const isCommission = kind === COMMISSION;
  const q = search.trim().toLowerCase();
  const shown = rows.filter(r => (q ? r.kind !== DATES && r.label.toLowerCase().includes(q) : r.kind === kind));

  const columns: ColumnsType<FixedPriceRow> = [
    {
      title: 'Item', dataIndex: 'label', key: 'label',
      render: (label: string, r) => (
        <Space>{label}{q && <Tag>{KINDS.find(k => k.key === r.kind)?.label ?? r.kind}</Tag>}</Space>
      ),
    },
    {
      title: q ? 'Now' : `Now (${tab.per})`, key: 'current',
      render: (_, r) => (
        <Space><strong>{show(r.kind, r.current)}</strong>{r.changed && <Tag color="blue">changed</Tag>}</Space>
      ),
    },
    { title: 'Standard', key: 'standard', render: (_, r) => <Text type="secondary">{show(r.kind, r.standard)}</Text> },
    {
      title: '', key: 'actions', align: 'right',
      render: (_, r) => (
        <Space>
          {r.changed && (
            <Popconfirm title={`Go back to ${show(r.kind, r.standard)}?`} onConfirm={() => reset(r)} okText="Yes">
              <Button type="link" size="small">Back to standard</Button>
            </Popconfirm>
          )}
          <Button size="small" icon={<EditOutlined />} onClick={() => { setEditing(r); setValue(r.current / 100); }}>Change</Button>
        </Space>
      ),
    },
  ];

  // A change of more than half is probably a typing mistake
  const big = editing && value != null && (editing.kind.endsWith('_PCT') ? value > 50 : editing.current > 0
    && (value * 100 > editing.current * 1.5 || value * 100 < editing.current * 0.5));
  const rate = editing && rows.find(r => r.kind === COMMISSION
    && r.key === KINDS.find(k => k.key === editing.kind)?.commission)?.current;

  return (
    <div>
      <Title level={3}>Fixed Prices</Title>
      <Paragraph type="secondary">
        Prices on the puja, cake, decoration, live music, staff and appliance pages, before 18% GST, weekend and muhurat extras, and our commission.
        A change counts for new bookings right away; bookings already made keep their price and commission.
        Vendors with their own page set their own prices.
      </Paragraph>
      <Input.Search allowClear placeholder="Find an item" value={search} onChange={e => setSearch(e.target.value)} style={{ maxWidth: 320, marginBottom: 8 }} />
      {!q && <Tabs activeKey={kind} onChange={setKind} items={KINDS.map(k => ({ key: k.key, label: k.label }))} />}
      {!q && isCommission && (
        <Paragraph type="secondary">The vendor gets the rest of the booking total, unless you enter another payout when you assign them.</Paragraph>
      )}
      {!q && (kind === 'WEEKEND_PCT' || kind === 'MUHURAT_PCT') && (
        <Paragraph type="secondary">
          Added to the price when the customer's date is {kind === 'WEEKEND_PCT' ? 'a Saturday or Sunday' : 'on the Muhurat dates list'}, before GST.
          The customer sees it as its own line before paying. When a date is both, only the higher one counts. 0% = off.
        </Paragraph>
      )}
      {!q && kind === 'MUHURAT_PCT' && dates.length === 0 && !loading && (
        <Paragraph type="warning">No muhurat dates yet, so this extra is never added. Add them under Muhurat dates.</Paragraph>
      )}
      {!q && kind === DATES && (
        <>
          <Paragraph type="secondary">
            One list for all services: the Muhurat extra counts on these days. Past dates leave the list by themselves.
          </Paragraph>
          <DatePicker value={null} onChange={addDate} disabled={saving} format="D MMM YYYY" placeholder="Add a date"
            disabledDate={d => d.isBefore(dayjs(), 'day') || d.isAfter(dayjs().add(2, 'year'), 'day') || dates.includes(d.format('YYYY-MM-DD'))}
            style={{ width: 200, marginBottom: 16 }} />
          <div>
            {dates.map(d => (
              <Popconfirm key={d} title={`Remove ${dayjs(d).format('D MMMM YYYY')}?`} okText="Remove" onConfirm={() => removeDate(d)}>
                <Tag closable onClose={e => e.preventDefault()} style={{ padding: '4px 10px', marginBottom: 8, cursor: 'pointer' }}>
                  {dayjs(d).format('ddd D MMM YYYY')}
                </Tag>
              </Popconfirm>
            ))}
            {!dates.length && !loading && <Text type="secondary">No dates yet.</Text>}
          </div>
        </>
      )}
      {(q || kind !== DATES) && <Table rowKey={r => `${r.kind}/${r.key}`} loading={loading} dataSource={shown} columns={columns} size="middle" pagination={false} />}

      <Modal title={editing?.label} open={!!editing} onCancel={() => setEditing(null)} onOk={save}
        confirmLoading={saving} okText="Save" okButtonProps={{ disabled: value == null, danger: !!big }}>
        {editing && (
          <>
            <InputNumber autoFocus value={value} onChange={setValue} min={0} style={{ width: '100%' }}
              max={editing.kind === COMMISSION ? 50 : isPct(editing.kind) ? 100 : 1000000} precision={editing.kind === COMMISSION ? 2 : 0}
              addonBefore={isPct(editing.kind) ? undefined : '₹'} addonAfter={isPct(editing.kind) ? '%' : undefined} />
            <Paragraph type="secondary" style={{ marginTop: 12, marginBottom: 0 }}>
              Now {show(editing.kind, editing.current)}, standard {show(editing.kind, editing.standard)}.
              {!isPct(editing.kind) && value != null && (
                <> With GST the customer pays {rupees(Math.round(value * 100 * (1 + GST)))}
                  {rate != null && <>, of which the vendor gets {rupees(Math.round(value * 100 * (1 + GST) * (1 - rate / 10000)))}</>}.</>
              )}
            </Paragraph>
            {big && <Text type="danger">This is a big change. Please check the amount.</Text>}
          </>
        )}
      </Modal>
    </div>
  );
}
