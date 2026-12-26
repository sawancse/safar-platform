import { useEffect, useMemo, useState } from 'react';
import {
  Table, Tag, Typography, Button, Input, Select, message, Space, Tabs, Card, Row, Col, Statistic,
  Alert, Upload, Popconfirm, Tooltip, List,
} from 'antd';
import { WhatsAppOutlined, SearchOutlined, UploadOutlined, StopOutlined, ReloadOutlined, DownloadOutlined } from '@ant-design/icons';
import type { ColumnsType } from 'antd/es/table';
import { adminApi } from '../lib/api';
import VendorCallList from './VendorCallList';

const { Title, Paragraph, Text } = Typography;

type Lead = {
  id: string; phone: string; businessName?: string; serviceType: string; city?: string; locality?: string;
  source: string; notes?: string; status: string; invitedAt?: string; inviteCount: number; statusNote?: string; createdAt: string;
};
type LeadView = { lead: Lead; stage: string; openedAt?: string; submittedAt?: string; completedAt?: string; serviceListingId?: string };
type Place = {
  placeId: string; name?: string; address?: string; phone?: string; rawPhone?: string; rating?: number;
  ratingCount?: number; mapsUrl?: string; website?: string; businessStatus?: string;
};
type PlaceResult = { place: Place; known?: string };
type ImportResult = {
  added: number;
  skipped: { line: number; phone: string; name?: string; reason: string }[];
  rejected: { line: number; text: string; reason: string }[];
};

const SERVICE_TYPES = [
  ['VENUE', '🏛️ Venue'], ['TENT_HOUSE', '⛺ Tent house'], ['COOK', '👨‍🍳 Cook / caterer'], ['DECORATOR', '🌸 Decorator'], ['CAKE_DESIGNER', '🎂 Cake designer'],
  ['PHOTOGRAPHER', '📷 Photographer'], ['MAKEUP_ARTIST', '💄 Makeup artist'], ['CARPENTER', '🪚 Carpenter'], ['INTERIOR_DESIGNER', '🛋️ Interior designer'], ['MEHENDI', '🌿 Mehndi artist'], ['DJ', '🎧 DJ'],
  ['SINGER', '🎤 Singer'], ['PANDIT', '🪔 Pandit'], ['STAFF_HIRE', '🧑‍🍳 Staff hire'], ['APPLIANCE_RENTAL', '🍳 Appliance rental'],
  ['DRIVER_HIRE', '🚗 Driver'],
].map(([value, label]) => ({ value, label }));
const typeLabel = (t: string) => SERVICE_TYPES.find(s => s.value === t)?.label ?? t;

const SOURCES = [
  ['JUSTDIAL', 'JustDial look-up'], ['GOOGLE_MAPS', 'Google Maps'], ['FIELD_VISIT', 'Field visit'],
  ['REFERRAL', 'Referral'], ['EXPO', 'Wedding expo'], ['INDIAMART', 'IndiaMART'], ['OTHER', 'Other'],
].map(([value, label]) => ({ value, label }));

const STAGE_COLOR: Record<string, string> = {
  NEW: 'blue', INVITED: 'gold', OPENED: 'orange', STARTED: 'purple', SUBMITTED: 'cyan', ONBOARDED: 'green',
  NOT_INTERESTED: 'default', INVALID: 'red',
};
const KNOWN_TAG: Record<string, [string, string]> = {
  VENDOR: ['green', 'Already a vendor'], INVITED: ['gold', 'Invited'], LEAD: ['blue', 'In lead list'],
  NOT_INTERESTED: ['default', 'Not interested'], LANDLINE: ['red', 'Landline only'], NO_PHONE: ['red', 'No phone'],
};

// Sending many cold WhatsApp messages from one number in a day gets it reported and limited.
const DAILY_SOFT_LIMIT = 40;

function errMsg(e: any, fallback: string) {
  return e?.response?.data?.detail || e?.response?.data?.message || fallback;
}

/**
 * Opens WhatsApp for an invite. The tab is opened before the request so the browser doesn't
 * treat it as a pop-up, then pointed at the click-to-chat link once the invite exists.
 */
