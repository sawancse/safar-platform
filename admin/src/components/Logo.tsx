/**
 * BhramanKaro logo — "Route b" (same mark as safar-web components/Logo.tsx).
 */
import type { CSSProperties } from 'react';

export function LogoMark({ size = 32, color = '#EA580C' }: { size?: number; color?: string }) {
  return (
    <svg width={size} height={size} viewBox="0 0 100 100" aria-hidden="true" focusable="false">
      <rect width="100" height="100" rx="26" fill={color} />
      <path
        d="M34 23 V61 A16 16 0 1 0 50 45"
        fill="none"
        stroke="#fff"
        strokeWidth="9"
        strokeLinecap="round"
      />
      <circle cx="34" cy="21" r="7" fill="#fff" />
      <circle cx="50" cy="45" r="7.5" fill="#fff" />
      <circle cx="50" cy="45" r="3" fill={color} />
    </svg>
  );
}

type LogoProps = {
  size?: number;
  fontSize?: number;
  /** Small label after the wordmark, e.g. "admin". */
  suffix?: string;
  style?: CSSProperties;
};

export default function Logo({ size = 28, fontSize = 18, suffix, style }: LogoProps) {
  return (
    <span style={{ display: 'inline-flex', alignItems: 'center', gap: 8, ...style }}>
      <LogoMark size={size} />
      <span style={{ fontWeight: 700, fontSize, letterSpacing: '-0.02em', lineHeight: 1, color: '#1C1917' }}>
        bhraman<span style={{ color: '#EA580C' }}>karo</span>
      </span>
      {suffix && (
        <span
          style={{
            fontSize: 11,
            fontWeight: 600,
            textTransform: 'uppercase',
            letterSpacing: '0.08em',
            color: '#57534E',
            border: '1px solid #D6D3D1',
            borderRadius: 4,
            padding: '2px 5px',
          }}
        >
          {suffix}
        </span>
      )}
    </span>
  );
}
