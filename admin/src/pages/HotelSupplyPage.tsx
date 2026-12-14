import { useCallback, useEffect, useState } from 'react';
import {
  Table, Tag, Typography, Button, Form, InputNumber, Input, Select, Switch, message, Space,
  Tabs, Card, Row, Col, Popconfirm, Alert, Descriptions, Empty,
} from 'antd';
import { ReloadOutlined, DeleteOutlined } from '@ant-design/icons';
import type { ColumnsType } from 'antd/es/table';
import { adminApi } from '../lib/api';

const { Title, Paragraph, Text } = Typography;

type SupplierState = {
  supplier: string;
  active: boolean;
  inactiveReason?: string | null;
  sandboxKey?: boolean;
  paymentMethod?: string;
};

type SuppliersResponse = {
  hotelsEnabled: boolean;
  primary: string;
  defaultMarkupPercent: number;
  minMarkupPaise: number;
  suppliers: SupplierState[];
};

type HotelBooking = {
  id: string;
  bookingRef: string;
  userId: string;
  supplier: string;
  supplierHotelId: string;
  supplierBookingId?: string;
  hotelConfirmationCode?: string;
  hotelName?: string;
  city?: string;
  roomName?: string;
  boardName?: string;
  checkin: string;
  checkout: string;
  rooms: number;
  adults: number;
  children: number;
  refundable?: boolean;
  netAmountPaise: number;
  markupPaise: number;
  sellAmountPaise: number;
  payAtHotelPaise?: number;
  status: string;
  razorpayOrderId?: string;
  razorpayPaymentId?: string;
  refundId?: string;
  refundAmountPaise?: number;
  refundDuePaise?: number;
  supplierCancelFeePaise?: number;
  failureReason?: string;
  confirmedAt?: string;
  cancelledAt?: string;
  createdAt?: string;
  holderJson?: string;
};

type MarkupRule = {
  id: string;
  supplier?: string | null;
  city?: string | null;
  minStars?: number | null;
  percent: number;
  fixedPaise: number;
  priority: number;
  active: boolean;
  note?: string;
  createdAt?: string;
};

const STATUSES = ['PRICE_CHECKED', 'PAYMENT_PENDING', 'PAID', 'CONFIRMED', 'FAILED', 'REFUNDED', 'CANCELLED', 'EXPIRED'];

const STATUS_COLOR: Record<string, string> = {
  PRICE_CHECKED: 'default',
  PAYMENT_PENDING: 'gold',
  PAID: 'orange',
  CONFIRMED: 'green',
  FAILED: 'red',
  REFUNDED: 'volcano',
  CANCELLED: 'default',
  EXPIRED: 'default',
};

const SUPPLIERS = ['LITEAPI', 'TBO'];

function rupees(paise?: number | null) {
  if (paise == null) return '—';
  return `₹${(paise / 100).toLocaleString('en-IN', { maximumFractionDigits: 2 })}`;
}

function guestName(holderJson?: string) {
  if (!holderJson) return '—';
  try {
    const h = JSON.parse(holderJson);
    const name = [h.firstName, h.lastName].filter(Boolean).join(' ');
    return name || '—';
  } catch {
    return '—';
  }
}

function errMsg(e: any, fallback: string) {
  return e?.response?.data?.detail || e?.response?.data?.message || e?.message || fallback;
}

// ── Suppliers tab ────────────────────────────────────────────────────────────

