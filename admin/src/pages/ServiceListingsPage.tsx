import { useEffect, useMemo, useState } from 'react';
import {
  Table, Tag, Typography, Button, Modal, Form, Input, message, Space,
  Drawer, Descriptions, Image, Empty, Tabs, Popconfirm,
} from 'antd';
import { CheckOutlined, CloseOutlined, EyeOutlined, StopOutlined, RedoOutlined } from '@ant-design/icons';
import type { ColumnsType } from 'antd/es/table';
import { adminApi, type UserContact } from '../lib/api';
import PartnerAgreementStatus from '../components/PartnerAgreementStatus';
import { PrivateImage, PrivateLink, PrivateVideo } from '../components/PrivateMedia';

const { Title, Text, Paragraph } = Typography;

type ListingRow = {
  id: string;
  vendorUserId: string;
  serviceType: string;
  businessName: string;
  vendorSlug: string;
  heroImageUrl?: string;
  tagline?: string;
  aboutMd?: string;
  status: 'DRAFT' | 'PENDING_REVIEW' | 'VERIFIED' | 'PAUSED' | 'SUSPENDED';
  rejectionReason?: string;
  cities?: string[];
  homeCity?: string;
  pricingPattern?: string;
  trustTier?: string;
  avgRating?: number;
  ratingCount?: number;
  completedBookingsCount?: number;
  hasPendingChanges?: boolean;
  pendingChanges?: string;
  pendingChangesSubmittedAt?: string;
  createdAt?: string;
};

/** A row of the admin KYC review queue (GET /services/admin/kyc-documents). */
type QueueDocRow = {
  id: string;
  listingId: string;
  vendorUserId: string;
  businessName: string;
  vendorSlug: string;
  serviceType: string;
  listingStatus: string;
  documentType: string;
  documentUrl: string;
  documentNumber?: string;
  verificationStatus: string;
  rejectionReason?: string;
  uploadedAt?: string;
  checkOutcome?: string;
  checkProvider?: string;
  checkMessage?: string;
};

type KycDocRow = {
  id: string;
  documentType: string;
  documentUrl: string;
  documentNumber?: string;
  verificationStatus: 'PENDING' | 'VERIFIED' | 'REJECTED';
  expiresAt?: string;
  checkOutcome?: string;
  checkProvider?: string;
  checkMessage?: string;
  rejectionReason?: string;
  uploadedAt: string;
};

type BankRow = {
  vendorUserId: string;
  accountHolderName: string;
  method?: 'BANK' | 'UPI';
  upiId?: string;
  accountNumber?: string;
  ifsc?: string;
  bankName?: string;
  branch?: string;
  proofUrl: string;
  status: 'PENDING' | 'VERIFIED' | 'REJECTED';
  rejectionReason?: string;
  verifiedAt?: string;
  updatedAt?: string;
};

type ItemRow = {
  id: string;
  title: string;
  heroPhotoUrl?: string;
  photos?: string[] | null;
  descriptionMd?: string;
  basePricePaise?: number;
  status?: string;
};

const STATUS_TABS = [
  { key: 'PENDING_REVIEW',  label: 'Pending Review',  color: 'orange' },
  { key: 'PENDING_CHANGES', label: 'Pending Changes', color: 'magenta' },
  { key: 'KYC_DOCS',        label: 'Documents to review', color: 'purple' },
  { key: 'VERIFIED',        label: 'Verified',        color: 'green' },
  { key: 'PAUSED',          label: 'Paused',          color: 'gold' },
  { key: 'SUSPENDED',       label: 'Suspended',       color: 'red' },
  { key: 'DRAFT',           label: 'Drafts',          color: 'default' },
];

const SERVICE_TYPE_ICON: Record<string, string> = {
  CAKE_DESIGNER: '🎂',
  SINGER: '🎤',
  PANDIT: '🪔',
  DECORATOR: '🌸',
  STAFF_HIRE: '🧑‍🍳',
  COOK: '👨‍🍳',
  APPLIANCE_RENTAL: '🍳',
  DRIVER_HIRE: '🚗',
  VENUE: '🏛️',
  TENT_HOUSE: '⛺',
  PHOTOGRAPHER: '📷',
  DJ: '🎧',
  MEHENDI: '🌿',
  MAKEUP_ARTIST: '💄',
  CARPENTER: '🪚',
  INTERIOR_DESIGNER: '🛋️',
};

const TRUST_TIER_COLOR: Record<string, string> = {
  LISTED: 'default',
  SAFAR_VERIFIED: 'blue',
  TOP_RATED: 'gold',
};