async function openWhatsApp<T extends { whatsAppUrl: string }>(make: () => Promise<T>): Promise<T> {
  const w = window.open('about:blank', '_blank');
  try {
    const res = await make();
    if (w) w.location.href = res.whatsAppUrl; else window.location.href = res.whatsAppUrl;
    return res;
  } catch (e) {
    w?.close();
    throw e;
  }
}

export default function VendorLeadsPage() {
  const token = localStorage.getItem('admin_token') ?? '';
  const [leads, setLeads] = useState<LeadView[]>([]);
  const [invitedToday, setInvitedToday] = useState(0);
  const [loading, setLoading] = useState(false);
  const [busyId, setBusyId] = useState<string | null>(null);
  const [stageFilter, setStageFilter] = useState<string | undefined>('NEW');
  const [typeFilter, setTypeFilter] = useState<string | undefined>();
  const [cityFilter, setCityFilter] = useState('');

  const load = async () => {
    setLoading(true);
    try {
      const data = await adminApi.listVendorLeads(token);
      setLeads(data.leads ?? []);
      setInvitedToday(data.invitedToday ?? 0);
    } catch (e) {
      message.error(errMsg(e, 'Could not load leads'));
    } finally {
      setLoading(false);
    }
  };
  useEffect(() => { load(); }, []);

  const filtered = useMemo(() => leads.filter(v =>
    (!stageFilter || v.stage === stageFilter)
    && (!typeFilter || v.lead.serviceType === typeFilter)
    && (!cityFilter || (v.lead.city ?? '').toLowerCase().includes(cityFilter.toLowerCase()))
  ), [leads, stageFilter, typeFilter, cityFilter]);

  const counts = useMemo(() => {
    const c: Record<string, number> = {};
    leads.forEach(v => { c[v.stage] = (c[v.stage] ?? 0) + 1; });
    return c;
  }, [leads]);

  const replace = (v: LeadView) => setLeads(ls => ls.map(x => x.lead.id === v.lead.id ? v : x));

  const invite = async (v: LeadView) => {
    setBusyId(v.lead.id);
    try {
      const res = await openWhatsApp<{ whatsAppUrl: string; lead: LeadView }>(() => adminApi.inviteVendorLead(v.lead.id, token));
      replace(res.lead);
      setInvitedToday(n => n + 1);
      message.success(`WhatsApp opened for ${v.lead.businessName || v.lead.phone}: press send there`);
    } catch (e) {
      message.error(errMsg(e, 'Could not create the invite'));
    } finally {
      setBusyId(null);
    }
  };

  const inviteNext = () => {
    const next = filtered.find(v => v.stage === 'NEW');
    if (!next) { message.info('No new leads match these filters'); return; }
    invite(next);
  };

  const setStatus = async (v: LeadView, status: string) => {
    setBusyId(v.lead.id);
    try {
      replace(await adminApi.setVendorLeadStatus(v.lead.id, { status }, token));
    } catch (e) {
      message.error(errMsg(e, 'Could not update the lead'));
    } finally {
      setBusyId(null);
    }
  };

  const columns: ColumnsType<LeadView> = [
    {
      title: 'Vendor', key: 'name',
      render: (_, v) => (
        <div>
          <Text strong>{v.lead.businessName || '—'}</Text>
          <div><Text type="secondary" style={{ fontSize: 12 }}>{[v.lead.locality, v.lead.city].filter(Boolean).join(', ')}</Text></div>
        </div>
      ),
    },
    { title: 'Phone', key: 'phone', render: (_, v) => <Text copyable>{v.lead.phone}</Text> },
    { title: 'Type', key: 'type', render: (_, v) => typeLabel(v.lead.serviceType) },
    { title: 'Source', key: 'source', render: (_, v) => SOURCES.find(s => s.value === v.lead.source)?.label ?? v.lead.source },
    {
      title: 'Stage', key: 'stage',
      render: (_, v) => (
        <Tooltip title={v.lead.statusNote || (v.lead.invitedAt ? `Invited ${new Date(v.lead.invitedAt).toLocaleString()}${v.lead.inviteCount > 1 ? ` (${v.lead.inviteCount} times)` : ''}` : undefined)}>
          <Tag color={STAGE_COLOR[v.stage]}>{v.stage.replace('_', ' ')}</Tag>
        </Tooltip>
      ),
    },
    {
      title: '', key: 'actions', align: 'right',
      render: (_, v) => {
        const closed = v.stage === 'NOT_INTERESTED' || v.stage === 'INVALID';
        return (
          <Space>
            {!closed && v.stage !== 'ONBOARDED' && (
              <Button type={v.stage === 'NEW' ? 'primary' : 'default'} icon={<WhatsAppOutlined />}
                      loading={busyId === v.lead.id} onClick={() => invite(v)}>
                {v.stage === 'NEW' ? 'Invite' : 'Remind'}
              </Button>
            )}
            {!closed && v.stage !== 'ONBOARDED' && (
              <Popconfirm title="Mark as not interested? They won't be messaged again." onConfirm={() => setStatus(v, 'NOT_INTERESTED')}>
                <Button icon={<StopOutlined />} disabled={busyId === v.lead.id}>Not interested</Button>
              </Popconfirm>
            )}
            {v.stage === 'NEW' && <Button type="text" onClick={() => setStatus(v, 'INVALID')}>Wrong number</Button>}
            {closed && <Button type="text" onClick={() => setStatus(v, 'NEW')}>Reopen</Button>}
          </Space>
        );
      },
    },
  ];

  const queueTab = (
    <>
      <Row gutter={12} style={{ marginBottom: 16 }}>
        <Col span={4}><Card size="small"><Statistic title="New" value={counts.NEW ?? 0} /></Card></Col>
        <Col span={5}><Card size="small"><Statistic title="Invited today" value={invitedToday} suffix={`/ ${DAILY_SOFT_LIMIT}`}
          valueStyle={invitedToday >= DAILY_SOFT_LIMIT ? { color: '#cf1322' } : undefined} /></Card></Col>
        <Col span={5}><Card size="small"><Statistic title="Opened the link" value={(counts.OPENED ?? 0) + (counts.STARTED ?? 0)} /></Card></Col>
        <Col span={5}><Card size="small"><Statistic title="Submitted" value={counts.SUBMITTED ?? 0} /></Card></Col>
        <Col span={5}><Card size="small"><Statistic title="Onboarded" value={counts.ONBOARDED ?? 0} valueStyle={{ color: '#3f8600' }} /></Card></Col>
      </Row>
      {invitedToday >= DAILY_SOFT_LIMIT && (
        <Alert type="warning" showIcon style={{ marginBottom: 12 }}
               message={`${invitedToday} invites sent today. Many messages to strangers in one day can get your WhatsApp number reported and blocked: continue tomorrow, or share the queue with a teammate.`} />
      )}
      <Space wrap style={{ marginBottom: 12 }}>
        <Select allowClear placeholder="Stage" style={{ width: 160 }} value={stageFilter} onChange={setStageFilter}
                options={Object.keys(STAGE_COLOR).map(s => ({ value: s, label: `${s.replace('_', ' ')} (${counts[s] ?? 0})` }))} />
        <Select allowClear placeholder="Service type" style={{ width: 190 }} value={typeFilter} onChange={setTypeFilter} options={SERVICE_TYPES} />
        <Input placeholder="City" style={{ width: 150 }} value={cityFilter} onChange={e => setCityFilter(e.target.value)} allowClear />
        <Button type="primary" icon={<WhatsAppOutlined />} onClick={inviteNext} disabled={!!busyId}>Invite next</Button>
        <Button icon={<ReloadOutlined />} onClick={load}>Refresh</Button>
      </Space>
      <Table rowKey={v => v.lead.id} loading={loading} columns={columns} dataSource={filtered} size="middle"
             pagination={{ pageSize: 50, showSizeChanger: false }} />
    </>
  );

  return (
    <div>
      <Title level={3}>Vendor leads</Title>
      <Paragraph type="secondary">
        Find vendors on Google or import numbers you collected (JustDial, visits, referrals), then invite them.
        <b> Invite</b> opens WhatsApp on this computer with the onboarding link ready: you press send.
        When a vendor opens the link, starts, submits and gets approved, the stage updates here.
        If someone replies STOP or says no, mark them <i>Not interested</i> and they won't be messaged again.
      </Paragraph>
      <Tabs destroyInactiveTabPane onChange={k => { if (k === 'queue') load(); }} items={[
        { key: 'calls', label: 'Call list', children: <VendorCallList token={token} types={SERVICE_TYPES} openWhatsApp={openWhatsApp} errMsg={errMsg} /> },
        { key: 'queue', label: 'Invite queue', children: queueTab },
        { key: 'google', label: 'Find on Google', children: <GoogleSearch token={token} onInvited={() => { setInvitedToday(n => n + 1); load(); }} /> },
        { key: 'import', label: 'Import numbers', children: <ImportBox token={token} onImported={load} /> },
        { key: 'optins', label: 'WhatsApp opt-ins', children: <WhatsAppOptIns token={token} /> },
      ]} />
    </div>
  );
}

