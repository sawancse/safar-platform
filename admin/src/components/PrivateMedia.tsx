import { useEffect, useState, type AnchorHTMLAttributes, type ComponentProps, type MouseEvent, type VideoHTMLAttributes } from 'react';
import { Image } from 'antd';
import { adminApi } from '../lib/api';

/** ID documents, face videos and bank proofs open only through a link that lasts 15 minutes. */
async function privateLink(url: string): Promise<string> {
  if (!url.includes('/api/v1/media/files/')) return url;
  return adminApi.privateMediaLink(url, localStorage.getItem('admin_token') || '');
}

function usePrivateUrl(url?: string | null): string | undefined {
  const [link, setLink] = useState<string>();
  useEffect(() => {
    let on = true;
    setLink(undefined);
    if (url) privateLink(url).then(l => { if (on) setLink(l); }).catch(() => {});
    return () => { on = false; };
  }, [url]);
  return link;
}

export function PrivateImage({ src, ...rest }: { src: string } & Omit<ComponentProps<typeof Image>, 'src'>) {
  return <Image {...rest} src={usePrivateUrl(src)} />;
}

export function PrivateVideo({ src, ...rest }: { src: string } & VideoHTMLAttributes<HTMLVideoElement>) {
  return <video {...rest} src={usePrivateUrl(src)} />;
}

export function PrivateLink({ href, children, ...rest }: { href: string } & AnchorHTMLAttributes<HTMLAnchorElement>) {
  // The tab opens on the click itself, or the browser would block it as a pop-up.
  async function open(e: MouseEvent) {
    e.preventDefault();
    const tab = window.open('', '_blank');
    if (tab) tab.opener = null;
    try {
      const link = await privateLink(href);
      if (tab) tab.location.href = link; else window.location.href = link;
    } catch {
      tab?.close();
      alert('Could not open this document. Please log in again and retry.');
    }
  }
  return <a {...rest} href="#" onClick={open}>{children}</a>;
}
