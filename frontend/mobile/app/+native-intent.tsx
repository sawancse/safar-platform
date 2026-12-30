import { setIncomingPath, sitePath } from '@/lib/incoming-link';

/**
 * Every link that opens the app (a shared bhramankaro.com link or safar://…) goes to the web
 * shell, never to one of the old native screens: those are not kept in step with the website.
 */
export function redirectSystemPath({ path }: { path: string; initial: boolean }): string {
  const target = sitePath(path);
  if (target) setIncomingPath(target);
  return '/';
}