function GoogleSearch({ token, onInvited }: { token: string; onInvited: () => void }) {
  const [query, setQuery] = useState('');
  const [serviceType, setServiceType] = useState<string | undefined>();
  const [city, setCity] = useState('');
  const [results, setResults] = useState<PlaceResult[]>([]);
  const [next, setNext] = useState<string | undefined>();
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState<string | null>(null);

  const search = async (more = false) => {
    if (!query.trim()) return;
    setLoading(true); setError(null);
    try {
      const res = await adminApi.searchVendorPlaces(query, token, more ? next : undefined);
      setResults(r => more ? [...r, ...res.results] : res.results);
      setNext(res.nextPageToken ?? undefined);
    } catch (e) {
      setError(errMsg(e, 'Search failed'));
    } finally {
      setLoading(false);
    }
  };

  const invite = async (r: PlaceResult) => {
    if (!serviceType) { message.warning('Pick the service type first'); return; }
    setBusy(r.place.placeId);
    try {
      await openWhatsApp(() => adminApi.invitePlaceVendor({
        phone: r.place.phone!, businessName: r.place.name, serviceType, city: city || undefined,
      }, token));
      setResults(rs => rs.map(x => x.place.placeId === r.place.placeId ? { ...x, known: 'INVITED' } : x));
      message.success(`WhatsApp opened for ${r.place.name}: press send there`);
      onInvited();
    } catch (e) {
      message.error(errMsg(e, 'Could not create the invite'));
    } finally {
      setBusy(null);
    }
  };

  const columns: ColumnsType<PlaceResult> = [
    {
      title: 'Business', key: 'name',
      render: (_, r) => (
        <div>
          <Text strong>{r.place.name}</Text>
          {r.place.businessStatus && r.place.businessStatus !== 'OPERATIONAL' && <Tag color="red" style={{ marginLeft: 6 }}>{r.place.businessStatus}</Tag>}
          <div><Text type="secondary" style={{ fontSize: 12 }}>{r.place.address}</Text></div>
        </div>
      ),
    },
    { title: 'Phone', key: 'phone', render: (_, r) => r.place.rawPhone ?? <Text type="secondary">—</Text> },
    {
      title: 'Rating', key: 'rating',
      render: (_, r) => r.place.rating ? `★ ${r.place.rating} (${r.place.ratingCount ?? 0})` : '—',
    },
    {
      title: 'Links', key: 'links',
      render: (_, r) => (
        <Space>
          {r.place.mapsUrl && <a href={r.place.mapsUrl} target="_blank" rel="noreferrer">Maps</a>}
          {r.place.website && <a href={r.place.website} target="_blank" rel="noreferrer">Website</a>}
        </Space>
      ),
    },
    {
      title: '', key: 'action', align: 'right',
      render: (_, r) => {
        const tag = r.known ? KNOWN_TAG[r.known] : undefined;
        const blocked = !r.place.phone || r.known === 'VENDOR' || r.known === 'NOT_INTERESTED';
        return (
          <Space>
            {tag && <Tag color={tag[0]}>{tag[1]}</Tag>}
            {!blocked && (
              <Button type={r.known ? 'default' : 'primary'} icon={<WhatsAppOutlined />}
                      loading={busy === r.place.placeId} onClick={() => invite(r)}>
                {r.known === 'INVITED' ? 'Remind' : 'Invite'}
              </Button>
            )}
          </Space>
        );
      },
    },
  ];

  return (
    <>
      <Space wrap style={{ marginBottom: 12 }}>
        <Input style={{ width: 360 }} placeholder="e.g. banquet halls in Gachibowli Hyderabad" value={query}
               onChange={e => setQuery(e.target.value)} onPressEnter={() => search()} />
        <Select placeholder="They are a…" style={{ width: 190 }} value={serviceType} onChange={setServiceType} options={SERVICE_TYPES} />
        <Input style={{ width: 140 }} placeholder="City" value={city} onChange={e => setCity(e.target.value)} />
        <Button type="primary" icon={<SearchOutlined />} loading={loading} onClick={() => search()}>Search</Button>
      </Space>
      <Paragraph type="secondary" style={{ fontSize: 12 }}>
        Each search page costs a Google Places API call. Results aren't saved; a vendor is saved only when you invite them.
        Landline-only businesses can't get a WhatsApp invite: call them instead.
      </Paragraph>
      {error && <Alert type="error" showIcon message={error} style={{ marginBottom: 12 }} />}
      <Table rowKey={r => r.place.placeId} columns={columns} dataSource={results} pagination={false} size="middle" loading={loading && results.length === 0} />
      {next && <Button style={{ marginTop: 12 }} loading={loading} onClick={() => search(true)}>More results</Button>}
    </>
  );
}