/** Result of the automatic PAN / driving licence check made at upload. */
function AutoCheck({ outcome, provider, message }: { outcome?: string; provider?: string; message?: string }) {
  if (!outcome) return <>—</>;
  const color = outcome === 'VALID' ? (message ? 'gold' : provider === 'sandbox' ? 'orange' : 'green')
    : outcome === 'INVALID' ? 'red' : 'default';
  const label = outcome === 'VALID' ? (provider === 'sandbox' ? 'Test check passed' : 'Checked')
    : outcome === 'SKIPPED' ? 'Not checked' : outcome === 'UNAVAILABLE' ? 'Check failed to run' : outcome;
  return (
    <span>
      <Tag color={color}>{label}</Tag>
      {message && <div style={{ fontSize: 11, color: '#6b7280' }}>{message}</div>}
    </span>
  );
}

/** Listing owner's account: name, phone (tap to call / WhatsApp), email. */
function CreatorCell({ c, full }: { c?: UserContact; full?: boolean }) {
  if (!c) return <Text type="secondary" style={{ fontSize: 12 }}>Loading…</Text>;
  if (!c.name && !c.phone && !c.email) return <Text type="secondary" style={{ fontSize: 12 }}>No profile found</Text>;
  const wa = c.phone ? c.phone.replace(/\D/g, '') : '';
  return (
    <div style={{ fontSize: 12, lineHeight: 1.5 }}>
      {c.name && <div style={{ fontWeight: 600 }}>{c.name}</div>}
      {c.phone && (
        <div>
          <a href={`tel:${c.phone}`}>{c.phone}</a>
          {wa && <> · <a href={`https://wa.me/${wa}`} target="_blank" rel="noopener noreferrer">WhatsApp</a></>}
        </div>
      )}
      {c.email && <div><a href={`mailto:${c.email}`}>{c.email}</a></div>}
      {full && <Text type="secondary" style={{ fontSize: 11 }}>Account {c.accountStatus || 'ACTIVE'}{c.role ? ` · ${c.role}` : ''} · id {c.userId}</Text>}
    </div>
  );
}