function SuppliersTab({ token }: { token: string }) {
  const [data, setData] = useState<SuppliersResponse | null>(null);
  const [loading, setLoading] = useState(true);

  const load = useCallback(async () => {
    setLoading(true);
    try {
      setData(await adminApi.hotelSuppliers(token));
    } catch (e) {
      message.error(errMsg(e, 'Could not load supplier status'));
    } finally {
      setLoading(false);
    }
  }, [token]);

  useEffect(() => { load(); }, [load]);

  if (loading && !data) return <Card loading />;
  if (!data) return <Empty description="No data" />;

  return (
    <Space direction="vertical" style={{ width: '100%' }} size="middle">
      {!data.hotelsEnabled && (
        <Alert type="warning" showIcon message="Hotels are switched off (HOTELS_ENABLED=false). Search and booking return 503." />
      )}
      <Descriptions bordered size="small" column={{ xs: 1, sm: 3 }}>
        <Descriptions.Item label="Master switch">
          <Tag color={data.hotelsEnabled ? 'green' : 'default'}>{data.hotelsEnabled ? 'ON' : 'OFF'}</Tag>
        </Descriptions.Item>
        <Descriptions.Item label="Default markup">{data.defaultMarkupPercent}%</Descriptions.Item>
        <Descriptions.Item label="Minimum markup / booking">{rupees(data.minMarkupPaise)}</Descriptions.Item>
      </Descriptions>
      <Row gutter={[16, 16]}>
        {data.suppliers.map((s) => (
          <Col xs={24} md={12} key={s.supplier}>
            <Card
              title={<Space>{s.supplier}{s.supplier === data.primary && <Tag color="blue">Primary</Tag>}</Space>}
              extra={<Tag color={s.active ? 'green' : 'default'}>{s.active ? 'ACTIVE' : 'OFF'}</Tag>}
            >
              {s.active ? (
                <Space direction="vertical" size={4}>
                  <Text>Key type: {s.sandboxKey ? <Tag color="gold">Sandbox</Tag> : <Tag color="red">Production (real bookings)</Tag>}</Text>
                  {s.paymentMethod && <Text>Pays supplier by: <Text code>{s.paymentMethod}</Text></Text>}
                </Space>
              ) : (
                <Text type="secondary">Off: {s.inactiveReason || 'disabled'}</Text>
              )}
            </Card>
          </Col>
        ))}
      </Row>
      <Button icon={<ReloadOutlined />} onClick={load} loading={loading}>Refresh</Button>
    </Space>
  );
}

// ── Bookings tab ─────────────────────────────────────────────────────────────

