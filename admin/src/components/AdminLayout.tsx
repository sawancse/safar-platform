import { useEffect, useRef, useState, type ReactNode } from 'react';
import { Outlet, useNavigate, useLocation } from 'react-router-dom';
import { Badge, Layout, Menu, Button, Input, Tooltip, theme, type InputRef, type MenuProps } from 'antd';
import {
  BankOutlined,
  CalendarOutlined,
  DashboardOutlined,
  HomeOutlined,
  InboxOutlined,
  LogoutOutlined,
  MenuFoldOutlined,
  MenuUnfoldOutlined,
  SearchOutlined,
  ShopOutlined,
  StarFilled,
  StarOutlined,
  TeamOutlined,
  WalletOutlined,
} from '@ant-design/icons';
import Logo from './Logo';
import { useWorkCounts } from '../lib/workCounts';

const { Header, Sider, Content } = Layout;

type Page = { key: string; label: string; also?: string };
type Group = { key: string; label: string; icon: ReactNode; pages: Page[] };

/** `also` = other words people type in the search box. */
const HOME: Page = { key: '/dashboard', label: 'Dashboard' };
const GROUPS: Group[] = [
  { key: 'daily', label: 'Daily work', icon: <CalendarOutlined />, pages: [
    { key: '/bookings', label: 'Stay Bookings', also: 'cash refund' },
    { key: '/service-bookings', label: 'Service Bookings', also: 'cook event cake appliance driver decor pandit singer paid in cash' },
    { key: '/enquiries', label: 'Customer Requests', also: 'enquiry call back' },
    { key: '/damage-claims', label: 'Damage Claims', also: 'deposit appliance photos rental' },
    { key: '/kyc', label: 'KYC Verification', also: 'pan aadhaar documents identity' },
  ] },
  { key: 'stays', label: 'Stays', icon: <HomeOutlined />, pages: [
    { key: '/listings', label: 'Listings', also: 'property approve' },
    { key: '/pg-management', label: 'PG Management', also: 'tenant rent' },
    { key: '/room-occupancy', label: 'Room Occupancy' },
    { key: '/channel-manager', label: 'Channel Manager' },
    { key: '/hotel-supply', label: 'Hotel Supply', also: 'liteapi' },
    { key: '/experiences', label: 'Experiences' },
  ] },
  { key: 'services', label: 'Services & vendors', icon: <ShopOutlined />, pages: [
    { key: '/service-listings', label: 'Service Listings', also: 'approve vendor' },
    { key: '/vendors', label: 'Vendors', also: 'partner phone' },
    { key: '/cooks', label: 'Cooks & Dishes', also: 'chef verify menu' },
    { key: '/staff-pool', label: 'Staff Pool' },
    { key: '/fixed-prices', label: 'Fixed Prices', also: 'puja cake decor staff appliance commission rate' },
    { key: '/event-pricing', label: 'Event Pricing' },
    { key: '/vendor-leads', label: 'Vendor Leads', also: 'call list' },
    { key: '/vendor-invites', label: 'Vendor Invites', also: 'whatsapp' },
    { key: '/vendor-rewards', label: 'Vendor Rewards', also: 'offer bonus' },
  ] },
  { key: 'money', label: 'Money', icon: <WalletOutlined />, pages: [
    { key: '/revenue', label: 'Revenue', also: 'income sales' },
    { key: '/payouts', label: 'Payouts', also: 'bank host payment' },
    { key: '/refunds', label: 'Refunds' },
    { key: '/commission-rates', label: 'Commission Rates', also: 'fee' },
    { key: '/coupons', label: 'Coupons', also: 'discount' },
  ] },
  { key: 'people', label: 'People', icon: <TeamOutlined />, pages: [
    { key: '/hosts', label: 'Hosts' },
    { key: '/guests', label: 'Guests', also: 'customers' },
    { key: '/users', label: 'Users & Leads' },
    { key: '/professionals', label: 'Professionals' },
    { key: '/donors', label: 'Donors' },
  ] },
  { key: 'property', label: 'Property & legal', icon: <BankOutlined />, pages: [
    { key: '/sale-properties', label: 'Sale Properties' },
    { key: '/builder-projects', label: 'Builder Projects' },
    { key: '/home-loans', label: 'Home Loans' },
    { key: '/insurance-leads', label: 'Insurance Leads' },
    { key: '/agreements', label: 'Agreements' },
    { key: '/legal-cases', label: 'Legal Cases' },
    { key: '/interiors', label: 'Interiors' },
  ] },
  { key: 'purchasing', label: 'Purchasing', icon: <InboxOutlined />, pages: [
    { key: '/suppliers', label: 'Suppliers' },
    { key: '/purchase-orders', label: 'Purchase Orders' },
    { key: '/stock', label: 'Stock' },
  ] },
];
const PAGES: Page[] = [HOME, ...GROUPS.flatMap(g => g.pages)];
const OPEN_KEY = 'admin_menu_open';
const PINNED_KEY = 'admin_menu_pinned';
const PIN = 'pin:';