export default function ServiceListingsPage() {
  const token = localStorage.getItem('admin_token') ?? '';
  const [tab, setTab] = useState<string>('PENDING_REVIEW');
  const [rows, setRows] = useState<ListingRow[]>([]);
  const [loading, setLoading] = useState(true);
  // Who created each listing (vendor's account): userId → name / phone / email.
  const [contacts, setContacts] = useState<Record<string, UserContact>>({});
  const [search, setSearch] = useState('');

  useEffect(() => {
    const missing = Array.from(new Set(rows.map(r => r.vendorUserId).filter(id => id && !contacts[id])));
    if (!missing.length) return;
    adminApi.getUserContacts(missing, token)
      .then(list => setContacts(prev => {
        const next = { ...prev };
        for (const c of list || []) next[c.userId] = c;
        // ids with no profile: remember them so we don't ask again
        for (const id of missing) if (!next[id]) next[id] = { userId: id };
        return next;
      }))
      .catch(() => {});
  }, [rows]); // eslint-disable-line react-hooks/exhaustive-deps

  const shownRows = useMemo(() => {
    const q = search.trim().toLowerCase();
    if (!q) return rows;
    const digits = q.replace(/\D/g, '');
    return rows.filter(r => {
      const c = contacts[r.vendorUserId];
      return [r.businessName, r.vendorSlug, r.homeCity, c?.name, c?.email].some(v => v && v.toLowerCase().includes(q))
        || (digits.length >= 3 && !!c?.phone && c.phone.replace(/\D/g, '').includes(digits));
    });
  }, [rows, contacts, search]);

  const [drawerOpen, setDrawerOpen] = useState(false);
  const [active, setActive] = useState<ListingRow | null>(null);
  const [activeKyc, setActiveKyc] = useState<KycDocRow[]>([]);
  const [activeItems, setActiveItems] = useState<ItemRow[]>([]);
  // undefined = loading, null = vendor hasn't added bank details
  const [activeBank, setActiveBank] = useState<BankRow | null | undefined>(undefined);
  const [bankRejectOpen, setBankRejectOpen] = useState(false);
  const [bankRejectReason, setBankRejectReason] = useState('');
  const [bankBusy, setBankBusy] = useState(false);

  const [rejectOpen, setRejectOpen] = useState(false);
  const [rejectReason, setRejectReason] = useState('');
  const [rejectMode, setRejectMode] = useState<'reject' | 'suspend'>('reject');

  // Individual KYC documents: the review queue + verify / reject
  const [queueDocs, setQueueDocs] = useState<QueueDocRow[]>([]);
  const [docReject, setDocReject] = useState<{ id: string; label: string } | null>(null);
  const [docRejectReason, setDocRejectReason] = useState('');
  const [docBusy, setDocBusy] = useState(false);

  async function verifyDoc(id: string) {
    setDocBusy(true);
    try {
      await adminApi.verifyKycDocument(id, token);
      message.success('Document verified');
      afterDocChange();
    } catch (err: any) {
      message.error(err?.response?.data?.detail || 'Verify failed');
    } finally {
      setDocBusy(false);
    }
  }

  async function submitDocReject() {
    if (!docReject) return;
    if (!docRejectReason.trim()) { message.warning('Reason required'); return; }
    setDocBusy(true);
    try {
      await adminApi.rejectKycDocument(docReject.id, docRejectReason.trim(), token);
      message.success('Document rejected — the vendor will be asked to upload a new one');
      setDocReject(null);
      setDocRejectReason('');
      afterDocChange();
    } catch (err: any) {
      message.error(err?.response?.data?.detail || 'Reject failed');
    } finally {
      setDocBusy(false);
    }
  }

  function afterDocChange() {
    if (tab === 'KYC_DOCS') load();
    if (drawerOpen && active) {
      adminApi.listServiceListingKyc(active.id, token).then(d => setActiveKyc(d || [])).catch(() => {});
    }
  }

  async function load() {
    setLoading(true);
    if (tab === 'KYC_DOCS') {
      try {
        setQueueDocs((await adminApi.listKycReviewQueue(token)) || []);
      } catch (err: any) {
        message.error(err?.response?.data?.detail || 'Failed to load documents');
      } finally {
        setLoading(false);
      }
      return;
    }
    try {
      const data = tab === 'PENDING_CHANGES'
        ? await adminApi.listPendingChanges(token)
        : await adminApi.listServiceListings(token, tab);
      setRows(data || []);
    } catch (err: any) {
      console.error(err);
      message.error(err?.response?.data?.detail || 'Failed to load listings');
    } finally {
      setLoading(false);
    }
  }

  async function approveChanges(row: ListingRow) {
    try {
      await adminApi.approvePendingChanges(row.id, token);
      message.success(`Pending changes applied to ${row.businessName}`);
      setDrawerOpen(false);
      load();
    } catch (err: any) {
      message.error(err?.response?.data?.detail || 'Approve failed');
    }
  }

  async function rejectChanges(row: ListingRow) {
    try {
      await adminApi.rejectPendingChanges(row.id, token);
      message.success(`Pending changes rejected for ${row.businessName} (listing unchanged)`);
      setDrawerOpen(false);
      load();
    } catch (err: any) {
      message.error(err?.response?.data?.detail || 'Reject failed');
    }
  }

  useEffect(() => { load(); /* eslint-disable-next-line */ }, [tab]);

  async function openDetail(row: ListingRow) {
    setActive(row);
    setDrawerOpen(true);
    setActiveKyc([]);
    setActiveItems([]);
    setActiveBank(undefined);
    const [docs, items, bank] = await Promise.allSettled([
      adminApi.listServiceListingKyc(row.id, token),
      adminApi.listServiceListingItems(row.id, token),
      adminApi.getVendorBankAccount(row.vendorUserId, token),
    ]);
    // Non-fatal — show drawer anyway
    if (docs.status === 'fulfilled') setActiveKyc(docs.value || []);
    if (items.status === 'fulfilled') setActiveItems(items.value || []);
    setActiveBank(bank.status === 'fulfilled' ? (bank.value ?? null) : null);
  }

  async function verifyBank() {
    if (!active) return;
    setBankBusy(true);
    try {
      setActiveBank(await adminApi.verifyVendorBankAccount(active.vendorUserId, token));
      message.success('Payout details verified');
    } catch (err: any) {
      message.error(err?.response?.data?.detail || 'Verify failed');
    } finally {
      setBankBusy(false);
    }
  }

  async function rejectBank() {
    if (!active) return;
    if (!bankRejectReason.trim()) { message.warning('Reason required'); return; }
    setBankBusy(true);
    try {
      setActiveBank(await adminApi.rejectVendorBankAccount(active.vendorUserId, bankRejectReason.trim(), token));
      message.success('Payout details rejected — vendor will be asked to fix them');
      setBankRejectOpen(false);
      setBankRejectReason('');
    } catch (err: any) {
      message.error(err?.response?.data?.detail || 'Reject failed');
    } finally {
      setBankBusy(false);
    }
  }

  async function approve(row: ListingRow) {
    try {
      await adminApi.approveServiceListing(row.id, token);
      message.success(`Approved ${row.businessName}`);
      setDrawerOpen(false);
      load();
    } catch (err: any) {
      message.error(err?.response?.data?.detail || 'Approval failed');
    }
  }

  async function submitReject() {
    if (!active) return;
    if (!rejectReason.trim()) { message.warning('Reason required'); return; }
    try {
      if (rejectMode === 'reject') {
        await adminApi.rejectServiceListing(active.id, rejectReason.trim(), token);
        message.success('Sent back to vendor as DRAFT');
      } else {
        await adminApi.suspendServiceListing(active.id, rejectReason.trim(), token);
        message.success('Listing suspended');
      }
      setRejectOpen(false);
      setRejectReason('');
      setDrawerOpen(false);
      load();
    } catch (err: any) {
      message.error(err?.response?.data?.detail || 'Action failed');
    }
  }

  async function restore(row: ListingRow) {
    try {
      await adminApi.restoreServiceListing(row.id, token);
      message.success(`${row.businessName} restored to DRAFT`);
      load();
    } catch (err: any) {
      message.error(err?.response?.data?.detail || 'Restore failed');
    }
  }

  const columns: ColumnsType<ListingRow> = useMemo(() => [
    {
      title: 'Vendor', dataIndex: 'businessName', key: 'businessName',
      render: (name: string, row) => (
        <Space>
          <span style={{ fontSize: 18 }}>{SERVICE_TYPE_ICON[row.serviceType] ?? '•'}</span>
          <div>
            <div style={{ fontWeight: 600 }}>{name}</div>
            <Text type="secondary" style={{ fontSize: 11 }}>/{row.vendorSlug}</Text>
          </div>
        </Space>
      ),
    },
    {
      title: 'Created by', key: 'createdBy',
      render: (_: unknown, row) => <CreatorCell c={contacts[row.vendorUserId]} />,
    },
    { title: 'Type', dataIndex: 'serviceType', key: 'serviceType',
      render: (t: string) => <Tag>{t}</Tag>,
      filters: Object.keys(SERVICE_TYPE_ICON).map(k => ({ text: k, value: k })),
      onFilter: (v, row) => row.serviceType === v,
    },
    { title: 'City', dataIndex: 'homeCity', key: 'homeCity', render: (c: string) => c || '—' },
    { title: 'Pricing', dataIndex: 'pricingPattern', key: 'pricingPattern',
      render: (p: string) => p ? <Tag color="purple">{p}</Tag> : '—' },
    {
      title: 'Trust', dataIndex: 'trustTier', key: 'trustTier',
      render: (tier: string, row) => (
        <Space size={4}>
          <Tag color={TRUST_TIER_COLOR[tier] ?? 'default'}>{tier ?? 'LISTED'}</Tag>
          {row.ratingCount && row.ratingCount > 0 ? (
            <Text type="secondary" style={{ fontSize: 11 }}>★{row.avgRating?.toFixed(1)} ({row.ratingCount})</Text>
          ) : null}
        </Space>
      ),
    },
    {
      title: 'Submitted', dataIndex: 'createdAt', key: 'createdAt',
      render: (iso?: string) => iso ? new Date(iso).toLocaleString('en-IN', { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' }) : '—',
      sorter: (a, b) => (new Date(a.createdAt ?? 0).getTime() - new Date(b.createdAt ?? 0).getTime()),
    },
    {
      title: 'Actions', key: 'actions',
      render: (_, row) => (
        <Space>
          <Button type="link" icon={<EyeOutlined />} onClick={() => openDetail(row)}>Review</Button>
          {row.status === 'PENDING_REVIEW' && (
            <Popconfirm title={`Approve ${row.businessName}?`} okText="Approve" onConfirm={() => approve(row)}>
              <Button type="primary" size="small" icon={<CheckOutlined />}>Approve</Button>
            </Popconfirm>
          )}
          {row.status === 'SUSPENDED' && (
            <Popconfirm title="Restore to DRAFT?" okText="Restore" onConfirm={() => restore(row)}>
              <Button size="small" icon={<RedoOutlined />}>Restore</Button>
            </Popconfirm>
          )}
        </Space>
      ),
    },
  ], [contacts]); // eslint-disable-line react-hooks/exhaustive-deps

  return (
    <div>
      <Title level={3}>Service Listings — Admin Queue</Title>
      <Paragraph type="secondary">
        Vendors (cake / singer / pandit / decor / staff) self-onboard via{' '}
        <Text code>/vendor/onboard/{'{type}'}</Text> on safar-web. Review the queue and click Approve / Reject.
        KYC gate enforces FSSAI / police-verification / lineage-proof at submit time, so reject only when
        documents look suspicious or business details are incorrect.
      </Paragraph>

      <Tabs
        activeKey={tab}
        onChange={setTab}
        items={STATUS_TABS.map(s => ({
          key: s.key,
          label: <span><Tag color={s.color}>{s.label}</Tag></span>,
        }))}
      />

      {tab === 'KYC_DOCS' ? (
        <>
          <Paragraph type="secondary">
            Documents uploaded on listings that were already submitted or are live — e.g. a face video
            recorded later, or a new copy after you rejected one. Drafts aren't shown until the vendor submits.
          </Paragraph>
          <Table
            rowKey="id"
            loading={loading}
            dataSource={queueDocs}
            size="middle"
            locale={{ emptyText: <Empty description="No documents waiting for review" /> }}
            columns={[
              {
                title: 'Vendor', key: 'vendor',
                render: (_, d: QueueDocRow) => (
                  <Space>
                    <span style={{ fontSize: 18 }}>{SERVICE_TYPE_ICON[d.serviceType] ?? '•'}</span>
                    <div>
                      <div style={{ fontWeight: 600 }}>{d.businessName}</div>
                      <Text type="secondary" style={{ fontSize: 11 }}>/{d.vendorSlug} · <Tag style={{ fontSize: 10 }}>{d.listingStatus}</Tag></Text>
                    </div>
                  </Space>
                ),
              },
              { title: 'Document', dataIndex: 'documentType', key: 'documentType', render: (t: string) => <Tag>{t}</Tag> },
              { title: 'Number / code', dataIndex: 'documentNumber', key: 'documentNumber', render: (n?: string) => n || '—' },
              { title: 'Auto check', key: 'autoCheck', render: (_: unknown, d: any) => <AutoCheck outcome={d.checkOutcome} provider={d.checkProvider} message={d.checkMessage} /> },
              {
                title: 'Uploaded', dataIndex: 'uploadedAt', key: 'uploadedAt',
                render: (iso?: string) => iso ? new Date(iso).toLocaleString('en-IN', { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' }) : '—',
              },
              {
                title: 'View', key: 'view',
                render: (_, d: QueueDocRow) => d.documentType === 'FACE_VIDEO' ? (
                  <div>
                    <PrivateVideo src={d.documentUrl} controls playsInline
                      style={{ width: 200, maxHeight: 140, borderRadius: 6, background: '#000' }} />
                    <div style={{ fontSize: 11, color: '#6b7280' }}>Must say code {d.documentNumber || '—'}, match ID photo</div>
                  </div>
                ) : (
                  <PrivateLink href={d.documentUrl} target="_blank" rel="noreferrer">Open</PrivateLink>
                ),
              },
              {
                title: 'Actions', key: 'actions',
                render: (_, d: QueueDocRow) => (
                  <Space>
                    <Popconfirm title="Document is genuine and matches the vendor?" okText="Verify" onConfirm={() => verifyDoc(d.id)}>
                      <Button type="primary" size="small" icon={<CheckOutlined />} loading={docBusy}>Verify</Button>
                    </Popconfirm>
                    <Button size="small" danger icon={<CloseOutlined />} disabled={docBusy}
                      onClick={() => setDocReject({ id: d.id, label: `${d.documentType} — ${d.businessName}` })}>Reject</Button>
                  </Space>
                ),
              },
            ]}
          />
        </>
      ) : (
      <>
      <Input.Search allowClear placeholder="Search by vendor, owner name, phone or email"
        value={search} onChange={e => setSearch(e.target.value)} style={{ maxWidth: 420, marginBottom: 12 }} />
      <Table
        rowKey="id"
        loading={loading}
        dataSource={shownRows}
        columns={columns}
        size="middle"
        locale={{ emptyText: <Empty description={`No ${tab.replace('_',' ').toLowerCase()} listings`} /> }}
      />
      </>
      )}

      <Drawer
        title={active?.businessName}
        open={drawerOpen}
        onClose={() => setDrawerOpen(false)}
        width={620}
        extra={
          active?.hasPendingChanges ? (
            <Space>
              <Button type="primary" icon={<CheckOutlined />} onClick={() => active && approveChanges(active)}>
                Approve changes
              </Button>
              <Button danger icon={<CloseOutlined />} onClick={() => active && rejectChanges(active)}>
                Reject changes
              </Button>
            </Space>
          ) : active?.status === 'PENDING_REVIEW' ? (
            <Space>
              <Button type="primary" icon={<CheckOutlined />} onClick={() => active && approve(active)}>
                Approve
              </Button>
              <Button danger icon={<CloseOutlined />} onClick={() => { setRejectMode('reject'); setRejectOpen(true); }}>
                Reject
              </Button>
            </Space>
          ) : null
        }
      >
        {active && (
          <>
            {active.heroImageUrl && (
              <Image src={active.heroImageUrl} alt={active.businessName} style={{ borderRadius: 12, marginBottom: 16, maxHeight: 240, objectFit: 'cover' }} />
            )}

            <Descriptions bordered column={1} size="small" style={{ marginBottom: 16 }}>
              <Descriptions.Item label="Service type">
                <Space>
                  <span style={{ fontSize: 16 }}>{SERVICE_TYPE_ICON[active.serviceType]}</span>
                  <Tag>{active.serviceType}</Tag>
                </Space>
              </Descriptions.Item>
              <Descriptions.Item label="Created by"><CreatorCell c={contacts[active.vendorUserId]} full /></Descriptions.Item>
              <Descriptions.Item label="Slug">/{active.vendorSlug}</Descriptions.Item>
              {active.tagline && <Descriptions.Item label="Tagline">{active.tagline}</Descriptions.Item>}
              <Descriptions.Item label="Status">
                <Tag color={STATUS_TABS.find(s => s.key === active.status)?.color}>{active.status}</Tag>
              </Descriptions.Item>
              {active.homeCity && <Descriptions.Item label="Home city">{active.homeCity}</Descriptions.Item>}
              {active.cities && active.cities.length > 0 && (
                <Descriptions.Item label="Coverage">{active.cities.join(', ')}</Descriptions.Item>
              )}
              {active.pricingPattern && <Descriptions.Item label="Pricing pattern">{active.pricingPattern}</Descriptions.Item>}
              {active.rejectionReason && (
                <Descriptions.Item label="Last rejection reason">{active.rejectionReason}</Descriptions.Item>
              )}
            </Descriptions>

            {active.aboutMd && (
              <>
                <Title level={5}>About</Title>
                <Paragraph style={{ whiteSpace: 'pre-wrap' }}>{active.aboutMd}</Paragraph>
              </>
            )}

            {/* Pending changes diff (post-VERIFIED re-review) */}
            {active.hasPendingChanges && active.pendingChanges && (() => {
              let parsed: Record<string, any> = {};
              try { parsed = JSON.parse(active.pendingChanges); } catch { /* ignore */ }
              return (
                <div style={{ marginBottom: 24, padding: 16, background: '#fff0f6', border: '1px solid #ffadd2', borderRadius: 12 }}>
                  <Title level={5} style={{ marginTop: 0, color: '#c41d7f' }}>
                    🔄 Pending material changes — vendor submitted{' '}
                    {active.pendingChangesSubmittedAt && new Date(active.pendingChangesSubmittedAt).toLocaleString('en-IN')}
                  </Title>
                  <Paragraph type="secondary" style={{ fontSize: 12 }}>
                    Listing is still LIVE with current values. Approve to apply the changes; reject to keep current values and discard.
                  </Paragraph>
                  <Descriptions bordered column={1} size="small">
                    {Object.entries(parsed).map(([key, val]) => (
                      <Descriptions.Item key={key} label={key}>
                        <div style={{ fontSize: 12 }}>
                          <div style={{ color: '#999', textDecoration: 'line-through' }}>
                            current: {String((active as any)[key] ?? '—')}
                          </div>
                          <div style={{ color: '#c41d7f', fontWeight: 500 }}>
                            new: {typeof val === 'object' ? JSON.stringify(val) : String(val)}
                          </div>
                        </div>
                      </Descriptions.Item>
                    ))}
                  </Descriptions>
                </div>
              );
            })()}

            <Title level={5}>Items ({activeItems.length})</Title>
            {activeItems.length === 0 ? (
              <Empty description="No items added" image={Empty.PRESENTED_IMAGE_SIMPLE} style={{ marginBottom: 24 }} />
            ) : (
              <div style={{ marginBottom: 24 }}>
                {activeItems.map(item => {
                  const pics = [item.heroPhotoUrl, ...(item.photos ?? [])].filter((u): u is string => !!u);
                  return (
                    <div key={item.id} style={{ padding: 12, border: '1px solid #f0f0f0', borderRadius: 12, marginBottom: 12 }}>
                      <Space style={{ width: '100%', justifyContent: 'space-between' }}>
                        <Text strong>{item.title}</Text>
                        <Space size={4}>
                          {item.basePricePaise != null && <Tag color="purple">₹{(item.basePricePaise / 100).toLocaleString('en-IN')}</Tag>}
                          {item.status && <Tag>{item.status}</Tag>}
                        </Space>
                      </Space>
                      {item.descriptionMd && (
                        <Paragraph type="secondary" style={{ fontSize: 12, margin: '4px 0 8px', whiteSpace: 'pre-wrap' }}>{item.descriptionMd}</Paragraph>
                      )}
                      {pics.length === 0 ? (
                        <Text type="secondary" style={{ fontSize: 12 }}>No photos</Text>
                      ) : (
                        <Image.PreviewGroup>
                          <Space wrap>
                            {pics.map(src => (
                              <Image key={src} src={src} width={120} height={90} style={{ objectFit: 'cover', borderRadius: 8 }} />
                            ))}
                          </Space>
                        </Image.PreviewGroup>
                      )}
                    </div>
                  );
                })}
              </div>
            )}

            <Title level={5}>KYC documents</Title>
            {activeKyc.length === 0 ? (
              <Empty description="No KYC documents uploaded" image={Empty.PRESENTED_IMAGE_SIMPLE} />
            ) : (
              <Table
                rowKey="id"
                size="small"
                pagination={false}
                dataSource={activeKyc}
                columns={[
                  { title: 'Type', dataIndex: 'documentType', key: 'documentType', render: (t: string) => <Tag>{t}</Tag> },
                  { title: 'Number', dataIndex: 'documentNumber', key: 'documentNumber', render: (n?: string) => n || '—' },
                  { title: 'Auto check', key: 'autoCheck', render: (_: unknown, d: any) => <AutoCheck outcome={d.checkOutcome} provider={d.checkProvider} message={d.checkMessage} /> },
                  {
                    title: 'Status', dataIndex: 'verificationStatus', key: 'verificationStatus',
                    render: (s: string) => (
                      <Tag color={s === 'VERIFIED' ? 'green' : s === 'REJECTED' ? 'red' : 'orange'}>{s}</Tag>
                    ),
                  },
                  {
                    title: 'View', key: 'view',
                    render: (_, d: KycDocRow) => d.documentType === 'FACE_VIDEO' ? (
                      <div>
                        <PrivateVideo src={d.documentUrl} controls playsInline
                          style={{ width: 220, maxHeight: 160, borderRadius: 6, background: '#000' }} />
                        <div style={{ fontSize: 11, color: '#6b7280' }}>Must say code {d.documentNumber || '—'}, match ID photo</div>
                      </div>
                    ) : (
                      <PrivateLink href={d.documentUrl} target="_blank" rel="noreferrer">Open</PrivateLink>
                    ),
                  },
                  {
                    title: '', key: 'review',
                    render: (_, d: KycDocRow) => (
                      <Space direction="vertical" size={4}>
                        {d.verificationStatus !== 'VERIFIED' && (
                          <Popconfirm title="Document is genuine and matches the vendor?" okText="Verify" onConfirm={() => verifyDoc(d.id)}>
                            <Button type="link" size="small" icon={<CheckOutlined />} disabled={docBusy}>Verify</Button>
                          </Popconfirm>
                        )}
                        {d.verificationStatus !== 'REJECTED' && (
                          <Button type="link" size="small" danger icon={<CloseOutlined />} disabled={docBusy}
                            onClick={() => setDocReject({ id: d.id, label: d.documentType })}>Reject</Button>
                        )}
                        {d.verificationStatus === 'REJECTED' && d.rejectionReason && (
                          <Text type="secondary" style={{ fontSize: 11 }}>{d.rejectionReason}</Text>
                        )}
                      </Space>
                    ),
                  },
                ]}
              />
            )}

            <Title level={5} style={{ marginTop: 24 }}>Partner agreement</Title>
            <PartnerAgreementStatus userId={active.vendorUserId} token={token} />

            <Title level={5} style={{ marginTop: 24 }}>Payout details (bank or UPI)</Title>
            {activeBank === undefined ? (
              <Text type="secondary">Loading…</Text>
            ) : activeBank === null ? (
              <Empty description="Vendor hasn't added a bank account or UPI ID — listing can't be approved yet" image={Empty.PRESENTED_IMAGE_SIMPLE} />
            ) : (
              <div style={{ border: '1px solid #f0f0f0', borderRadius: 12, padding: 12 }}>
                <Space style={{ width: '100%', justifyContent: 'space-between', marginBottom: 8 }}>
                  <Tag color={activeBank.status === 'VERIFIED' ? 'green' : activeBank.status === 'REJECTED' ? 'red' : 'orange'}>
                    {activeBank.status}
                  </Tag>
                  <Space>
                    <Popconfirm title={activeBank.method === 'UPI'
                      ? 'UPI ID matches the screenshot, and your UPI app shows the same name for it?'
                      : 'Name, account number and IFSC match the cheque / passbook?'} okText="Verify"
                      onConfirm={verifyBank} disabled={activeBank.status === 'VERIFIED'}>
                      <Button size="small" type="primary" icon={<CheckOutlined />} loading={bankBusy}
                        disabled={activeBank.status === 'VERIFIED'}>
                        {activeBank.method === 'UPI' ? 'Verify UPI' : 'Verify bank'}
                      </Button>
                    </Popconfirm>
                    <Button size="small" danger icon={<CloseOutlined />} disabled={bankBusy}
                      onClick={() => setBankRejectOpen(true)}>
                      Reject
                    </Button>
                  </Space>
                </Space>
                <Descriptions size="small" column={1} bordered>
                  <Descriptions.Item label="Account holder">{activeBank.accountHolderName}</Descriptions.Item>
                  {activeBank.method === 'UPI' ? (
                    <Descriptions.Item label="UPI ID"><Text copyable style={{ fontFamily: 'monospace' }}>{activeBank.upiId}</Text></Descriptions.Item>
                  ) : (<>
                  <Descriptions.Item label="Account number"><Text copyable style={{ fontFamily: 'monospace' }}>{activeBank.accountNumber}</Text></Descriptions.Item>
                  <Descriptions.Item label="IFSC"><Text copyable style={{ fontFamily: 'monospace' }}>{activeBank.ifsc}</Text></Descriptions.Item>
                  <Descriptions.Item label="Bank / branch">{[activeBank.bankName, activeBank.branch].filter(Boolean).join(', ') || '—'}</Descriptions.Item>
                  </>)}
                  {activeBank.rejectionReason && (
                    <Descriptions.Item label="Rejection reason">{activeBank.rejectionReason}</Descriptions.Item>
                  )}
                </Descriptions>
                <div style={{ marginTop: 8 }}>
                  <Text type="secondary" style={{ fontSize: 12 }}>{activeBank.method === 'UPI' ? 'UPI app screenshot' : 'Cancelled cheque / passbook'}:</Text>{' '}
                  {/\.pdf($|\?)/i.test(activeBank.proofUrl)
                    ? <PrivateLink href={activeBank.proofUrl} target="_blank" rel="noreferrer">Open PDF</PrivateLink>
                    : <PrivateImage src={activeBank.proofUrl} width={240} style={{ borderRadius: 8, marginTop: 6 }} />}
                </div>
              </div>
            )}

            {active.status === 'VERIFIED' && (
              <div style={{ marginTop: 24, paddingTop: 16, borderTop: '1px solid #f0f0f0' }}>
                <Button danger icon={<StopOutlined />} onClick={() => { setRejectMode('suspend'); setRejectOpen(true); }}>
                  Suspend listing
                </Button>
              </div>
            )}
          </>
        )}
      </Drawer>

      <Modal
        title="Reject payout details"
        open={bankRejectOpen}
        onOk={rejectBank}
        onCancel={() => setBankRejectOpen(false)}
        okText="Reject payout details"
        okButtonProps={{ danger: true, loading: bankBusy }}
      >
        <Paragraph type="secondary">The vendor sees this reason and must correct their payout details.</Paragraph>
        <Input.TextArea rows={3} value={bankRejectReason} onChange={e => setBankRejectReason(e.target.value)}
          placeholder="e.g. Name on cheque doesn't match the account holder name" maxLength={500} />
      </Modal>

      <Modal
        title={`Reject document${docReject ? ` — ${docReject.label}` : ''}`}
        open={!!docReject}
        onOk={submitDocReject}
        onCancel={() => setDocReject(null)}
        okText="Reject document"
        okButtonProps={{ danger: true, loading: docBusy }}
      >
        <Paragraph type="secondary">
          The vendor sees this reason and can upload a new copy. A live listing stays live.
        </Paragraph>
        <Input.TextArea rows={3} value={docRejectReason} onChange={e => setDocRejectReason(e.target.value)}
          placeholder="e.g. Photo is blurry — the Aadhaar number isn't readable" maxLength={500} />
      </Modal>

      <Modal
        title={rejectMode === 'reject' ? 'Reject listing' : 'Suspend listing'}
        open={rejectOpen}
        onCancel={() => { setRejectOpen(false); setRejectReason(''); }}
        onOk={submitReject}
        okText={rejectMode === 'reject' ? 'Reject (back to DRAFT)' : 'Suspend'}
        okButtonProps={{ danger: true }}
      >
        <Paragraph type="secondary">
          {rejectMode === 'reject'
            ? 'Listing will move back to DRAFT — vendor can edit + resubmit.'
            : 'Listing will be hidden from customers immediately. Existing bookings honored.'}
        </Paragraph>
        <Form layout="vertical">
          <Form.Item label="Reason" required>
            <Input.TextArea
              rows={4}
              value={rejectReason}
              onChange={e => setRejectReason(e.target.value)}
              placeholder="What needs to be fixed / why this is being suspended"
            />
          </Form.Item>
        </Form>
      </Modal>
    </div>
  );
}
