import { useCallback, useEffect, useState } from 'react';
import { Alert, Button, DatePicker, Form, Input, InputNumber, message, Modal, Popconfirm, Space, Switch, Table, Tag, Typography } from 'antd';
import { EditOutlined, ReloadOutlined } from '@ant-design/icons';
import dayjs, { type Dayjs } from 'dayjs';
import { adminApi } from '../lib/api';

const { Title, Text, Paragraph } = Typography;

type Entry = {
  id: string; vendor?: string; vendorPhone?: string; kind: 'FIRST_BOOKING' | 'REVERSAL'; amountPaise: number;
  status: 'PENDING' | 'HELD' | 'AVAILABLE' | 'PAID' | 'REJECTED'; bookingRef?: string; bookingTotalPaise?: number;
  availableAt: string; holdReason?: string; note?: string; payoutRef?: string; paidAt?: string;
};
type Rule = {
  active: boolean; validFrom?: string; validUntil?: string; amountPaise: number; minBookingPaise: number; bigAmountPaise?: number; bigMinBookingPaise?: number;
  holdDays: number; monthlyBudgetPaise: number;
};
type View = { rule: Rule; monthSpentPaise: number; entries: Entry[] };

const STATUS: Record<Entry['status'], { label: string; color: string }> = {
  HELD: { label: 'Needs your check', color: 'red' }, PENDING: { label: 'Waiting', color: 'gold' },
  AVAILABLE: { label: 'Pay with next payout', color: 'blue' }, PAID: { label: 'Paid', color: 'green' },
  REJECTED: { label: 'Refused', color: 'default' },
};
const rs = (p: number) => `${p < 0 ? '−' : ''}₹${Math.abs(p / 100).toLocaleString('en-IN')}`;
const day = (d: string) => new Date(d).toLocaleDateString('en-IN', { day: 'numeric', month: 'short', year: 'numeric' });
type Settings = {
  validFrom: Dayjs | null; validUntil: Dayjs | null; amount: number; min: number; bigAmount: number; bigMin: number; limit: number;
};
/** The dates and what they mean today, e.g. "1 Jan 2027 to 31 Jan 2027 (ended)". */
const period = (r: Rule) => {
  if (!r.validFrom && !r.validUntil) return 'no end date';
  const today = new Date().toLocaleDateString('en-CA', { timeZone: 'Asia/Kolkata' });
  const when = r.validUntil && r.validUntil < today ? ' (ended)' : r.validFrom && r.validFrom > today ? ' (not started yet)' : '';
  return `${r.validFrom ? day(r.validFrom) : 'now'} to ${r.validUntil ? day(r.validUntil) : 'no end date'}${when}`;
};
const errMsg = (e: any, fallback: string) => e?.response?.data?.detail || fallback;

