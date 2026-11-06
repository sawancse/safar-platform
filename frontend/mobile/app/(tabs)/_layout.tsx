import WebShell from '@/components/WebShell';

// The app is a native shell around the BhramanKaro web app (see components/WebShell.tsx).
// The previous native tab layout is in git history (before this commit).
export default function TabsLayout() {
  return <WebShell />;
}
