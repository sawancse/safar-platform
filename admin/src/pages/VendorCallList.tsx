import { useCallback, useEffect, useRef, useState } from 'react';
import {
  Alert, Button, Card, Collapse, DatePicker, Empty, Input, message, Modal, Popconfirm, Progress, Select, Space, Spin, Table, Tag, Typography,
} from 'antd';
import { PhoneOutlined, ReloadOutlined, WhatsAppOutlined } from '@ant-design/icons';
import dayjs, { type Dayjs } from 'dayjs';
import { adminApi } from '../lib/api';

const { Text, Title } = Typography;

type Lead = {
  id: string; phone: string; businessName?: string; serviceType: string; city?: string; locality?: string; notes?: string;
  statusNote?: string; lastOutcome?: string; lastContactedAt?: string; unansweredCount: number; followUpOn?: string;
};
type Item = { lead: Lead; stage: string; why: 'FOLLOW_UP' | 'OPENED' | 'NEW'; openedAt?: string };
type Stats = { serviceType: string; leads: number; contacted: number; interested: number; notInterested: number; unanswered: number; joined: number };
type CallList = {
  followUps: Item[]; fresh: Item[]; newToday: number; dailyNew: number; newLeft: number; today: Record<string, number>; stats: Stats[];
  cities?: string[];
};

const OUTCOME: Record<string, string> = {
  MESSAGED: 'messaged', INTERESTED: 'interested', CALL_BACK: 'asked to call back', NO_ANSWER: 'no answer',
  NOT_INTERESTED: 'said no', WRONG_NUMBER: 'wrong number',
};
const day = (d?: string) => d ? dayjs(d).format('D MMM') : '';