function ImportBox({ token, onImported }: { token: string; onImported: () => void }) {
  const [text, setText] = useState('');
  const [source, setSource] = useState('JUSTDIAL');
  const [serviceType, setServiceType] = useState<string | undefined>();
  const [city, setCity] = useState('');
  const [loading, setLoading] = useState(false);
  const [result, setResult] = useState<ImportResult | null>(null);

  const submit = async () => {
    setLoading(true);
    try {
      const res: ImportResult = await adminApi.importVendorLeads({ text, source, serviceType, city: city || undefined }, token);
      setResult(res);
      if (res.added > 0) { message.success(`${res.added} lead(s) added to the queue`); setText(''); onImported(); }
      else message.info('No new leads added');
    } catch (e) {
      message.error(errMsg(e, 'Import failed'));
    } finally {
      setLoading(false);
    }
  };

  return (
    <Row gutter={24}>
      <Col xs={24} lg={14}>
        <Space wrap style={{ marginBottom: 12 }}>
          <Select style={{ width: 180 }} value={source} onChange={setSource} options={SOURCES} />
          <Select allowClear placeholder="Service type (default)" style={{ width: 210 }} value={serviceType} onChange={setServiceType} options={SERVICE_TYPES} />
          <Input style={{ width: 150 }} placeholder="City (default)" value={city} onChange={e => setCity(e.target.value)} />
          <Upload accept=".csv,.tsv,.txt" showUploadList={false} beforeUpload={file => {
            file.text().then(setText);
            return false;
          }}>
            <Button icon={<UploadOutlined />}>Load CSV</Button>
          </Upload>
        </Space>
        <Input.TextArea rows={14} value={text} onChange={e => setText(e.target.value)}
          placeholder={'One vendor per line, for example:\nSri Balaji Caterers - 98765 43210\nRoyal Function Hall, +91 91234 56789\n\nor a CSV with a header row:\nname,phone,type,city,area,notes'} />
        <Button type="primary" style={{ marginTop: 12 }} loading={loading} disabled={!text.trim()} onClick={submit}>
          Add to queue
        </Button>
      </Col>
      <Col xs={24} lg={10}>
        <Paragraph type="secondary">
          Paste numbers your team found on JustDial, at venues, or from referrals. Only Indian mobile numbers are kept,
          because invites go on WhatsApp. Numbers that are already vendors, already in the list, or said no before are skipped.
          A CSV row's own type/city wins over the defaults.
        </Paragraph>
        {result && (
          <Card size="small" title={`${result.added} added · ${result.skipped.length} skipped · ${result.rejected.length} not imported`}>
            {result.skipped.length > 0 && (
              <List size="small" header={<Text strong>Skipped</Text>} dataSource={result.skipped.slice(0, 50)}
                    renderItem={s => <List.Item>Line {s.line}: {s.name || s.phone} — {s.reason}</List.Item>} />
            )}
            {result.rejected.length > 0 && (
              <List size="small" header={<Text strong>Not imported</Text>} dataSource={result.rejected.slice(0, 50)}
                    renderItem={r => <List.Item>Line {r.line}: <Text code>{r.text}</Text> — {r.reason}</List.Item>} />
            )}
          </Card>
        )}
      </Col>
    </Row>
  );
}

