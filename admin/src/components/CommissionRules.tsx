import { useEffect, useState } from 'react';
import { Alert, Button, Card, DatePicker, Form, Input, InputNumber, Modal, Popconfirm, Radio, Select, Space, Table, Tag, Typography, message } from 'antd';
import dayjs, { Dayjs } from 'dayjs';
import { adminApi } from '../lib/api';

const { Text } = Typography;

type Rule = {
  id: string; vendorId?: string; vendorName?: string; serviceType?: string; pct: number;
  startsOn: string; endsOn?: string; note?: string; state: 'ACTIVE' | 'PLANNED' | 'OVER';
};
type Service = { key: string; label: string; emoji: string };

/** The vendor directory names some services differently, and has no photographers or DJs. */
const VENDOR_TYPE: Record<string, string | null> = { PANDIT: 'PANDIT_PUJA', DECORATOR: 'EVENT_DECOR', SINGER: 'LIVE_MUSIC', PHOTOGRAPHER: null, DJ: null };

const STATE: Record<Rule['state'], { label: string; color: string }> = {
  ACTIVE: { label: 'On now', color: 'green' },
  PLANNED: { label: 'Planned', color: 'blue' },
  OVER: { label: 'Over', color: 'default' },
};
const day = (d: string) => dayjs(d).format('D MMM YYYY');
const problem = (e: any, fallback: string) => e?.response?.data?.detail || e?.response?.data?.message || fallback;