function savedList(key: string, fallback: string[]): string[] {
  try {
    const v = JSON.parse(localStorage.getItem(key) || 'null');
    return Array.isArray(v) ? v.filter(x => typeof x === 'string') : fallback;
  } catch { return fallback; }
}

function matches(p: Page, q: string) {
  const text = `${p.label} ${p.also || ''}`.toLowerCase();
  return q.toLowerCase().split(/\s+/).filter(Boolean).every(w => text.includes(w));
}

export default function AdminLayout() {
  const navigate = useNavigate();
  const { pathname } = useLocation();
  const { token } = theme.useToken();
  const [query, setQuery] = useState('');
  const [openGroups, setOpenGroups] = useState<string[]>(() => savedList(OPEN_KEY, ['daily']));
  const [pinned, setPinned] = useState<string[]>(() => savedList(PINNED_KEY, []));
  const searchBox = useRef<InputRef>(null);
  const [small, setSmall] = useState(false);
  const [collapsed, setCollapsed] = useState(false);

  // Sub-pages belong to their parent (e.g. /hosts/123 → /hosts)
  const current = PAGES.find(p => pathname === p.key || pathname.startsWith(p.key + '/'));
  const currentGroup = GROUPS.find(g => g.pages.some(p => p.key === current?.key));

  // The group of the page you are on is always open when you arrive
  useEffect(() => {
    if (currentGroup) setOpenGroups(o => o.includes(currentGroup.key) ? o : [...o, currentGroup.key]);
  }, [currentGroup]);

  const workState = useWorkCounts(pathname);
  const waiting = (pages: Page[]) => {
    const w = workState.work.filter(x => (x.count ?? 0) > 0 && pages.some(p => p.key === x.page));
    return { count: w.reduce((n, x) => n + x.count!, 0), urgent: w.some(x => x.urgent) };
  };
  const total = waiting(PAGES).count;

  useEffect(() => {
    document.title = `${total > 0 ? `(${total}) ` : ''}${current ? current.label + ' · ' : ''}BhramanKaro Admin`;
  }, [total, current]);

  // "/" jumps to the page search, unless you are typing somewhere
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      const t = e.target as HTMLElement;
      if (e.key !== '/' || e.ctrlKey || e.metaKey || e.altKey || t.isContentEditable || /^(INPUT|TEXTAREA|SELECT)$/.test(t.tagName)) return;
      e.preventDefault();
      setCollapsed(false);
      setTimeout(() => searchBox.current?.focus(), 0);
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, []);

  function togglePin(key: string) {
    const next = pinned.includes(key) ? pinned.filter(k => k !== key) : [...pinned, key];
    setPinned(next);
    localStorage.setItem(PINNED_KEY, JSON.stringify(next));
  }

  function changeOpen(keys: string[]) {
    setOpenGroups(keys);
    localStorage.setItem(OPEN_KEY, JSON.stringify(keys));
  }

  function go(key: string) {
    navigate(key);
    setQuery('');
    if (small) setCollapsed(true);
  }

  function handleLogout() {
    localStorage.removeItem('admin_token');
    localStorage.removeItem('admin_refresh_token');
    navigate('/login');
  }

  const searching = query.trim().length > 0;
  const found = searching ? PAGES.filter(p => matches(p, query)) : [];
  const label = (text: string, pages: Page[]) => {
    const w = waiting(pages);
    return (
      <span style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
        <span style={{ flex: 1, minWidth: 0, overflow: 'hidden', textOverflow: 'ellipsis' }}>{text}</span>
        {w.count > 0 && <Badge count={w.count} size="small" color={w.urgent ? '#cf1322' : '#d46b08'} title={`${w.count} waiting`} />}
      </span>
    );
  };
  const pinnedPages = pinned.map(k => PAGES.find(p => p.key === k)).filter((p): p is Page => !!p);
  const items: MenuProps['items'] = searching
    ? found.map(p => ({ key: p.key, label: label(p.label, [p]) }))
    : [
        { key: HOME.key, icon: <DashboardOutlined />, label: HOME.label },
        // Own keys, because the same page is also in its group
        ...pinnedPages.map(p => ({ key: PIN + p.key, icon: <StarFilled style={{ color: '#faad14' }} />, label: label(p.label, [p]) })),
        ...(pinnedPages.length ? [{ type: 'divider' as const }] : []),
        ...GROUPS.map(g => ({
          key: g.key, icon: g.icon,
          label: openGroups.includes(g.key) ? g.label : label(g.label, g.pages),
          children: g.pages.map(p => ({ key: p.key, label: label(p.label, [p]) })),
        })),
      ];

  return (
    <Layout style={{ minHeight: '100vh' }}>
      <Sider
        theme="light"
        width={272}
        breakpoint="lg"
        collapsedWidth={0}
        trigger={null}
        collapsed={collapsed}
        onBreakpoint={broken => { setSmall(broken); setCollapsed(broken); }}
        style={{
          borderRight: collapsed ? 'none' : `1px solid ${token.colorBorderSecondary}`,
          position: small ? 'fixed' : 'sticky', top: 0, left: 0, height: '100vh', zIndex: 20, overflow: 'hidden',
        }}
      >
        <div style={{ display: 'flex', flexDirection: 'column', height: '100%', width: 272 }}>
          <div style={{ padding: '20px 16px 12px' }}>
            <Logo size={28} fontSize={17} suffix="admin" />
          </div>
          <div style={{ padding: '0 12px 8px' }}>
            <Input
              ref={searchBox}
              allowClear
              prefix={<SearchOutlined style={{ color: token.colorTextTertiary }} />}
              placeholder="Find a page (press /)"
              aria-label="Find a page"
              value={query}
              onChange={e => setQuery(e.target.value)}
              onPressEnter={() => { if (found[0]) go(found[0].key); }}
            />
          </div>
          <nav aria-label="Admin menu" style={{ flex: 1, overflowY: 'auto', paddingBottom: 16 }}>
            {searching && found.length === 0 ? (
              <div style={{ padding: '12px 24px', color: token.colorTextSecondary }}>No page found</div>
            ) : (
              <Menu
                key={searching ? 'search' : 'groups'}
                mode="inline"
                inlineCollapsed={false}   // hiding the sidebar must not reset the open groups
                inlineIndent={16}
                style={{ borderInlineEnd: 'none' }}
                selectedKeys={current ? [current.key] : []}
                {...(searching ? {} : { openKeys: openGroups, onOpenChange: changeOpen })}
                items={items}
                onClick={({ key }) => go(key.startsWith(PIN) ? key.slice(PIN.length) : key)}
              />
            )}
          </nav>
        </div>
      </Sider>
      {small && !collapsed && (
        <div onClick={() => setCollapsed(true)} aria-hidden
          style={{ position: 'fixed', inset: 0, background: 'rgba(0,0,0,0.35)', zIndex: 19 }} />
      )}

      <Layout style={{ minWidth: 0 }}>
        <Header
          style={{
            background: '#fff',
            borderBottom: `1px solid ${token.colorBorderSecondary}`,
            display: 'flex',
            alignItems: 'center',
            gap: 12,
            padding: small ? '0 12px' : '0 24px',
          }}
        >
          <Button
            type="text"
            icon={collapsed ? <MenuUnfoldOutlined /> : <MenuFoldOutlined />}
            aria-label={collapsed ? 'Show menu' : 'Hide menu'}
            onClick={() => setCollapsed(c => !c)}
          />
          <div style={{ flex: 1, minWidth: 0, lineHeight: 1.4, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
            {currentGroup && !small && <span style={{ color: token.colorTextSecondary }}>{currentGroup.label} / </span>}
            <span style={{ fontWeight: 600 }}>{current?.label}</span>
            {current && current.key !== HOME.key && (
              <Tooltip title={pinned.includes(current.key) ? 'Remove from the top of the menu' : 'Keep at the top of the menu'}>
                <Button type="text" size="small" style={{ marginLeft: 4 }}
                  aria-label={pinned.includes(current.key) ? 'Unpin this page' : 'Pin this page'}
                  aria-pressed={pinned.includes(current.key)}
                  icon={pinned.includes(current.key) ? <StarFilled style={{ color: '#faad14' }} /> : <StarOutlined />}
                  onClick={() => togglePin(current.key)} />
              </Tooltip>
            )}
          </div>
          <Button
            icon={<LogoutOutlined />}
            onClick={handleLogout}
            type="text"
            danger
          >
            Logout
          </Button>
        </Header>

        <Content style={{ margin: small ? 8 : 24, background: '#fff', borderRadius: 8, padding: small ? 12 : 24, minHeight: 'calc(100vh - 112px)' }}>
          <Outlet context={workState} />
        </Content>
      </Layout>
    </Layout>
  );
}