type Consent = { phone: string; action: 'OPT_IN' | 'OPT_OUT'; name?: string; email?: string; category?: string; city?: string; pincode?: string; source: string; at: string };

/** CSV cell; a leading = + - @ is neutralised so a spreadsheet never runs text typed into the public form. */
const csvCell = (v?: string) => `"${(/^[=+\-@]/.test(v ?? '') ? "'" : '') + (v ?? '').replace(/"/g, '""')}"`;

/** Everyone who used the form at bhramankaro.com/whatsapp. The CSV is read by the bulk sender (wa_bulk.py sync). */
function WhatsAppOptIns({ token }: { token: string }) {
  const [rows, setRows] = useState<Consent[]>([]);
  const [loading, setLoading] = useState(true);
  useEffect(() => {
    adminApi.listWhatsAppConsents(token).then(setRows).catch(e => message.error(errMsg(e, 'Could not load opt-ins')))
      .finally(() => setLoading(false));
  }, [token]);

  const download = () => {
    const lines = ['phone,action,name,category,city,pincode,source,at,email',
      ...rows.map(r => [r.phone.replace('+', ''), r.action, r.name, r.category, r.city, r.pincode, r.source, r.at, r.email].map(csvCell).join(','))];
    const url = URL.createObjectURL(new Blob(['\ufeff' + lines.join('\r\n')], { type: 'text/csv' }));
    const a = document.createElement('a');
    a.href = url; a.download = `whatsapp-optins-${new Date().toISOString().slice(0, 10)}.csv`; a.click();
    URL.revokeObjectURL(url);
  };
  const optedIn = rows.filter(r => r.action === 'OPT_IN').length;

  return (
    <>
      <Space wrap style={{ marginBottom: 12 }}>
        <Text strong>{optedIn} opted in · {rows.length - optedIn} stopped</Text>
        <Button icon={<DownloadOutlined />} disabled={rows.length === 0} onClick={download}>Download CSV</Button>
        <Text type="secondary">Share this link to collect opt-ins:</Text>
        <Text copyable>https://bhramankaro.com/whatsapp</Text>
      </Space>
      <Table<Consent> rowKey="phone" size="small" loading={loading} dataSource={rows} scroll={{ x: true }} columns={[
        { title: 'Name', dataIndex: 'name', render: v => v || '—' },
        { title: 'Phone', dataIndex: 'phone', render: v => <Text copyable>{v}</Text> },
        { title: 'Business', dataIndex: 'category', render: v => v || '—' },
        { title: 'City', dataIndex: 'city', render: v => v || '—' },
        { title: 'Email', dataIndex: 'email', render: v => v ? <Text copyable>{v}</Text> : '—' },
        { title: 'PIN code', dataIndex: 'pincode', render: v => v || '—' },
        { title: 'Status', dataIndex: 'action', render: v => v === 'OPT_IN' ? <Tag color="green">Opted in</Tag> : <Tag color="red">Stopped</Tag> },
        { title: 'From', dataIndex: 'source' },
        { title: 'When', dataIndex: 'at', render: v => new Date(v).toLocaleString('en-IN') },
      ]} />
    </>
  );
}