/** First-booking rewards: switch the offer on or off, check held ones, see what is owed and paid. */
export default function VendorRewardsPage() {
  const token = localStorage.getItem('admin_token') ?? '';
  const [view, setView] = useState<View | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [editing, setEditing] = useState(false);
  const [form] = Form.useForm<Settings>();
  const [refusing, setRefusing] = useState<Entry | null>(null);
  const [reason, setReason] = useState('');

  const load = useCallback(() => {
    setLoading(true);
    adminApi.listVendorRewards(token)
      .then((v: View) => { setView(v); setError(''); })
      .catch((e: any) => setError(errMsg(e, 'Could not load vendor rewards'))).finally(() => setLoading(false));
  }, [token]);
  useEffect(() => { load(); }, [load]);

  const act = async (work: Promise<unknown>, done: string) => {
    try { await work; message.success(done); load(); return true; }
    catch (e) { message.error(errMsg(e, 'Could not save')); return false; }
  };

  const rule = view?.rule;
  const openEdit = () => {
    if (!rule) return;
    form.setFieldsValue({
      validFrom: rule.validFrom ? dayjs(rule.validFrom) : null, validUntil: rule.validUntil ? dayjs(rule.validUntil) : null,
      amount: rule.amountPaise / 100, min: rule.minBookingPaise / 100, bigAmount: (rule.bigAmountPaise ?? 0) / 100,
      bigMin: (rule.bigMinBookingPaise ?? 0) / 100, limit: rule.monthlyBudgetPaise / 100,
    });
    setEditing(true);
  };
  const saveEdit = async () => {
    const v = await form.validateFields().catch(() => null);
    if (!v) return;
    const paise = (n: number) => Math.round(n * 100);
    if (await act(adminApi.saveVendorRewardRule({
      validFrom: v.validFrom?.format('YYYY-MM-DD') ?? null, validUntil: v.validUntil?.format('YYYY-MM-DD') ?? null,
      amountPaise: paise(v.amount), minBookingPaise: paise(v.min), bigAmountPaise: paise(v.bigAmount),
      bigMinBookingPaise: paise(v.bigMin), monthlyBudgetPaise: paise(v.limit),
    }, token), 'Offer saved')) setEditing(false);
  };
  return (
    <div>
      <Space wrap style={{ marginBottom: 16, justifyContent: 'space-between', width: '100%' }}>
        <div>
          <Title level={3} style={{ margin: 0 }}>Vendor rewards</Title>
          {rule && <Text type="secondary">
            {rs(rule.amountPaise)} for a vendor's first booking of {rs(rule.minBookingPaise)} or more
            {rule.bigAmountPaise && rule.bigMinBookingPaise ? `, or ${rs(rule.bigAmountPaise)} for a tent house booking of ${rs(rule.bigMinBookingPaise)} or more` : ''}.
            Added {rule.holdDays} days after the job.
          </Text>}
        </div>
        <Button icon={<ReloadOutlined />} onClick={load} loading={loading}>Refresh</Button>
      </Space>
      {error && <Alert type="error" showIcon message={error} style={{ marginBottom: 12 }} />}
      {rule && (
        <Space wrap size="large" style={{ marginBottom: 16 }}>
          <Space>
            <Text strong>Offer</Text>
            <Popconfirm title={rule.active ? 'Switch the offer off?' : 'Switch the offer on?'}
              description={rule.active ? 'Rewards already earned are still paid.' : 'Vendors see it on its dates. Only jobs finished from now on count.'}
              onConfirm={() => act(adminApi.setVendorRewardActive(!rule.active, token), rule.active ? 'Offer is off' : 'Offer is on')}>
              <Switch checked={rule.active} checkedChildren="On" unCheckedChildren="Off" />
            </Popconfirm>
          </Space>
          <Text>Runs: <Text strong>{period(rule)}</Text></Text>
          <Text>Given this month: <Text strong>{rs(view.monthSpentPaise)}</Text> of {rs(rule.monthlyBudgetPaise)}</Text>
          <Button icon={<EditOutlined />} onClick={openEdit}>Change dates and amounts</Button>
        </Space>
      )}
      <Table<Entry> rowKey="id" size="middle" loading={loading} scroll={{ x: 900 }} dataSource={view?.entries ?? []}
        locale={{ emptyText: 'No rewards yet' }} columns={[
          { title: 'Vendor', render: (_, r) => <><Text strong>{r.vendor ?? 'Unknown'}</Text><br /><Text type="secondary">{r.vendorPhone}</Text></> },
          { title: 'Booking', render: (_, r) => <>{r.bookingRef}<br /><Text type="secondary">{r.bookingTotalPaise != null && rs(r.bookingTotalPaise)}</Text></> },
          { title: 'Reward', render: (_, r) => <Text strong>{rs(r.amountPaise)}</Text> },
          { title: 'Status', width: 300, render: (_, r) => (
            <>
              <Tag color={STATUS[r.status].color}>{r.kind === 'REVERSAL' && r.status === 'AVAILABLE' ? 'Take from next payout' : STATUS[r.status].label}</Tag>
              {r.status === 'PENDING' && <div>Until {day(r.availableAt)}</div>}
              {r.status === 'HELD' && <div>{r.holdReason}</div>}
              {r.status === 'PAID' && <div>{r.paidAt && day(r.paidAt)} · {r.payoutRef}</div>}
              {r.note && <div>{r.note}</div>}
            </>
          ) },
          { title: '', render: (_, r) => (
            <Space>
              {r.status === 'HELD' && <Button type="primary" size="small" onClick={() => act(adminApi.approveVendorReward(r.id, token), 'Approved')}>Approve</Button>}
              {r.kind === 'FIRST_BOOKING' && r.status !== 'REJECTED' && (
                <Button danger size="small" onClick={() => { setReason(''); setRefusing(r); }}>{r.status === 'PAID' ? 'Take back' : 'Refuse'}</Button>
              )}
            </Space>
          ) },
        ]} />
      <Modal title="Change the offer" open={editing} okText="Save" onOk={saveEdit} onCancel={() => setEditing(false)}>
        <Form form={form} layout="vertical">
          <Space wrap>
            <Form.Item name="validFrom" label="First day" extra="Empty: starts when switched on"><DatePicker format="D MMM YYYY" /></Form.Item>
            <Form.Item name="validUntil" label="Last day" extra="Empty: no end"><DatePicker format="D MMM YYYY" /></Form.Item>
          </Space>
          <Paragraph type="secondary">The job must be finished on or between these days. Rewards already earned don't change.</Paragraph>
          <Space wrap>
            {([['amount', 'Reward'], ['min', 'Smallest booking'], ['bigAmount', 'Tent house reward'], ['bigMin', 'Smallest tent booking'], ['limit', 'Monthly limit']] as const)
              .map(([name, label]) => (
                <Form.Item key={name} name={name} label={label} rules={[{ required: true, message: 'Enter an amount' }]}>
                  <InputNumber min={0} prefix="₹" style={{ width: 150 }} />
                </Form.Item>
              ))}
          </Space>
        </Form>
      </Modal>
      <Modal title={refusing?.status === 'PAID' ? 'Take this reward back?' : 'Refuse this reward?'} open={!!refusing}
        okText={refusing?.status === 'PAID' ? 'Take back' : 'Refuse'} okButtonProps={{ danger: true, disabled: !reason.trim() }}
        onCancel={() => setRefusing(null)}
        onOk={async () => { if (refusing && await act(adminApi.rejectVendorReward(refusing.id, reason, token), 'Saved')) setRefusing(null); }}>
        {refusing?.status === 'PAID' && <p>It will be taken from the vendor's next payout.</p>}
        <Input.TextArea rows={2} maxLength={300} value={reason} onChange={e => setReason(e.target.value)} placeholder="Reason (the vendor sees this)" />
      </Modal>
    </div>
  );
}
