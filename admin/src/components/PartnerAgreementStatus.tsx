import { useEffect, useState } from 'react';
import { Button, Modal, Space, Tag, Typography } from 'antd';
import { adminApi } from '../lib/api';
import Logo from './Logo';

const { Text } = Typography;

type Row = {
  id: string; referenceNo: string; title: string; status: string; templateVersion: string;
  createdAt: string; signedAt?: string; signedName?: string; signMethod?: string; contentSha256: string;
};

const when = (iso?: string) => iso ? new Date(iso).toLocaleString('en-IN', { day: 'numeric', month: 'short', year: 'numeric', hour: '2-digit', minute: '2-digit' }) : '';

/** A partner's agreements (created automatically at KYC / listing submit) and whether they signed. */
export default function PartnerAgreementStatus({ userId, token }: { userId: string; token: string }) {
  const [rows, setRows] = useState<Row[] | null>(null);
  const [view, setView] = useState<{ html: string; row: Row; ip?: string; ua?: string } | null>(null);

  useEffect(() => {
    setRows(null);
    adminApi.listPartnerAgreements(userId, token).then(setRows).catch(() => setRows([]));
  }, [userId, token]);

  async function open(r: Row) {
    const d = await adminApi.getPartnerAgreement(r.id, token);
    setView({ html: d.contentHtml, row: r, ip: d.signedIp, ua: d.signedUserAgent });
  }

  if (rows === null) return <Text type="secondary">Loading agreements…</Text>;
  const live = rows.filter(r => r.status !== 'SUPERSEDED');
  if (!live.length) return <Text type="secondary">No partner agreement yet (it is created when KYC or a listing is submitted).</Text>;

  return (
    <>
      <Space direction="vertical" style={{ width: '100%' }}>
        {live.map(r => (
          <Space key={r.id} wrap>
            <Text strong>{r.title}</Text>
            <Text type="secondary">{r.referenceNo}</Text>
            {r.status === 'SIGNED'
              ? <Tag color="green">Signed {when(r.signedAt)}</Tag>
              : <Tag color="orange">Not signed yet</Tag>}
            <Button size="small" onClick={() => open(r)}>View</Button>
          </Space>
        ))}
      </Space>
      <Modal open={!!view} onCancel={() => setView(null)} footer={null} width={760} title={view?.row.referenceNo}>
        {view && (
          <>
            <div style={{ border: '1px solid #eee', borderBottom: '2px solid #EA580C', borderRadius: '8px 8px 0 0', padding: '10px 16px' }}>
              <Logo size={28} fontSize={18} />
            </div>
            <div style={{ maxHeight: 480, overflowY: 'auto', border: '1px solid #eee', borderTop: 0, padding: 16, borderRadius: '0 0 8px 8px' }}
              dangerouslySetInnerHTML={{ __html: view.html }} />
            <div style={{ fontSize: 12, color: '#6b7280', marginTop: 12, wordBreak: 'break-all' }}>
              Version {view.row.templateVersion} · created {when(view.row.createdAt)}
              {view.row.status === 'SIGNED' && <> · signed by “{view.row.signedName}” ({view.row.signMethod}) on {when(view.row.signedAt)}
                {view.ip && <> from IP {view.ip}</>}</>}
              <br />SHA-256 {view.row.contentSha256}
              {view.ua && <><br />Browser: {view.ua}</>}
            </div>
          </>
        )}
      </Modal>
    </>
  );
}
