import { useEffect, useState, type ReactNode } from 'react';
import { Outlet, useNavigate, useLocation } from 'react-router-dom';
import { Layout, Menu, Button, Input, theme, type MenuProps } from 'antd';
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
  TeamOutlined,
  WalletOutlined,
} from '@ant-design/icons';
import Logo from './Logo';

const { Header, Sider, Content } = Layout;

type Page = { key: string; label: string; also?: string };
type Group = { key: string; label: string; icon: ReactNode; pages: Page[] };

/** `also` = other words people type in the search box. */
const HOME: Page = { key: '/dashboard', label: 'Dashboard' };
const GROUPS: Group[] = [
  { key: 'daily', label: 'Daily work', icon: <CalendarOutlined />, pages: [
    { key: '/bookings', label: 'Stay Bookings', also: 'cash refund' },
    { key: '/cooks', label: 'Cooks & Service Bookings', also: 'event cake appliance driver decor pandit singer paid in cash' },
    { key: '/enquiries', label: 'Customer Requests', also: 'enquiry call back' },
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
    { key: '/staff-pool', label: 'Staff Pool' },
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

function savedOpen(): string[] {
  try {
    const v = JSON.parse(localStorage.getItem(OPEN_KEY) || 'null');
    return Array.isArray(v) ? v : ['daily'];
  } catch { return ['daily']; }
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
  const [openGroups, setOpenGroups] = useState<string[]>(savedOpen);
  const [small, setSmall] = useState(false);
  const [collapsed, setCollapsed] = useState(false);

  // Sub-pages belong to their parent (e.g. /hosts/123 → /hosts)
  const current = PAGES.find(p => pathname === p.key || pathname.startsWith(p.key + '/'));
  const currentGroup = GROUPS.find(g => g.pages.some(p => p.key === current?.key));

  // The group of the page you are on is always open when you arrive
  useEffect(() => {
    if (currentGroup) setOpenGroups(o => o.includes(currentGroup.key) ? o : [...o, currentGroup.key]);
  }, [currentGroup]);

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
    navigate('/login');
  }

  const searching = query.trim().length > 0;
  const found = searching ? PAGES.filter(p => matches(p, query)) : [];
  const items: MenuProps['items'] = searching
    ? found.map(p => ({ key: p.key, label: p.label }))
    : [
        { key: HOME.key, icon: <DashboardOutlined />, label: HOME.label },
        ...GROUPS.map(g => ({
          key: g.key, icon: g.icon, label: g.label,
          children: g.pages.map(p => ({ key: p.key, label: p.label })),
        })),
      ];

  return (
    <Layout style={{ minHeight: '100vh' }}>
      <Sider
        theme="light"
        width={248}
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
        <div style={{ display: 'flex', flexDirection: 'column', height: '100%', width: 248 }}>
          <div style={{ padding: '20px 16px 12px' }}>
            <Logo size={28} fontSize={17} suffix="admin" />
          </div>
          <div style={{ padding: '0 12px 8px' }}>
            <Input
              allowClear
              prefix={<SearchOutlined style={{ color: token.colorTextTertiary }} />}
              placeholder="Find a page"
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
                onClick={({ key }) => go(key)}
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
          <Outlet />
        </Content>
      </Layout>
    </Layout>
  );
}
