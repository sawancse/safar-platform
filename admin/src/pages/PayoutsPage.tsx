import { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import {
  Card, Row, Col, Statistic, Table, Tag, Tabs, Button, Popconfirm, message, Tooltip, Input, Spin, Descriptions, Alert, Space,
} from 'antd';
import { BankOutlined, CheckCircleOutlined, ClockCircleOutlined, ExclamationCircleOutlined } from '@ant-design/icons';
import { adminApi } from '../lib/api';

function formatPaise(paise: number): string {
  return new Intl.NumberFormat('en-IN', {
    style: 'currency', currency: 'INR', minimumFractionDigits: 0,
  }).format(paise / 100);
}

const fmtDate = (d?: string | null) => d ? new Date(d).toLocaleDateString('en-IN', { day: 'numeric', month: 'short', year: 'numeric' }) : '-';

interface Payout {
  id: string;
  hostId: string;
  bookingId: string;
  bookingIds?: string[];
  amountPaise: number;
  tdsPaise: number;
  netAmountPaise: number;
  method: string;
  status: string;
  initiatedAt: string;
  completedAt: string;
  createdAt?: string;
  failureReason: string;
  utr?: string;
  razorpayPayoutId?: string;
  retryCount?: number;
}

interface EligibleHost {
  hostId: string;
  lines: number;
  totalPaise: number;
  lineIds: string[];
  bookingIds?: string[];
}

interface UpcomingHost {
  hostId: string;
  lines: number;
  totalPaise: number;
  eligibleAt: string | null;
  bookingIds: string[];
}

interface Host {
  id: string; name?: string; phone?: string; email?: string;
  kycStatus?: string; subscriptionTier?: string; accountStatus?: string;
}

interface Booking {
  id: string; bookingRef?: string; status?: string;
  listingTitle?: string; listingCity?: string; listingType?: string;
  guestFirstName?: string; guestLastName?: string; guestPhone?: string;
  checkIn?: string; checkOut?: string; nights?: number;
  totalAmountPaise?: number; hostPayoutPaise?: number;
}

interface Bank { ready: boolean; reason?: string; accountName?: string; accountMasked?: string; ifsc?: string }

const bookingIdsOf = (p: Payout) => (p.bookingIds && p.bookingIds.length ? p.bookingIds : p.bookingId ? [p.bookingId] : []);
const guestName = (b?: Booking | null) => `${b?.guestFirstName || ''} ${b?.guestLastName || ''}`.trim();

export default function PayoutsPage() {
  const [payouts, setPayouts] = useState<Payout[]>([]);
  const [loading, setLoading] = useState(true);
  const [activeTab, setActiveTab] = useState('ALL');
  const [actionLoading, setActionLoading] = useState<string | null>(null);
  const [eligible, setEligible] = useState<EligibleHost[]>([]);
  const [upcoming, setUpcoming] = useState<UpcomingHost[]>([]);
  const [hosts, setHosts] = useState<Record<string, Host>>({});
  const [bookings, setBookings] = useState<Record<string, Booking | null>>({});
  const [banks, setBanks] = useState<Record<string, Bank | 'loading'>>({});
  const [query, setQuery] = useState('');

  const token = localStorage.getItem('admin_token') || '';

  const reload = () => {
    setLoading(true);
    Promise.all([
      adminApi.getEligiblePayouts(token).then(d => (Array.isArray(d) ? d : [])).catch(() => []),
      adminApi.getUpcomingPayouts(token).then(d => (Array.isArray(d) ? d : [])).catch(() => []),
      adminApi.getRecentPayouts(token).then(d => (Array.isArray(d) ? d : [])).catch(() => []),
    ]).then(([e, u, p]) => {
      setEligible(e); setUpcoming(u); setPayouts(p);
      // Booking details (ref, listing, guest, dates) for every booking on this page
      const ids = new Set<string>();
      e.forEach((r: EligibleHost) => (r.bookingIds || []).forEach(i => ids.add(i)));
      u.forEach((r: UpcomingHost) => (r.bookingIds || []).forEach(i => ids.add(i)));
      p.forEach((r: Payout) => bookingIdsOf(r).forEach(i => ids.add(i)));
      loadBookings([...ids]);
    }).finally(() => setLoading(false));
  };

  function loadBookings(ids: string[]) {
    const missing = ids.filter(id => !(id in bookings));
    if (!missing.length) return;
    Promise.all(missing.map(id => adminApi.getBooking(id, token)
      .then(r => [id, r.data as Booking] as const)
      .catch(() => [id, null] as const)))
      .then(rows => setBookings(prev => ({ ...prev, ...Object.fromEntries(rows) })));
  }

  function loadBank(hostId: string) {
    if (banks[hostId]) return;
    setBanks(prev => ({ ...prev, [hostId]: 'loading' }));
    adminApi.getPayoutHostBank(hostId, token)
      .then((b: Bank) => setBanks(prev => ({ ...prev, [hostId]: b })))
      .catch(() => setBanks(prev => ({ ...prev, [hostId]: { ready: false, reason: 'Could not load bank details' } })));
  }

  useEffect(() => {
    reload();
    adminApi.getHosts(token)
      .then(r => setHosts(Object.fromEntries((r.data || []).map((h: Host) => [h.id, h]))))
      .catch(() => { /* names are optional */ });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const hostName = (id: string) => hosts[id]?.name || `Host ${id?.substring(0, 8)}`;

  // Search by host name / phone / email, booking ref, listing, guest or UTR
  const matches = (hostId: string, bookingIds: string[], extra = '') => {
    const q = query.trim().toLowerCase();
    if (!q) return true;
    const h = hosts[hostId];
    const hay = [hostId, h?.name, h?.phone, h?.email, extra,
      ...bookingIds.flatMap(id => { const b = bookings[id]; return [id, b?.bookingRef, b?.listingTitle, b?.listingCity, guestName(b)]; }),
    ].filter(Boolean).join(' ').toLowerCase();
    return hay.includes(q);
  };

  const byTab = activeTab === 'ALL' ? payouts : payouts.filter(p => p.status === activeTab);
  const filtered = byTab.filter(p => matches(p.hostId, bookingIdsOf(p), `${p.utr || ''} ${p.razorpayPayoutId || ''}`));
  const eligibleShown = eligible.filter(r => matches(r.hostId, r.bookingIds || []));
  const upcomingShown = upcoming.filter(r => matches(r.hostId, r.bookingIds || []));

  const pendingCount = payouts.filter(p => p.status === 'PENDING').length;
  const completedCount = payouts.filter(p => p.status === 'COMPLETED').length;
  const failedCount = payouts.filter(p => p.status === 'FAILED').length;
  const totalPaidPaise = payouts.filter(p => p.status === 'COMPLETED').reduce((s, p) => s + p.netAmountPaise, 0);

  const handleProcessSettlement = async (bookingId: string) => {
    setActionLoading(bookingId);
    try {
      await adminApi.processSettlementByBooking(bookingId, token);
      message.success('Settlement processed successfully');
      reload();
    } catch (e: any) {
      message.error(e?.response?.data?.detail || 'Settlement processing failed');
    } finally {
      setActionLoading(null);
    }
  };

  const handlePayHost = async (hostId: string, force = false) => {
    setActionLoading(hostId);
    try {
      const res = await adminApi.batchPayHost(hostId, token, force);
      if (res?.status === 'FAILED') message.error(`Payout failed: ${res.failureReason || 'unknown reason'}`);
      else if (res?.status) message.success(`Payout ${res.status.toLowerCase()}: ${formatPaise(res.netAmountPaise || 0)} to ${hostName(hostId)}`);
      else message.info(res?.message || 'Nothing payable');
      reload();
    } catch (e: any) {
      message.error(e?.response?.data?.error || e?.response?.data?.detail || 'Payout failed');
    } finally {
      setActionLoading(null);
    }
  };

  const handleRetryPayout = async (payoutId: string) => {
    setActionLoading(payoutId);
    try {
      const res = await adminApi.retryPayout(payoutId, token);
      if (res?.status === 'FAILED') message.error(`Retry failed: ${res.failureReason || 'unknown reason'}`);
      else message.success('Payout re-sent to RazorpayX');
      reload();
    } catch (e: any) {
      message.error(e?.response?.data?.error || e?.response?.data?.detail || 'Retry failed');
    } finally {
      setActionLoading(null);
    }
  };

  // ── Cells ──────────────────────────────────────────────────────────────

  const HostCell = ({ id }: { id: string }) => {
    const h = hosts[id];
    return (
      <div style={{ lineHeight: 1.35 }}>
        <Link to={`/hosts/${id}`} style={{ fontWeight: 600 }}>{hostName(id)}</Link>
        {h?.kycStatus && (
          <Tag color={h.kycStatus === 'VERIFIED' ? 'green' : 'orange'} style={{ marginLeft: 6, fontSize: 10 }}>
            KYC {h.kycStatus}
          </Tag>
        )}
        <div style={{ fontSize: 12, color: '#666' }}>
          {[h?.phone, h?.email].filter(Boolean).join(' · ') || <span className="font-mono">{id?.substring(0, 8)}…</span>}
        </div>
      </div>
    );
  };

  const BookingTags = ({ ids }: { ids: string[] }) => {
    if (!ids.length) return <span>-</span>;
    return (
      <Space size={[4, 4]} wrap>
        {ids.map(id => {
          const b = bookings[id];
          const tip = b ? (
            <div style={{ fontSize: 12 }}>
              <div><b>{b.listingTitle || 'Listing'}</b>{b.listingCity ? `, ${b.listingCity}` : ''}</div>
              <div>Guest: {guestName(b) || '-'}{b.guestPhone ? ` (${b.guestPhone})` : ''}</div>
              <div>{fmtDate(b.checkIn)} → {fmtDate(b.checkOut)}{b.nights ? ` · ${b.nights} night${b.nights === 1 ? '' : 's'}` : ''}</div>
              <div>Booking {formatPaise(b.totalAmountPaise || 0)} · host share {formatPaise(b.hostPayoutPaise || 0)}</div>
            </div>
          ) : 'Loading…';
          return (
            <Tooltip key={id} title={tip}>
              <Tag style={{ cursor: 'help' }}>
                <span className="font-mono" style={{ fontSize: 11 }}>{b?.bookingRef || `${id.substring(0, 8)}…`}</span>
                {b?.listingTitle && <span style={{ color: '#888', marginLeft: 4 }}>{b.listingTitle.length > 22 ? `${b.listingTitle.slice(0, 22)}…` : b.listingTitle}</span>}
              </Tag>
            </Tooltip>
          );
        })}
      </Space>
    );
  };

  const BankLine = ({ hostId }: { hostId: string }) => {
    const b = banks[hostId];
    if (!b || b === 'loading') return <Spin size="small" />;
    if (!b.ready) return <Alert type="warning" showIcon style={{ padding: '2px 8px' }} message={`Can't pay yet: ${b.reason}`} />;
    return (
      <span>
        <BankOutlined /> <b>{b.accountName}</b> · A/c {b.accountMasked} · IFSC {b.ifsc}
      </span>
    );
  };

  // Expanded row: where the money goes + every booking it covers
  const Details = ({ hostId, ids }: { hostId: string; ids: string[] }) => {
    useEffect(() => { loadBank(hostId); }, [hostId]);
    const rows = ids.map(id => ({ id, ...(bookings[id] || {}) })) as Booking[];
    const h = hosts[hostId];
    return (
      <div style={{ padding: '4px 8px' }}>
        <Descriptions size="small" column={3} bordered style={{ marginBottom: 12 }}>
          <Descriptions.Item label="Host"><Link to={`/hosts/${hostId}`}>{hostName(hostId)}</Link></Descriptions.Item>
          <Descriptions.Item label="Phone">{h?.phone || '-'}</Descriptions.Item>
          <Descriptions.Item label="Email">{h?.email || '-'}</Descriptions.Item>
          <Descriptions.Item label="KYC">{h?.kycStatus || '-'}</Descriptions.Item>
          <Descriptions.Item label="Plan">{h?.subscriptionTier || '-'}</Descriptions.Item>
          <Descriptions.Item label="Account">{h?.accountStatus || '-'}</Descriptions.Item>
          <Descriptions.Item label="Pays to" span={3}><BankLine hostId={hostId} /></Descriptions.Item>
        </Descriptions>
        <Table<Booking> dataSource={rows} rowKey="id" size="small" pagination={false}
          columns={[
            { title: 'Booking', key: 'ref', render: (_, b) => <span className="font-mono" style={{ fontSize: 12 }}>{b.bookingRef || `${b.id.substring(0, 8)}…`}</span> },
            { title: 'Listing', key: 'listing', render: (_, b) => b.listingTitle ? <>{b.listingTitle}<div style={{ fontSize: 11, color: '#888' }}>{[b.listingType, b.listingCity].filter(Boolean).join(' · ')}</div></> : '-' },
            { title: 'Guest', key: 'guest', render: (_, b) => <>{guestName(b) || '-'}<div style={{ fontSize: 11, color: '#888' }}>{b.guestPhone}</div></> },
            { title: 'Stay', key: 'stay', render: (_, b) => b.checkIn ? <>{fmtDate(b.checkIn)} → {fmtDate(b.checkOut)}<div style={{ fontSize: 11, color: '#888' }}>{b.nights ? `${b.nights} night${b.nights === 1 ? '' : 's'}` : ''}</div></> : '-' },
            { title: 'Booking total', key: 'total', render: (_, b) => b.totalAmountPaise != null ? formatPaise(b.totalAmountPaise) : '-' },
            { title: 'Host share', key: 'share', render: (_, b) => b.hostPayoutPaise != null ? <b>{formatPaise(b.hostPayoutPaise)}</b> : '-' },
            { title: 'Status', key: 'status', render: (_, b) => b.status ? <Tag>{b.status}</Tag> : '-' },
          ]} />
      </div>
    );
  };

  const payConfirm = (hostId: string, total: number, ids: string[], force: boolean) => (
    <div style={{ maxWidth: 360 }}>
      <div>Send <b>{formatPaise(total)}</b> to <b>{hostName(hostId)}</b>?</div>
      <div style={{ fontSize: 12, color: '#666', margin: '4px 0' }}>
        For {ids.length} booking{ids.length === 1 ? '' : 's'}: {ids.map(i => bookings[i]?.bookingRef || i.substring(0, 8)).join(', ')}
      </div>
      <div style={{ fontSize: 12 }}><BankLine hostId={hostId} /></div>
      <div style={{ fontSize: 12, color: '#cf1322', marginTop: 4 }}>
        {force ? 'Skips the dispute window. ' : ''}This is a real bank transfer and cannot be undone.
      </div>
    </div>
  );

  // ── Columns ────────────────────────────────────────────────────────────

  const eligibleColumns = [
    { title: 'Host', key: 'host', render: (_: any, r: EligibleHost) => <HostCell id={r.hostId} /> },
    { title: 'Bookings', key: 'bookings', render: (_: any, r: EligibleHost) => <BookingTags ids={r.bookingIds || []} /> },
    { title: 'Total to pay', dataIndex: 'totalPaise', key: 'total',
      render: (v: number) => <strong>{formatPaise(v || 0)}</strong> },
    { title: 'Action', key: 'action', width: 140,
      render: (_: any, r: EligibleHost) => (
        <Popconfirm
          title="Pay host"
          description={payConfirm(r.hostId, r.totalPaise, r.bookingIds || [], false)}
          onOpenChange={open => open && loadBank(r.hostId)}
          okText="Yes, pay host" okButtonProps={{ danger: true }}
          onConfirm={() => handlePayHost(r.hostId)}>
          <Button size="small" type="primary" loading={actionLoading === r.hostId}>Pay host</Button>
        </Popconfirm>
      ) },
  ];

  const upcomingColumns = [
    { title: 'Host', key: 'host', render: (_: any, r: UpcomingHost) => <HostCell id={r.hostId} /> },
    { title: 'Bookings', key: 'bookings', render: (_: any, r: UpcomingHost) => <BookingTags ids={r.bookingIds || []} /> },
    { title: 'Total', dataIndex: 'totalPaise', key: 'total',
      render: (v: number) => <strong>{formatPaise(v || 0)}</strong> },
    { title: 'Normally payable from', dataIndex: 'eligibleAt', key: 'eligibleAt',
      render: (d: string | null) => d ? new Date(d).toLocaleString('en-IN') : 'Unknown (checkout not found)' },
    { title: 'Action', key: 'action', width: 140,
      render: (_: any, r: UpcomingHost) => (
        <Popconfirm
          title="Force pay before the dispute window ends"
          description={payConfirm(r.hostId, r.totalPaise, r.bookingIds || [], true)}
          onOpenChange={open => open && loadBank(r.hostId)}
          okText="Yes, force pay" okButtonProps={{ danger: true }}
          onConfirm={() => handlePayHost(r.hostId, true)}>
          <Button size="small" danger loading={actionLoading === r.hostId}>Force pay</Button>
        </Popconfirm>
      ) },
  ];

  const columns = [
    { title: 'Host', key: 'host', width: 220, render: (_: any, r: Payout) => <HostCell id={r.hostId} /> },
    { title: 'Bookings', key: 'booking', width: 260, render: (_: any, r: Payout) => <BookingTags ids={bookingIdsOf(r)} /> },
    { title: 'Amount', dataIndex: 'amountPaise', key: 'amount',
      render: (v: number) => formatPaise(v || 0) },
    { title: 'TDS', dataIndex: 'tdsPaise', key: 'tds',
      render: (v: number) => v ? formatPaise(v) : '-' },
    { title: 'Net Payout', dataIndex: 'netAmountPaise', key: 'net',
      render: (v: number) => <strong>{formatPaise(v || 0)}</strong> },
    { title: 'Status', dataIndex: 'status', key: 'status',
      render: (s: string, r: Payout) => (
        <>
          <Tag color={s === 'COMPLETED' ? 'green' : s === 'PENDING' ? 'gold' : s === 'PROCESSING' ? 'blue' : 'red'}>{s}</Tag>
          {r.retryCount ? <div style={{ fontSize: 11, color: '#888' }}>{r.retryCount} attempt{r.retryCount === 1 ? '' : 's'}</div> : null}
        </>
      ) },
    { title: 'Date', key: 'date',
      render: (_: any, r: Payout) => (
        <>
          {fmtDate(r.initiatedAt || r.createdAt)}
          {r.completedAt && <div style={{ fontSize: 11, color: '#52c41a' }}>paid {fmtDate(r.completedAt)}</div>}
        </>
      ) },
    { title: 'UTR / Ref', key: 'utr',
      render: (_: any, r: Payout) => r.utr || r.razorpayPayoutId
        ? <span className="font-mono" style={{ fontSize: 12 }}>{r.utr || r.razorpayPayoutId}</span> : '-' },
    { title: 'Failure Reason', dataIndex: 'failureReason', key: 'failure',
      render: (r: string) => r ? <span style={{ color: '#ff4d4f', fontSize: 12 }}>{r}</span> : '-' },
    {
      title: 'Action', key: 'action', width: 110,
      render: (_: any, r: Payout) => {
        if (r.status === 'PENDING' && r.bookingId) return (
          <Popconfirm title={`Process the settlement for ${hostName(r.hostId)} manually?`} okText="Yes, Process"
            onConfirm={() => handleProcessSettlement(r.bookingId)}>
            <Button size="small" type="primary" loading={actionLoading === r.bookingId}>
              Settle
            </Button>
          </Popconfirm>
        );
        if (r.status === 'FAILED' || r.status === 'REVERSED') return (
          <Popconfirm title={`Retry the ${formatPaise(r.netAmountPaise || 0)} payout to ${hostName(r.hostId)}?`} okText="Yes, Retry"
            onOpenChange={open => open && loadBank(r.hostId)}
            description={<div style={{ fontSize: 12 }}><BankLine hostId={r.hostId} /></div>}
            onConfirm={() => handleRetryPayout(r.id)}>
            <Button size="small" danger loading={actionLoading === r.id}>
              Retry
            </Button>
          </Popconfirm>
        );
        return null;
      },
    },
  ];

  const expandHost = (hostId: string, ids: string[]) => <Details hostId={hostId} ids={ids} />;

  const hostCount = useMemo(() => new Set(payouts.map(p => p.hostId)).size, [payouts]);

  return (
    <div>
      <Row align="middle" justify="space-between" style={{ marginBottom: 24 }}>
        <h2 style={{ margin: 0 }}>Host Payouts</h2>
        <Input.Search allowClear placeholder="Search host, phone, booking ref, listing, guest or UTR"
          style={{ width: 420 }} value={query} onChange={e => setQuery(e.target.value)} />
      </Row>

      <Row gutter={16} style={{ marginBottom: 24 }}>
        <Col span={6}>
          <Card>
            <Statistic title={`Total Paid Out (${hostCount} host${hostCount === 1 ? '' : 's'})`} value={totalPaidPaise}
              prefix={<BankOutlined />} formatter={(v) => formatPaise(Number(v))} />
          </Card>
        </Col>
        <Col span={6}>
          <Card>
            <Statistic title="Pending" value={pendingCount}
              prefix={<ClockCircleOutlined />} valueStyle={{ color: '#faad14' }} />
          </Card>
        </Col>
        <Col span={6}>
          <Card>
            <Statistic title="Completed" value={completedCount}
              prefix={<CheckCircleOutlined />} valueStyle={{ color: '#52c41a' }} />
          </Card>
        </Col>
        <Col span={6}>
          <Card>
            <Statistic title="Failed" value={failedCount}
              prefix={<ExclamationCircleOutlined />} valueStyle={{ color: '#ff4d4f' }} />
          </Card>
        </Col>
      </Row>

      <Card title={`Ready to pay (${eligibleShown.length})`} size="small" style={{ marginBottom: 24 }}
        extra={<span style={{ fontSize: 12, color: '#888' }}>Settled, checked out and past the dispute window · expand a row for bank + booking details</span>}>
        <Table dataSource={eligibleShown} columns={eligibleColumns} rowKey="hostId" size="small"
          expandable={{ expandedRowRender: r => expandHost(r.hostId, r.bookingIds || []) }}
          pagination={false} locale={{ emptyText: 'No payouts are due right now' }} />
      </Card>

      <Card title={`Settled, not yet due (${upcomingShown.length})`} size="small" style={{ marginBottom: 24 }}
        extra={<span style={{ fontSize: 12, color: '#888' }}>Still inside checkout + dispute window; force pay overrides</span>}>
        <Table dataSource={upcomingShown} columns={upcomingColumns} rowKey="hostId" size="small"
          expandable={{ expandedRowRender: r => expandHost(r.hostId, r.bookingIds || []) }}
          pagination={false} locale={{ emptyText: 'Nothing waiting' }} />
      </Card>

      <Tabs activeKey={activeTab} onChange={setActiveTab}
        items={[
          { key: 'ALL', label: `All (${payouts.length})` },
          { key: 'PENDING', label: `Pending (${pendingCount})` },
          { key: 'PROCESSING', label: `Processing (${payouts.filter(p => p.status === 'PROCESSING').length})` },
          { key: 'COMPLETED', label: `Completed (${completedCount})` },
          { key: 'FAILED', label: `Failed (${failedCount})` },
        ]}
      />

      <Table
        dataSource={filtered}
        columns={columns}
        rowKey="id"
        loading={loading}
        expandable={{ expandedRowRender: r => expandHost(r.hostId, bookingIdsOf(r)) }}
        pagination={{ pageSize: 20, showSizeChanger: true }}
        locale={{ emptyText: query ? 'No payouts match your search' : 'No payouts yet' }}
        scroll={{ x: 1400 }}
      />
    </div>
  );
}
