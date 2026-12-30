/** Hands a link that opened the app over to the web shell. */
type Listener = (path: string) => void;

let waiting: string | null = null;
let listener: Listener | null = null;

const SITE_HOSTS = ['bhramankaro.com', 'www.bhramankaro.com'];

/** The page on the website for a link, or null when the link is not one of ours. */
export function sitePath(link: string): string | null {
  if (!link) return null;
  if (link.startsWith('/') && !link.startsWith('//')) return link === '/' ? null : link;
  const web = /^https?:\/\/([^/?#]+)(.*)$/i.exec(link);
  if (web) {
    if (!SITE_HOSTS.includes(web[1].toLowerCase())) return null;
    const rest = web[2];
    return rest.startsWith('/') && !rest.startsWith('//') && rest !== '/' ? rest : null;
  }
  const own = /^safar:\/\/\/?([^/].*)$/i.exec(link);
  return own ? '/' + own[1] : null;
}

export function setIncomingPath(path: string) {
  if (listener) listener(path);
  else waiting = path;
}

export function takeIncomingPath(): string | null {
  const path = waiting;
  waiting = null;
  return path;
}

export function onIncomingPath(next: Listener): () => void {
  listener = next;
  return () => {
    if (listener === next) listener = null;
  };
}