/** The day's calls: who to contact, buttons to do it, and what they said. Made for a phone as well as a computer. */
export default function VendorCallList({ token, types, openWhatsApp, errMsg }: {
  token: string;
  types: { value: string; label: string }[];
  openWhatsApp: <T extends { whatsAppUrl: string }>(make: () => Promise<T>) => Promise<T>;
  errMsg: (e: any, fallback: string) => string;
}) {
  const [data, setData] = useState<CallList | null>(null);
  const [type, setType] = useState<string | undefined>();
  const [city, setCity] = useState<string | undefined>();
  const [error, setError] = useState('');
  const [busy, setBusy] = useState<string | null>(null);
  const [asked, setAsked] = useState<string | null>(null);      // WhatsApp was opened for this lead: was it sent?
  const [plan, setPlan] = useState<{ item: Item; outcome: 'INTERESTED' | 'CALL_BACK' } | null>(null);
  const [note, setNote] = useState('');
  const [when, setWhen] = useState<Dayjs>(dayjs());
  const latest = useRef(0);

  const load = useCallback(async () => {
    const mine = ++latest.current;      // a slow answer for old filters must not replace a newer one
    try {
      const d = await adminApi.getVendorCallList(token, type, city);
      if (mine === latest.current) { setData(d); setError(''); }
    } catch (e) {
      if (mine === latest.current) setError(errMsg(e, 'Could not load the call list'));
    }
  }, [token, type, city, errMsg]);
  useEffect(() => { load(); }, [load]);

  const label = (t: string) => types.find(x => x.value === t)?.label ?? t;
  const nameOf = (l: Lead) => l.businessName || l.phone;

  const save = async (item: Item, outcome: string, extra: { note?: string; followUpOn?: string } = {}) => {
    setBusy(item.lead.id);
    try {
      await adminApi.recordVendorLeadContact(item.lead.id, { outcome, ...extra }, token);
      message.success(`${nameOf(item.lead)}: ${OUTCOME[outcome]}`);
      setAsked(null); setPlan(null);
      await load();
    } catch (e) {
      message.error(errMsg(e, 'Could not save the result'));
    } finally {
      setBusy(null);
    }
  };

  const whatsApp = async (item: Item) => {
    setBusy(item.lead.id);
    try {
      await openWhatsApp<{ whatsAppUrl: string }>(() => adminApi.getVendorLeadWhatsAppLink(item.lead.id, token));
      setAsked(item.lead.id);
    } catch (e) {
      message.error(errMsg(e, 'Could not open WhatsApp'));
    } finally {
      setBusy(null);
    }
  };

  const startPlan = (item: Item, outcome: 'INTERESTED' | 'CALL_BACK') => {
    setNote(''); setWhen(dayjs().add(outcome === 'INTERESTED' ? 2 : 1, 'day')); setPlan({ item, outcome });
  };

  const card = (item: Item) => {
    const l = item.lead;
    const off = busy !== null;
    return (
      <Card key={l.id} size="small" style={{ marginBottom: 10 }}>
        <div style={{ display: 'flex', flexWrap: 'wrap', gap: 6, alignItems: 'center' }}>
          <Text strong style={{ fontSize: 16 }}>{l.businessName || 'No name'}</Text>
          {item.openedAt && <Tag color="orange">Opened our link</Tag>}
          {l.lastOutcome === 'INTERESTED' && <Tag color="green">Interested</Tag>}
        </div>
        <Text type="secondary">
          {[label(l.serviceType), l.locality, l.city].filter(Boolean).join(' · ')}{' · '}
          <a target="_blank" rel="noreferrer"
             href={`https://www.google.com/maps/search/?api=1&query=${encodeURIComponent([l.businessName, l.city].filter(Boolean).join(' '))}`}>
            See on Google
          </a>
        </Text>
        {l.notes && <div><Text type="secondary">{l.notes}</Text></div>}
        {l.lastContactedAt && (
          <div>
            <Text>Last time, {day(l.lastContactedAt)}: {OUTCOME[l.lastOutcome ?? ''] ?? 'contacted'}
              {l.unansweredCount > 1 ? ` (${l.unansweredCount} tries without an answer)` : ''}
              {l.statusNote ? `. “${l.statusNote}”` : ''}</Text>
          </div>
        )}
        <Space wrap style={{ marginTop: 10 }}>
          <Button type="primary" icon={<PhoneOutlined />} href={`tel:${l.phone}`}>{l.phone}</Button>
          <Button icon={<WhatsAppOutlined />} loading={busy === l.id} disabled={off} onClick={() => whatsApp(item)}>WhatsApp invite</Button>
        </Space>
        {asked === l.id && (
          <Alert type="info" style={{ marginTop: 10 }} message={
            <Space wrap>
              <Text>Did you press send in WhatsApp?</Text>
              <Button type="primary" disabled={off} onClick={() => save(item, 'MESSAGED')}>Yes, sent</Button>
              <Button onClick={() => setAsked(null)}>No</Button>
            </Space>} />
        )}
        <Space wrap style={{ marginTop: 10 }}>
          <Text type="secondary">Result:</Text>
          <Button disabled={off} onClick={() => startPlan(item, 'INTERESTED')}>Interested</Button>
          <Button disabled={off} onClick={() => startPlan(item, 'CALL_BACK')}>Call back</Button>
          <Button disabled={off} onClick={() => save(item, 'NO_ANSWER')}>No answer</Button>
          <Popconfirm title="They said no or STOP? We won't contact them again." okText="Yes" cancelText="Back" onConfirm={() => save(item, 'NOT_INTERESTED')}>
            <Button danger disabled={off}>Said no</Button>
          </Popconfirm>
          <Popconfirm title="Is this the wrong number?" okText="Yes" cancelText="Back" onConfirm={() => save(item, 'WRONG_NUMBER')}>
            <Button type="text" disabled={off}>Wrong number</Button>
          </Popconfirm>
        </Space>
      </Card>
    );
  };

  if (error && !data) return <Alert type="error" showIcon message={error} action={<Button size="small" onClick={load}>Try again</Button>} />;
  if (!data) return <Spin style={{ display: 'block', margin: '40px auto' }} />;

  const today = Object.entries(data.today).map(([k, n]) => `${n} ${OUTCOME[k] ?? k}`).join(' · ');
  return (
    <div style={{ maxWidth: 760 }}>
      {error && <Alert type="error" showIcon message={error} style={{ marginBottom: 12 }} />}
      <Card size="small" style={{ marginBottom: 12 }}>
        <Text strong>New vendors today: {data.newToday} of {data.dailyNew}</Text>
        <Progress percent={Math.min(100, Math.round(100 * data.newToday / data.dailyNew))} showInfo={false} />
        <Text type="secondary">{today || 'Nothing recorded yet today.'}</Text>
      </Card>
      <Collapse size="small" style={{ marginBottom: 12 }} items={[{
        key: 'say', label: 'What to say on the call',
        children: (
          <>
            <p><b>Hindi:</b> “Namaste, main BhramanKaro se bol raha/rahi hoon. Hum aapke kaam ko apni website par dikhate hain, jahan customer
              online booking karte hain. Kya 2 minute baat kar sakte hain?”</p>
            <p><b>English:</b> “Hello, I'm calling from BhramanKaro. Customers book event and home services on our website, and I'd like to
              help you list your business. Do you have two minutes?”</p>
            <p>If they agree: send the WhatsApp invite during the call and stay on the line while they open it.
              Ask if they want updates on WhatsApp too; they can sign up at <Text copyable>https://bhramankaro.com/whatsapp</Text>.</p>
            <p style={{ marginBottom: 0 }}>Don't promise a number of bookings. If they say no, thank them and press <b>Said no</b>.</p>
          </>
        ),
      }]} />
      <Space wrap style={{ marginBottom: 12 }}>
        <Select allowClear placeholder="All services" style={{ width: 190 }} value={type} onChange={setType} options={types} />
        <Select allowClear placeholder="All cities" style={{ width: 150 }} value={city} onChange={setCity}
                showSearch options={(data.cities ?? []).map(c => ({ value: c, label: c }))} />
        <Button icon={<ReloadOutlined />} onClick={load}>Refresh</Button>
      </Space>

      {data.followUps.length > 0 && <Title level={5}>Follow up ({data.followUps.length})</Title>}
      {data.followUps.map(card)}

      <Title level={5}>New vendors ({data.fresh.length})</Title>
      {data.fresh.map(card)}
      {data.fresh.length === 0 && (data.newLeft === 0
        ? <Alert type="success" showIcon message={`You've contacted ${data.newToday} new vendors today. Continue tomorrow: many messages to strangers in one day can get your number blocked.`} />
        : <Empty description="No new vendors for these filters" />)}

      <Title level={5} style={{ marginTop: 24 }}>Which vendors respond</Title>
      <Table<Stats> rowKey="serviceType" size="small" pagination={false} scroll={{ x: true }} dataSource={data.stats} columns={[
        { title: 'Service', dataIndex: 'serviceType', render: label },
        { title: 'Leads', dataIndex: 'leads', align: 'right' },
        { title: 'Contacted', dataIndex: 'contacted', align: 'right' },
        { title: 'Interested', dataIndex: 'interested', align: 'right' },
        { title: 'Said no', dataIndex: 'notInterested', align: 'right' },
        { title: 'No reply yet', dataIndex: 'unanswered', align: 'right' },
        { title: 'Joined', dataIndex: 'joined', align: 'right' },
      ]} />

      <Modal open={!!plan} title={plan ? `${nameOf(plan.item.lead)}: ${OUTCOME[plan.outcome]}` : ''} okText="Save" confirmLoading={busy !== null}
             onCancel={() => setPlan(null)}
             onOk={() => plan && save(plan.item, plan.outcome, { note: note || undefined, followUpOn: when.format('YYYY-MM-DD') })}>
        <label>Contact them again on
          <DatePicker style={{ width: '100%', margin: '4px 0 12px' }} value={when} allowClear={false} format="D MMM YYYY" inputReadOnly
                      onChange={d => d && setWhen(d)}
                      disabledDate={d => d.isBefore(dayjs().startOf('day')) || d.isAfter(dayjs().add(180, 'day'))} />
        </label>
        <label>Note
          <Input.TextArea rows={3} maxLength={300} value={note} onChange={e => setNote(e.target.value)} placeholder="What did they ask or say?" />
        </label>
      </Modal>
    </div>
  );
}
