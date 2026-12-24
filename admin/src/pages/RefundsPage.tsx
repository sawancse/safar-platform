import { useCallback, useEffect, useState } from 'react';
import { Alert, Button, Popconfirm, Table, Tag, Typography, message } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { adminApi } from '../lib/api';

type Kind = 'stay' | 'service';
type Row = {
  kind: Kind;
  bookingId: string;
  bookingRef: string;
  what: string;
  refundedPaise: number | null;
  status: 'REQUESTED' | 'PROCESSED' | 'NOTHING_DUE' | 'FAILED';
  attempts: number;
  requestedAt: string;
  error: string | null;
};

const STATUS: Record<Row['status'], { label: string; color: string }> = {
  REQUESTED: { label: 'In progress', color: 'blue' },
  PROCESSED: { label: 'Refunded', color: 'green' },
  NOTHING_DUE: { label: 'Nothing to refund', color: 'default' },
  FAILED: { label: 'Failed', color: 'red' },
};

export default function RefundsPage() {
  const token = localStorage.getItem('admin_token') ?? '';
  const [rows, setRows] = useState<Row[]>([]);
  const [loading, setLoading] = useState(true);
  const [errors, setErrors] = useState<Kind[]>([]);
  const [retrying, setRetrying] = useState('');

  const load = useCallback(async () => {
    setLoading(true);
    const kinds: Kind[] = ['stay', 'service'];
    const results = await Promise.allSettled(kinds.map(k => adminApi.getCancelRefunds(k, token)));
    const all: Row[] = [];
    const failed: Kind[] = [];
    results.forEach((r, i) => {
      if (r.status === 'fulfilled') all.push(...r.value.map((x: Omit<Row, 'kind'>) => ({ ...x, kind: kinds[i] })));
      else failed.push(kinds[i]);
    });
    all.sort((a, b) => Number(b.status === 'FAILED') - Number(a.status === 'FAILED')
      || b.requestedAt.localeCompare(a.requestedAt));
    setRows(all);
    setErrors(failed);
    setLoading(false);
  }, [token]);

  useEffect(() => { load(); }, [load]);

  async function retry(r: Row) {
    setRetrying(r.kind + r.bookingId);
    try {
      await adminApi.retryCancelRefund(r.kind, r.bookingId, token);
      message.success('Refund sent again. The result shows here in a moment.');
      setTimeout(load, 4000);
    } catch (e: any) {
      message.error(e?.response?.data?.detail || 'Could not send the refund again');
    } finally {
      setRetrying('');
    }
  }

  const columns: ColumnsType<Row> = [
    { title: 'Booking', dataIndex: 'bookingRef' },
    { title: 'Type', dataIndex: 'kind', render: (k: Kind) => (k === 'stay' ? 'Stay' : 'Service') },
    { title: 'Refund', dataIndex: 'what' },
    { title: 'Amount', dataIndex: 'refundedPaise',
      render: (p: number | null) => (p ? `₹${(p / 100).toLocaleString('en-IN')}` : '—') },
    { title: 'Status', dataIndex: 'status', render: (s: Row['status'], r) => (
      <>
        <Tag color={STATUS[s]?.color}>{STATUS[s]?.label ?? s}</Tag>
        {r.error && s === 'FAILED' && <div style={{ color: '#a8071a', fontSize: 12 }}>{r.error}</div>}
      </>
    ) },
    { title: 'Tries', dataIndex: 'attempts' },
    { title: 'Last try', dataIndex: 'requestedAt', render: (d: string) => new Date(d).toLocaleString('en-IN') },
    { title: '', key: 'action', render: (_, r) => r.status === 'FAILED' && (
      <Popconfirm title="Send this refund to Razorpay again?" onConfirm={() => retry(r)}>
        <Button size="small" loading={retrying === r.kind + r.bookingId}>Retry</Button>
      </Popconfirm>
    ) },
  ];

  return (
    <>
      <Typography.Title level={3}>Refunds</Typography.Title>
      <Typography.Paragraph type="secondary">
        Refunds of cancelled stays and services. Each one is tried 3 times by itself; retrying never pays a customer twice.
      </Typography.Paragraph>
      {errors.map(k => (
        <Alert key={k} type="error" showIcon style={{ marginBottom: 12 }} message={`Could not load ${k} refunds`} />
      ))}
      <Button onClick={load} style={{ marginBottom: 12 }}>Refresh</Button>
      <Table rowKey={r => r.kind + r.bookingId + r.what} columns={columns} dataSource={rows} loading={loading}
        locale={{ emptyText: 'No refunds yet' }} scroll={{ x: true }} />
    </>
  );
}