function BookingsTab({ token }: { token: string }) {
  const [status, setStatus] = useState<string | undefined>(undefined);
  const [page, setPage] = useState(0);
  const [rows, setRows] = useState<HotelBooking[]>([]);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(true);
  const [retrying, setRetrying] = useState<string | null>(null);
  const pageSize = 50;

  const load = useCallback(async () => {
    setLoading(true);
    try {
      const data = await adminApi.hotelBookings(token, status, page, pageSize);
      setRows(data?.content ?? []);
      setTotal(data?.totalElements ?? 0);
    } catch (e) {
      message.error(errMsg(e, 'Could not load hotel bookings'));
    } finally {
      setLoading(false);
    }
  }, [token, status, page]);

  useEffect(() => { load(); }, [load]);

  async function retry(b: HotelBooking) {
    setRetrying(b.id);
    try {
      const r = await adminApi.retryHotelBooking(b.id, token);
      message.success(`${b.bookingRef} is now ${r?.status ?? 'updated'}`);
      load();
    } catch (e) {
      message.error(errMsg(e, 'Retry failed'));
    } finally {
      setRetrying(null);
    }
  }

  const columns: ColumnsType<HotelBooking> = [
    {
      title: 'Ref', dataIndex: 'bookingRef', width: 130,
      render: (v, b) => (
        <Space direction="vertical" size={0}>
          <Text strong copyable>{v}</Text>
          <Text type="secondary" style={{ fontSize: 11 }}>{b.createdAt ? new Date(b.createdAt).toLocaleString('en-IN') : ''}</Text>
        </Space>
      ),
    },
    {
      title: 'Hotel', key: 'hotel',
      render: (_, b) => (
        <Space direction="vertical" size={0}>
          <Text>{b.hotelName || b.supplierHotelId}</Text>
          <Text type="secondary" style={{ fontSize: 12 }}>{[b.city, b.roomName].filter(Boolean).join(' · ')}</Text>
          <Text type="secondary" style={{ fontSize: 11 }}>{b.supplier}{b.supplierBookingId ? ` · ${b.supplierBookingId}` : ''}</Text>
        </Space>
      ),
    },
    {
      title: 'Stay', key: 'stay', width: 170,
      render: (_, b) => (
        <Space direction="vertical" size={0}>
          <Text>{b.checkin} → {b.checkout}</Text>
          <Text type="secondary" style={{ fontSize: 12 }}>{b.rooms} room · {b.adults} adult{b.children ? ` · ${b.children} child` : ''}</Text>
        </Space>
      ),
    },
    { title: 'Guest', key: 'guest', width: 140, render: (_, b) => guestName(b.holderJson) },
    {
      title: 'Sell / Net / Markup', key: 'money', width: 170,
      render: (_, b) => (
        <Space direction="vertical" size={0}>
          <Text strong>{rupees(b.sellAmountPaise)}</Text>
          <Text type="secondary" style={{ fontSize: 12 }}>net {rupees(b.netAmountPaise)}</Text>
          <Text type={b.markupPaise >= 0 ? 'success' : 'danger'} style={{ fontSize: 12 }}>markup {rupees(b.markupPaise)}</Text>
          {b.refundAmountPaise != null && <Text type="warning" style={{ fontSize: 12 }}>refunded {rupees(b.refundAmountPaise)}</Text>}
        </Space>
      ),
    },
    {
      title: 'Status', dataIndex: 'status', width: 150,
      render: (v: string, b) => (
        <Space direction="vertical" size={2}>
          <Tag color={STATUS_COLOR[v] || 'default'}>{v}</Tag>
          {b.hotelConfirmationCode && <Text type="secondary" style={{ fontSize: 11 }}>Hotel #{b.hotelConfirmationCode}</Text>}
        </Space>
      ),
    },
    {
      title: 'Failure', dataIndex: 'failureReason', ellipsis: true,
      render: (v?: string) => (v ? <Text type="danger" style={{ fontSize: 12 }} title={v}>{v}</Text> : null),
    },
    {
      title: '', key: 'actions', width: 110,
      render: (_, b) => {
        // Mirrors HotelBookingService.adminRetry.
        const action =
          b.status === 'PAID' ? { label: 'Retry book', title: 'Retry booking at the supplier?',
            desc: 'Safe to retry: the supplier booking is idempotent on our booking id.' }
          : b.status === 'FAILED' ? { label: 'Retry refund', title: 'Retry the refund to the guest?',
            desc: `Refunds ${rupees(b.sellAmountPaise)} via Razorpay.` }
          : b.status === 'CANCELLED' && !b.refundId && (b.refundDuePaise ?? 0) > 0 ? { label: 'Retry refund',
            title: 'Retry the cancellation refund?', desc: `Refunds ${rupees(b.refundDuePaise ?? 0)} via Razorpay.` }
          : (b.status === 'PAYMENT_PENDING' || b.status === 'EXPIRED') && b.razorpayOrderId && !b.razorpayPaymentId
            && !b.razorpayOrderId.startsWith('sandbox_') ? { label: 'Check payment',
            title: 'Check Razorpay for a payment on this order?',
            desc: 'If the guest paid, the booking is completed at the supplier (or refunded if the hotel declines).' }
          : null;
        if (!action) return null;
        return (
          <Popconfirm title={action.title} description={action.desc} onConfirm={() => retry(b)}>
            <Button size="small" danger={action.label === 'Retry refund'} loading={retrying === b.id}>
              {action.label}
            </Button>
          </Popconfirm>
        );
      },
    },
  ];

  return (
    <Space direction="vertical" style={{ width: '100%' }} size="middle">
      <Space wrap>
        <Select
          allowClear
          placeholder="All statuses"
          style={{ width: 200 }}
          value={status}
          onChange={(v) => { setPage(0); setStatus(v); }}
          options={STATUSES.map((s) => ({ value: s, label: s }))}
        />
        <Button icon={<ReloadOutlined />} onClick={load} loading={loading}>Refresh</Button>
      </Space>
      <Table
        rowKey="id"
        size="small"
        loading={loading}
        columns={columns}
        dataSource={rows}
        scroll={{ x: 1100 }}
        pagination={{
          current: page + 1,
          pageSize,
          total,
          showSizeChanger: false,
          onChange: (p) => setPage(p - 1),
        }}
      />
    </Space>
  );
}

// ── Markup rules tab ─────────────────────────────────────────────────────────

function MarkupRulesTab({ token }: { token: string }) {
  const [rules, setRules] = useState<MarkupRule[]>([]);
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [form] = Form.useForm();

  const load = useCallback(async () => {
    setLoading(true);
    try {
      setRules((await adminApi.hotelMarkupRules(token)) ?? []);
    } catch (e) {
      message.error(errMsg(e, 'Could not load markup rules'));
    } finally {
      setLoading(false);
    }
  }, [token]);

  useEffect(() => { load(); }, [load]);

  async function add(values: any) {
    setSaving(true);
    try {
      await adminApi.createHotelMarkupRule({
        supplier: values.supplier || null,
        city: values.city?.trim() || null,
        minStars: values.minStars ?? null,
        percent: values.percent,
        fixedPaise: Math.round((values.fixedRupees ?? 0) * 100),
        priority: values.priority ?? 0,
        active: values.active ?? true,
        note: values.note?.trim() || undefined,
      }, token);
      message.success('Markup rule added');
      form.resetFields();
      load();
    } catch (e) {
      message.error(errMsg(e, 'Could not add rule'));
    } finally {
      setSaving(false);
    }
  }

  async function remove(r: MarkupRule) {
    try {
      await adminApi.deleteHotelMarkupRule(r.id, token);
      message.success('Rule deleted');
      load();
    } catch (e) {
      message.error(errMsg(e, 'Could not delete rule'));
    }
  }

  const columns: ColumnsType<MarkupRule> = [
    { title: 'Supplier', dataIndex: 'supplier', render: (v) => v || <Text type="secondary">Any</Text> },
    { title: 'City', dataIndex: 'city', render: (v) => v || <Text type="secondary">Any</Text> },
    { title: 'Min stars', dataIndex: 'minStars', render: (v) => (v != null ? `${v}★+` : <Text type="secondary">Any</Text>) },
    { title: 'Markup %', dataIndex: 'percent', render: (v) => <Text strong>{v}%</Text> },
    { title: 'Fixed', dataIndex: 'fixedPaise', render: (v) => (v ? `+ ${rupees(v)}` : '—') },
    { title: 'Priority', dataIndex: 'priority' },
    { title: 'Active', dataIndex: 'active', render: (v) => <Tag color={v ? 'green' : 'default'}>{v ? 'Yes' : 'No'}</Tag> },
    { title: 'Note', dataIndex: 'note', ellipsis: true },
    {
      title: '', key: 'del', width: 60,
      render: (_, r) => (
        <Popconfirm title="Delete this markup rule?" onConfirm={() => remove(r)}>
          <Button size="small" danger icon={<DeleteOutlined />} />
        </Popconfirm>
      ),
    },
  ];

  return (
    <Space direction="vertical" style={{ width: '100%' }} size="middle">
      <Paragraph type="secondary" style={{ marginBottom: 0 }}>
        The best matching active rule wins: highest priority first, then the most specific (supplier, city, stars).
        With no match, the default markup from config applies. The minimum markup per booking and the supplier&apos;s
        suggested selling price always apply on top.
      </Paragraph>
      <Card size="small" title="Add rule">
        <Form form={form} layout="inline" onFinish={add} initialValues={{ priority: 0, active: true }}>
          <Form.Item name="supplier" label="Supplier">
            <Select allowClear placeholder="Any" style={{ width: 120 }} options={SUPPLIERS.map((s) => ({ value: s, label: s }))} />
          </Form.Item>
          <Form.Item name="city" label="City">
            <Input placeholder="Any" style={{ width: 140 }} />
          </Form.Item>
          <Form.Item name="minStars" label="Min stars">
            <InputNumber min={1} max={5} placeholder="Any" style={{ width: 80 }} />
          </Form.Item>
          <Form.Item
            name="percent"
            label="Markup %"
            rules={[
              { required: true, message: 'Required' },
              { type: 'number', min: 0, max: 100, message: '0–100' },
            ]}
          >
            <InputNumber min={0} max={100} step={0.5} style={{ width: 90 }} />
          </Form.Item>
          <Form.Item name="fixedRupees" label="Fixed ₹" rules={[{ type: 'number', min: 0, message: '≥ 0' }]}>
            <InputNumber min={0} style={{ width: 90 }} />
          </Form.Item>
          <Form.Item name="priority" label="Priority">
            <InputNumber style={{ width: 70 }} />
          </Form.Item>
          <Form.Item name="active" label="Active" valuePropName="checked">
            <Switch />
          </Form.Item>
          <Form.Item name="note" label="Note">
            <Input style={{ width: 180 }} />
          </Form.Item>
          <Form.Item>
            <Button type="primary" htmlType="submit" loading={saving}>Add</Button>
          </Form.Item>
        </Form>
      </Card>
      <Table rowKey="id" size="small" loading={loading} columns={columns} dataSource={rules} pagination={false} />
    </Space>
  );
}

// ── Page ─────────────────────────────────────────────────────────────────────

export default function HotelSupplyPage() {
  const token = localStorage.getItem('admin_token') ?? '';
  const [tab, setTab] = useState('suppliers');

  return (
    <div>
      <Title level={3} style={{ marginBottom: 4 }}>🏨 Hotel Supply</Title>
      <Paragraph type="secondary">
        Partner hotels from wholesale suppliers (LiteAPI now, TBO later). Supplier switches live in the server .env.
      </Paragraph>
      <Tabs
        activeKey={tab}
        onChange={setTab}
        destroyInactiveTabPane
        items={[
          { key: 'suppliers', label: 'Suppliers', children: <SuppliersTab token={token} /> },
          { key: 'bookings', label: 'Bookings', children: <BookingsTab token={token} /> },
          { key: 'markup', label: 'Markup rules', children: <MarkupRulesTab token={token} /> },
        ]}
      />
    </div>
  );
}
