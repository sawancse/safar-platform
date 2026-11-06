import { useCallback, useEffect, useRef, useState } from 'react';
import {
  ActivityIndicator,
  BackHandler,
  Linking,
  Platform,
  StatusBar,
  StyleSheet,
  Text,
  TouchableOpacity,
  View,
} from 'react-native';
import { WebView, WebViewNavigation } from 'react-native-webview';
import { SafeAreaView } from 'react-native-safe-area-context';

/**
 * The app is a thin native shell around the BhramanKaro web app, so the look, feel and
 * features are always identical to the website (and update the moment the web deploys).
 */
const WEB_URL = 'https://bhramankaro.com';
const NAVY = '#003B95'; // same as the web navbar / hero

// Hosts that stay inside the app. Everything else (tel:, mailto:, upi:, whatsapp, other sites)
// is handed to the OS.
const INTERNAL_HOSTS = [
  'bhramankaro.com',
  'www.bhramankaro.com',
  'api.bhramankaro.com',
  'media.bhramankaro.com',
  'checkout.razorpay.com',
  'api.razorpay.com',
  'razorpay.com',
  'accounts.google.com',
];

function isInternal(url: string): boolean {
  if (url === 'about:blank' || url.startsWith('data:') || url.startsWith('blob:')) return true;
  try {
    const u = new URL(url);
    if (u.protocol !== 'https:' && u.protocol !== 'http:') return false;
    return INTERNAL_HOSTS.some((h) => u.hostname === h || u.hostname.endsWith('.' + h));
  } catch {
    return false;
  }
}

export default function WebShell() {
  const ref = useRef<WebView>(null);
  const [canGoBack, setCanGoBack] = useState(false);
  const [loading, setLoading] = useState(true);
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    if (Platform.OS !== 'android') return;
    const sub = BackHandler.addEventListener('hardwareBackPress', () => {
      if (canGoBack) {
        ref.current?.goBack();
        return true;
      }
      return false;
    });
    return () => sub.remove();
  }, [canGoBack]);

  const onNav = useCallback((nav: WebViewNavigation) => setCanGoBack(nav.canGoBack), []);

  const shouldLoad = useCallback((req: { url: string }) => {
    if (isInternal(req.url)) return true;
    Linking.openURL(req.url).catch(() => {});
    return false;
  }, []);

  return (
    <SafeAreaView style={styles.root} edges={['top']}>
      <StatusBar barStyle="light-content" backgroundColor={NAVY} />
      {failed ? (
        <View style={styles.center}>
          <Text style={styles.emoji}>📡</Text>
          <Text style={styles.title}>Can't reach BhramanKaro</Text>
          <Text style={styles.sub}>Check your internet connection and try again.</Text>
          <TouchableOpacity
            style={styles.btn}
            onPress={() => {
              setFailed(false);
              setLoading(true);
              ref.current?.reload();
            }}
          >
            <Text style={styles.btnText}>Retry</Text>
          </TouchableOpacity>
        </View>
      ) : (
        <WebView
          ref={ref}
          source={{ uri: WEB_URL }}
          style={styles.web}
          javaScriptEnabled
          domStorageEnabled
          sharedCookiesEnabled
          thirdPartyCookiesEnabled
          geolocationEnabled
          allowsInlineMediaPlayback
          allowsBackForwardNavigationGestures
          pullToRefreshEnabled
          setSupportMultipleWindows={false}
          originWhitelist={['*']}
          onShouldStartLoadWithRequest={shouldLoad}
          onNavigationStateChange={onNav}
          onLoadStart={() => setLoading(true)}
          onLoadEnd={() => setLoading(false)}
          onError={() => setFailed(true)}
          onHttpError={(e) => {
            if (e.nativeEvent.statusCode >= 500) setFailed(true);
          }}
        />
      )}
      {loading && !failed && (
        <View style={styles.loader} pointerEvents="none">
          <ActivityIndicator color="#fff" size="large" />
        </View>
      )}
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  root: { flex: 1, backgroundColor: NAVY },
  web: { flex: 1, backgroundColor: '#fff' },
  loader: { ...StyleSheet.absoluteFillObject, top: 80, alignItems: 'center', justifyContent: 'flex-start' },
  center: { flex: 1, alignItems: 'center', justifyContent: 'center', backgroundColor: '#fff', padding: 24 },
  emoji: { fontSize: 48, marginBottom: 12 },
  title: { fontSize: 18, fontWeight: '700', color: '#111827' },
  sub: { fontSize: 14, color: '#6b7280', marginTop: 6, textAlign: 'center' },
  btn: { marginTop: 20, backgroundColor: '#f97316', borderRadius: 10, paddingHorizontal: 28, paddingVertical: 12 },
  btnText: { color: '#fff', fontWeight: '700', fontSize: 15 },
});
