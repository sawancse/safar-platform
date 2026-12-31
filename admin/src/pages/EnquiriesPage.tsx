import { useCallback, useEffect, useState } from 'react';
import { Alert, Button, Input, message, Select, Space, Table, Tag, Typography } from 'antd';
import { PhoneOutlined, ReloadOutlined, WhatsAppOutlined } from '@ant-design/icons';
import { adminApi } from '../lib/api';
import EnquiryMessageModal from '../components/EnquiryMessageModal';
import { placeOf } from '../lib/enquiryQuote';

const { Title, Text } = Typography;

type Enquiry = {
  id: number; name: string; phone: string; email?: string; serviceType: string; city: string; area?: string; eventDate?: string; message?: string; vendor?: string;
  page?: string; utmSource?: string; utmCampaign?: string; status: string; note?: string; createdAt: string;
};

const STATUS: Record<string, { label: string; color: string }> = {
  NEW: { label: 'To call', color: 'red' }, CONTACTED: { label: 'Contacted', color: 'gold' },
  BOOKED: { label: 'Booked', color: 'green' }, LOST: { label: 'Not booked', color: 'default' },
};
const errMsg = (e: any, fallback: string) => e?.response?.data?.detail || fallback;
const asked = (at: string) => new Date(at).toLocaleString('en-IN', { day: 'numeric', month: 'short', hour: 'numeric', minute: '2-digit' });
const need = (t: string) => t.replace(/_/g, ' ').toLowerCase().replace(/^\w/, c => c.toUpperCase());

/** Customers who asked for a call back on the website. Call them first: they are ready to book. */
export default function EnquiriesPage() {
  const token = localStorage.getItem('admin_token') ?? '';
  const [rows, setRows] = useState<Enquiry[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [answering, setAnswering] = useState<number | null>(null);
  const [filter, setFilter] = useState<string | undefined>();

  const load = useCallback(() => {
    setLoading(true);
    adminApi.listEnquiries(token).then((r: Enquiry[]) => { setRows(r); setError(''); })
      .catch((e: any) => setError(errMsg(e, 'Could not load customer requests'))).finally(() => setLoading(false));
  }, [token]);
  useEffect(() => { load(); }, [load]);

  const save = async (row: Enquiry, change: { status?: string; note?: string }) => {
    const next = { status: change.status ?? row.status, note: change.note ?? row.note };
    try {
      await adminApi.updateEnquiry(row.id, next, token);
      setRows(rs => rs.map(r => r.id === row.id ? { ...r, ...next } : r));
      message.success('Saved');
    } catch (e) {
      message.error(errMsg(e, 'Could not save'));
    }
  };

  const open = rows.find(r => r.id === answering);
  const waiting = rows.filter(r => r.status === 'NEW').length;

  return (
    <div>
      <Space wrap style={{ marginBottom: 16, justifyContent: 'space-between', width: '100%' }}>
        <div>
          <Title level={3} style={{ margin: 0 }}>Customer requests</Title>
          <Text type="secondary">{waiting ? `${waiting} waiting for a call. Call within 10 minutes if you can.` : 'Nobody is waiting for a call.'}</Text>
        </div>
        <Space wrap>
          <Select allowClear placeholder="All" style={{ width: 140 }} value={filter} onChange={setFilter}
            options={Object.entries(STATUS).map(([value, s]) => ({ value, label: s.label }))} />
          <Button icon={<ReloadOutlined />} onClick={load} loading={loading}>Refresh</Button>
        </Space>
      </Space>
      {error && <Alert type="error" showIcon message={error} style={{ marginBottom: 12 }} />}
      <Table<Enquiry> rowKey="id" size="middle" loading={loading} scroll={{ x: 1080 }}
        dataSource={filter ? rows.filter(r => r.status === filter) : rows} columns={[
          { title: 'Customer', width: 175, render: (_, r) => <><Text strong>{r.name}</Text><br /><Text copyable style={{ whiteSpace: 'nowrap' }}>{r.phone}</Text><br />{r.email && <><a href={`mailto:${r.email}`} style={{ wordBreak: 'break-all' }}>{r.email}</a><br /></>}<Text type="secondary" style={{ fontSize: 12 }}>{asked(r.createdAt)}</Text></> },
          { title: 'Contact', render: (_, r) => (
            <Space>
              <Button type="primary" icon={<PhoneOutlined />} href={`tel:${r.phone}`}>Call</Button>
              <Button icon={<WhatsAppOutlined />} onClick={() => setAnswering(r.id)}>Message & price</Button>
            </Space>
          ) },
          { title: 'Needs', width: 260, render: (_, r) => (
            <>
              <Text strong>{need(r.serviceType)}</Text> in {placeOf(r)}
              {r.eventDate && <div>For {new Date(r.eventDate).toLocaleDateString('en-IN', { day: 'numeric', month: 'short', year: 'numeric' })}</div>}
              {r.vendor && <div><Text type="secondary">Vendor page: {r.vendor}</Text></div>}
              {r.message && <div>“{r.message}”</div>}
            </>
          ) },
          { title: 'Status', render: (_, r) => (
            <Select value={r.status} style={{ width: 130 }} onChange={status => save(r, { status })}
              options={Object.entries(STATUS).map(([value, s]) => ({ value, label: <Tag color={s.color}>{s.label}</Tag> }))} />
          ) },
          { title: 'Note', render: (_, r) => (
            <Input key={r.note ?? ''} defaultValue={r.note} placeholder="What they said" maxLength={300} style={{ minWidth: 160 }}
              onPressEnter={e => e.currentTarget.blur()} onBlur={e => { if (e.target.value !== (r.note ?? '')) save(r, { note: e.target.value }); }} />
          ) },
          { title: 'Came from', width: 170, render: (_, r) => <><Text>{r.utmSource || 'Website'}</Text>{r.utmCampaign && <> · {r.utmCampaign}</>}<br /><Text type="secondary" ellipsis={{ tooltip: r.page }} style={{ fontSize: 12, maxWidth: 150 }}>{r.page}</Text></> },
        ]} />
      {open && <EnquiryMessageModal key={open.id} row={open} token={token} onSave={change => save(open, change)} onClose={() => setAnswering(null)} />}
    </div>
  );
}
