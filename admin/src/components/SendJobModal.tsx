import { useEffect, useState } from 'react';
import { Alert, Button, Input, Modal, Radio, Space, Spin, Typography, message } from 'antd';
import { adminApi } from '../lib/api';
import { isValidPhone, phoneError, sanitizePhone } from './PhoneInput';

const { Text } = Typography;

export interface JobToSend {
  bookingId: string;
  bookingRef?: string;
  assignmentId: string;
  vendorName?: string;
  vendorPhone?: string;
}

const pretty = (d: string) => `+91 ${d.slice(0, 5)} ${d.slice(5)}`;

/** Where to send a vendor's job link. Nothing is sent from here: WhatsApp or the phone's SMS app opens. */
export default function SendJobModal({ job, token, onClose }: { job: JobToSend | null; token: string; onClose: () => void }) {
  const [link, setLink] = useState<{ url: string; phone: string; message: string } | null>(null);
  const [error, setError] = useState('');
  const [choice, setChoice] = useState<'whatsapp' | 'main' | 'other'>('whatsapp');
  const [other, setOther] = useState('');

  useEffect(() => {
    setLink(null); setError(''); setOther('');
    if (!job) return;
    let gone = false;
    adminApi.getVendorJobLink(job.bookingId, job.assignmentId, token)
      .then(l => {
        if (gone) return;
        setLink(l);
        setChoice(isValidPhone(l.phone) ? 'whatsapp' : isValidPhone(job.vendorPhone || '') ? 'main' : 'other');
      })
      .catch(e => { if (!gone) setError(e?.response?.data?.message || 'Could not create the job link'); });
    return () => { gone = true; };
  }, [job, token]);

  const whatsapp = sanitizePhone(link?.phone || '');
  const main = sanitizePhone(job?.vendorPhone || '');
  const number = choice === 'whatsapp' ? whatsapp : choice === 'main' ? main : other;
  const ready = !!link && isValidPhone(number);
  // Short and plain: a Hindi SMS would be split into many parts.
  const sms = `New BhramanKaro job ${job?.bookingRef || ''}. Address and details: ${link?.url || ''} This link is only for you.`;

  async function copy() {
    try {
      await navigator.clipboard.writeText(link!.message);
      message.success('Message copied');
    } catch {
      message.error('Could not copy. Select the text below and copy it.');
    }
  }

  return (
    <Modal title={`Send job${job?.vendorName ? ` to ${job.vendorName}` : ''}`} open={!!job} onCancel={onClose} width={520}
      footer={<Button onClick={onClose}>Close</Button>}>
      {error ? <Alert type="error" message={error} /> : !link ? <div style={{ textAlign: 'center', padding: 24 }}><Spin /></div> : (
        <Space direction="vertical" size={14} style={{ width: '100%' }}>
          <Radio.Group value={choice} onChange={e => setChoice(e.target.value)}>
            <Space direction="vertical">
              {isValidPhone(whatsapp) && <Radio value="whatsapp">{whatsapp === main ? 'Phone and WhatsApp' : 'WhatsApp number'}: {pretty(whatsapp)}</Radio>}
              {isValidPhone(main) && main !== whatsapp && <Radio value="main">Main phone: {pretty(main)}</Radio>}
              <Radio value="other">Another number</Radio>
            </Space>
          </Radio.Group>
          {choice === 'other' && (
            <div>
              <Input addonBefore="+91" inputMode="numeric" autoFocus aria-label="Another number" placeholder="10-digit mobile number"
                value={other} status={other && phoneError(other) ? 'error' : ''} onChange={e => setOther(sanitizePhone(e.target.value))} />
              <Text type={other && phoneError(other) ? 'danger' : 'secondary'} style={{ fontSize: 12 }}>
                {(other && phoneError(other)) || "Only use a number the vendor trusts. The link shows the customer's name, address and phone."}
              </Text>
            </div>
          )}
          <Space wrap>
            <Button type="primary" disabled={!ready} target="_blank" rel="noopener noreferrer"
              href={ready ? `https://wa.me/91${number}?text=${encodeURIComponent(link.message)}` : undefined}>Open WhatsApp</Button>
            <Button disabled={!ready} href={ready ? `sms:+91${number}?&body=${encodeURIComponent(sms)}` : undefined}>Send as SMS</Button>
            <Button onClick={copy}>Copy message</Button>
          </Space>
          <Text type="secondary" style={{ fontSize: 12 }}>
            Press send in the app that opens. "Send as SMS" uses this device's own SMS app and plan.
          </Text>
          <div style={{ whiteSpace: 'pre-wrap', wordBreak: 'break-word', background: '#f9fafb', padding: 10, borderRadius: 8, fontSize: 12 }}>{link.message}</div>
        </Space>
      )}
    </Modal>
  );
}
