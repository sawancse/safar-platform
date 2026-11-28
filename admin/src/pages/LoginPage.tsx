import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { Form, Input, Button, Card, Typography, Alert, Divider } from 'antd';
import { GoogleLogin } from '@react-oauth/google';
import { adminApi } from '../lib/api';
import PhoneInput, { isValidPhone } from '../components/PhoneInput';
import { LogoMark } from '../components/Logo';

const { Title, Text } = Typography;

export default function LoginPage() {
  const navigate = useNavigate();
  const [step, setStep]         = useState(0); // 0 = phone, 1 = otp
  const [phone, setPhone]       = useState('');
  const [loading, setLoading]   = useState(false);
  const [error, setError]       = useState('');

  async function handleGoogleSuccess(credentialResponse: { credential?: string }) {
    if (!credentialResponse.credential) {
      setError('Google sign-in failed: no credential returned');
      return;
    }
    setLoading(true);
    setError('');
    try {
      const { data } = await adminApi.googleSignIn(credentialResponse.credential);
      if (data.user.role !== 'ADMIN') {
        setError('Access denied: admin account required');
        return;
      }
      localStorage.setItem('admin_token', data.accessToken);
      localStorage.setItem('admin_refresh_token', data.refreshToken);
      navigate('/dashboard');
    } catch (e: any) {
      setError(e?.response?.data?.detail || e?.response?.data?.message || 'Google sign-in failed');
    } finally {
      setLoading(false);
    }
  }

  async function handlePhone() {
    if (!isValidPhone(phone)) {
      setError('Enter a valid 10-digit Indian mobile number');
      return;
    }
    setLoading(true);
    setError('');
    try {
      await adminApi.sendOtp(`+91${phone}`);
      setStep(1);
    } catch (e: any) {
      setError(e?.response?.data?.detail || 'Failed to send OTP');
    } finally {
      setLoading(false);
    }
  }

  async function handleOtp(values: { otp: string }) {
    setLoading(true);
    setError('');
    try {
      const { data } = await adminApi.verifyOtp(`+91${phone}`, values.otp);
      if (data.user.role !== 'ADMIN') {
        setError('Access denied: admin account required');
        setLoading(false);
        return;
      }
      localStorage.setItem('admin_token', data.accessToken);
      localStorage.setItem('admin_refresh_token', data.refreshToken);
      navigate('/dashboard');
    } catch (e: any) {
      setError(e?.response?.data?.detail || e?.response?.data?.message || 'Invalid OTP');
    } finally {
      setLoading(false);
    }
  }

  return (
    <div
      style={{
        minHeight: '100vh',
        display: 'flex',
        alignItems: 'center',
        justifyContent: 'center',
        background: '#f9fafb',
      }}
    >
      <Card style={{ width: 380, borderRadius: 16 }} variant="outlined">
        <div style={{ textAlign: 'center', marginBottom: 24 }}>
          <div style={{ display: 'flex', justifyContent: 'center', marginBottom: 12 }}>
            <LogoMark size={56} />
          </div>
          <Title level={3} style={{ margin: 0 }}>BhramanKaro Admin</Title>
          <Text type="secondary">Admin portal</Text>
        </div>

        {error && <Alert message={error} type="error" showIcon style={{ marginBottom: 16 }} />}

        <div style={{ display: 'flex', justifyContent: 'center', marginBottom: 16 }}>
          <GoogleLogin
            onSuccess={handleGoogleSuccess}
            onError={() => setError('Google sign-in failed')}
            theme="outline"
            size="large"
            text="signin_with"
            shape="rectangular"
          />
        </div>

        <Divider plain style={{ color: '#999', fontSize: 12 }}>or sign in with phone OTP</Divider>

        {step === 0 ? (
          <Form layout="vertical" onFinish={handlePhone}>
            <Form.Item label="Admin phone number" required>
              <PhoneInput value={phone} onChange={setPhone} />
            </Form.Item>
            <Button type="primary" htmlType="submit" block loading={loading}>
              Send OTP
            </Button>
          </Form>
        ) : (
          <Form layout="vertical" onFinish={handleOtp}>
            <Text type="secondary" style={{ display: 'block', marginBottom: 12 }}>
              OTP sent to +91 {phone}
            </Text>
            <Form.Item label="OTP" name="otp" rules={[{ required: true, len: 6, message: 'Enter 6-digit OTP' }]}>
              <Input placeholder="000000" maxLength={6} style={{ textAlign: 'center', letterSpacing: 8, fontSize: 20 }} />
            </Form.Item>
            <Button type="primary" htmlType="submit" block loading={loading}>
              Verify OTP
            </Button>
            <Button type="link" block style={{ marginTop: 4 }} onClick={() => { setStep(0); setError(''); }}>
              ← Change number
            </Button>
          </Form>
        )}
      </Card>
    </div>
  );
}