/** A commission rate for one vendor, or a flat rate for everyone between two dates. */
export default function CommissionRules({ services }: { services: Service[] }) {
  const token = localStorage.getItem('admin_token') ?? '';
  const [rules, setRules] = useState<Rule[]>([]);
  const [failed, setFailed] = useState(false);
  const [loading, setLoading] = useState(true);
  const [showOver, setShowOver] = useState(false);
  const [open, setOpen] = useState(false);
  const [saving, setSaving] = useState(false);
  const [vendors, setVendors] = useState<{ id: string; businessName: string; phone?: string }[]>([]);
  const [vendorsLoading, setVendorsLoading] = useState(false);
  const [form] = Form.useForm();
  const kind = Form.useWatch('kind', form);
  const service = Form.useWatch('serviceType', form);

  const name = (key?: string) => services.find(s => s.key === key)?.label ?? key ?? '';

  async function load() {
    setLoading(true);
    try {
      setRules(await adminApi.listCommissionRules(token));
      setFailed(false);
    } catch {
      setFailed(true);
    } finally {
      setLoading(false);
    }
  }
  useEffect(() => { load(); /* eslint-disable-next-line */ }, []);

  useEffect(() => {
    if (!open || kind !== 'vendor' || !service || service === 'ALL') { setVendors([]); return; }
    let current = true;
    setVendorsLoading(true);
    adminApi.listVendors(token, VENDOR_TYPE[service] ?? service, true)
      .then((v: any) => { if (current) setVendors(v || []); })
      .catch(() => { if (current) message.error('Could not load the vendors'); })
      .finally(() => { if (current) setVendorsLoading(false); });
    return () => { current = false; };
  }, [open, kind, service]);

  function start(which: 'vendor' | 'flat') {
    form.resetFields();
    form.setFieldsValue({ kind: which, serviceType: which === 'flat' ? 'ALL' : undefined, from: dayjs() });
    setOpen(true);
  }

  async function save() {
    let v: any;
    try { v = await form.validateFields(); } catch { return; }
    setSaving(true);
    try {
      const flat = v.kind === 'flat';
      setRules(await adminApi.addCommissionRule({
        vendorId: flat ? undefined : v.vendorId,
        serviceType: flat && v.serviceType !== 'ALL' ? v.serviceType : undefined,
        pct: v.pct,
        startsOn: (v.from as Dayjs).format('YYYY-MM-DD'),
        endsOn: v.to ? (v.to as Dayjs).format('YYYY-MM-DD') : undefined,
        note: v.note || undefined,
      }, token));
      message.success('Saved');
      setOpen(false);
    } catch (e: any) {
      message.error(problem(e, 'Could not save'));
    } finally {
      setSaving(false);
    }
  }

  async function end(id: string) {
    try {
      setRules(await adminApi.endCommissionRule(id, token));
      message.success('Ended');
    } catch (e: any) {
      message.error(problem(e, 'Could not end this rate'));
      load();
    }
  }

  const over = rules.filter(r => r.state === 'OVER').length;

  return (
    <Card size="small" style={{ marginBottom: 20 }} title="Special rates"
      extra={<Space wrap>
        <Button onClick={() => start('vendor')}>Rate for one vendor</Button>
        <Button type="primary" onClick={() => start('flat')}>Flat rate for a period</Button>
      </Space>}>
      <Text type="secondary" style={{ fontSize: 12 }}>
        Counts for new bookings only. Order: the vendor&apos;s own rate, then a flat rate, then the normal rates.
        The customer&apos;s price stays the same.
      </Text>
      {failed && <Alert type="error" showIcon style={{ marginTop: 12 }} message="Could not load the special rates"
        action={<Button size="small" onClick={load}>Try again</Button>} />}
      {!failed && (
        <Table<Rule> rowKey="id" size="small" style={{ marginTop: 12 }} loading={loading} pagination={false} scroll={{ x: 640 }}
          dataSource={rules.filter(r => showOver || r.state !== 'OVER')}
          locale={{ emptyText: 'No special rates now: everyone pays the normal commission' }}
          columns={[
            { title: 'For', render: (_, r) => r.vendorId
              ? <><div style={{ fontWeight: 600 }}>{r.vendorName ?? 'Deleted vendor'}</div><Text type="secondary" style={{ fontSize: 12 }}>{name(r.serviceType)}</Text></>
              : <span style={{ fontWeight: 600 }}>{r.serviceType ? `All ${name(r.serviceType)} vendors` : 'All services, all vendors'}</span> },
            { title: 'Commission', width: 110, render: (_, r) => <strong>{Number(r.pct)}%</strong> },
            { title: 'Days', render: (_, r) => r.endsOn ? `${day(r.startsOn)} – ${day(r.endsOn)}` : `From ${day(r.startsOn)}, until ended` },
            { title: 'Status', width: 90, render: (_, r) => <Tag color={STATE[r.state].color}>{STATE[r.state].label}</Tag> },
            { title: 'Note', dataIndex: 'note', render: (n?: string) => n ?? '—' },
            { title: '', width: 70, render: (_, r) => r.state !== 'OVER' && (
              <Popconfirm title="End this rate now?" description="Bookings already made keep it." okText="End it" onConfirm={() => end(r.id)}>
                <Button size="small" danger>End</Button>
              </Popconfirm>) },
          ]} />
      )}
      {over > 0 && <Button type="link" size="small" onClick={() => setShowOver(!showOver)}>{showOver ? 'Hide' : 'Show'} {over} old</Button>}

      <Modal title="Special commission rate" open={open} onCancel={() => setOpen(false)} onOk={save} confirmLoading={saving} okText="Save">
        <Form form={form} layout="vertical">
          <Form.Item name="kind">
            <Radio.Group optionType="button" options={[{ label: 'One vendor', value: 'vendor' }, { label: 'Flat rate for everyone', value: 'flat' }]}
              onChange={e => form.setFieldsValue({ vendorId: undefined, serviceType: e.target.value === 'flat' ? 'ALL' : undefined })} />
          </Form.Item>
          <Form.Item name="serviceType" label="Service" rules={[{ required: true, message: 'Choose a service' }]}>
            <Select placeholder="Choose" onChange={() => form.setFieldsValue({ vendorId: undefined })}
              options={[...(kind === 'flat' ? [{ value: 'ALL', label: 'All services' }] : []), ...services.filter(s => kind === 'flat' || VENDOR_TYPE[s.key] !== null).map(s => ({ value: s.key, label: s.label }))]} />
          </Form.Item>
          {kind === 'vendor' && (
            <Form.Item name="vendorId" label="Vendor" rules={[{ required: true, message: 'Choose a vendor' }]}>
              <Select showSearch optionFilterProp="label" loading={vendorsLoading} disabled={!service}
                placeholder={service ? 'Search by name or phone' : 'Choose the service first'}
                options={vendors.map(v => ({ value: v.id, label: `${v.businessName}${v.phone ? ` · ${v.phone}` : ''}` }))} />
            </Form.Item>
          )}
          <Form.Item name="pct" label="Commission" rules={[{ required: true, message: 'Enter a percentage' }]}>
            <InputNumber min={0} max={50} step={0.5} precision={2} addonAfter="%" style={{ width: '100%' }} />
          </Form.Item>
          <Space size={12} align="start" wrap>
            <Form.Item name="from" label="First day" rules={[{ required: true, message: 'Choose a day' }]}>
              <DatePicker format="D MMM YYYY" disabledDate={d => d.isBefore(dayjs(), 'day')} />
            </Form.Item>
            <Form.Item name="to" label={kind === 'flat' ? 'Last day' : 'Last day (empty = until you end it)'} dependencies={['from']}
              rules={[{ required: kind === 'flat', message: 'Choose a day' }, ({ getFieldValue }) => ({
                validator: (_, d) => d && getFieldValue('from') && d.isBefore(getFieldValue('from'), 'day')
                  ? Promise.reject(new Error('Before the first day')) : Promise.resolve() })]}>
              <DatePicker format="D MMM YYYY" disabledDate={d => d.isBefore(dayjs(), 'day')} />
            </Form.Item>
          </Space>
          <Form.Item name="note" label="Note (optional)"><Input maxLength={300} placeholder="Why this rate" /></Form.Item>
          {kind === 'flat' && <Text type="secondary" style={{ fontSize: 12 }}>
            Everyone pays exactly this, also vendors whose normal rate is lower. Vendors with their own rate keep it.
          </Text>}
        </Form>
      </Modal>
    </Card>
  );
}
