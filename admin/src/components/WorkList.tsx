import { Badge, Button, Card, Typography } from 'antd';
import { CheckCircleTwoTone, ReloadOutlined, RightOutlined } from '@ant-design/icons';
import { Link } from 'react-router-dom';
import type { WorkState } from '../lib/workCounts';

const { Text } = Typography;

/** Dashboard: everything waiting for a person, each line opening the page where it is handled. */
export default function WorkList({ work, loading, refresh }: WorkState) {
  const waiting = work.filter(w => (w.count ?? 0) > 0);
  const unknown = work.filter(w => w.count === null);
  return (
    <Card size="small" title="Needs your attention" style={{ marginBottom: 24 }}
      extra={<Button size="small" type="text" icon={<ReloadOutlined />} loading={loading} onClick={refresh}>Refresh</Button>}>
      {work.length === 0 && <Text type="secondary">Checking…</Text>}
      {waiting.map(w => (
        <Link key={w.id} to={w.page} style={{ display: 'flex', alignItems: 'center', gap: 12, padding: '8px 4px', color: 'inherit' }}>
          <Badge count={w.count!} overflowCount={999} color={w.urgent ? '#cf1322' : '#d46b08'} style={{ minWidth: 28 }} />
          <span style={{ flex: 1 }}>{w.count === 1 ? w.one : w.many}</span>
          <RightOutlined style={{ fontSize: 11, color: '#8c8c8c' }} />
        </Link>
      ))}
      {work.length > 0 && waiting.length === 0 && unknown.length === 0 && (
        <span><CheckCircleTwoTone twoToneColor="#52c41a" /> Nothing is waiting</span>
      )}
      {unknown.length > 0 && (
        <Text type="secondary" style={{ display: 'block', padding: '8px 4px 0' }}>
          Could not check: {unknown.map(w => w.many).join(', ')}
        </Text>
      )}
    </Card>
  );
}
