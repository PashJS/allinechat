/**
 * Firebase Cloud Messaging integration.
 *
 * Initialises the firebase-admin SDK from a service-account JSON at
 *   /root/allinechat-server/data/firebase-service-account.json
 *
 * If the file isn't present or initialisation fails, every send call becomes a no-op
 * and the rest of the server keeps working — useful for local dev where Firebase isn't set up.
 */
import * as admin from 'firebase-admin';
import fs from 'fs';
import path from 'path';

const SERVICE_ACCOUNT_PATH = path.join(process.cwd(), 'data', 'firebase-service-account.json');

let initialised = false;
let app: admin.app.App | null = null;

function tryInit(): boolean {
  if (initialised) return app !== null;
  initialised = true;
  if (!fs.existsSync(SERVICE_ACCOUNT_PATH)) {
    console.warn(
      `FCM disabled — no service-account JSON at ${SERVICE_ACCOUNT_PATH}. ` +
      `Drop your Firebase service account file there to enable push notifications.`
    );
    return false;
  }
  try {
    const serviceAccount = JSON.parse(fs.readFileSync(SERVICE_ACCOUNT_PATH, 'utf-8'));
    app = admin.initializeApp({
      credential: admin.credential.cert(serviceAccount),
    });
    console.log(`FCM initialised (project: ${serviceAccount.project_id})`);
    return true;
  } catch (e) {
    console.error('FCM initialisation failed:', e);
    return false;
  }
}

export function isFcmReady(): boolean {
  return tryInit();
}

export interface PushPayload {
  type: 'message' | 'incoming_call' | 'call_cancelled' | 'event' | 'device_opened' | 'advice_message' | 'watch_invite';
  sender: string;
  text?: string;
  /** A call's kind ('video' | 'audio'), so a woken phone shows the right one. */
  kind?: string;
  // Extra string fields merged verbatim into the FCM data payload (used by the
  // device-render alert: deviceId, label, location, platform, isMain).
  extra?: Record<string, string>;
}

/**
 * Build the user-visible body for an iOS alert. The text is often E2E
 * ciphertext or an attachment marker, which we must never show verbatim —
 * collapse those to a friendly label (a Notification Service Extension can
 * later decrypt for the real preview; `mutable-content` is set for that).
 */
function iosAlertBody(payload: PushPayload): string {
  if (payload.type === 'incoming_call') return '📞 Incoming call';
  if (payload.type === 'watch_invite') return '🎬 Wants to watch together: ' + ((payload.text || '').trim() || 'a video');
  if (payload.type === 'device_opened') return '👁 Alline was opened on another device';
  if (payload.type === 'advice_message') return 'New Alline Advice message';
  if (payload.type === 'event') return "⏰ It's time for " + ((payload.text || '').trim() || 'your event');
  const t = (payload.text || '').trim();
  if (!t) return 'New message';
  if (t.startsWith('[E2E')) return 'Sent you a message';
  if (t.startsWith('[IMAGE]')) return '📷 Photo';
  if (t.startsWith('[VIDEO]')) return '🎬 Video';
  if (t.startsWith('[VOICE]')) return '🎤 Voice message';
  return t.length > 140 ? t.slice(0, 140) + '…' : t;
}

/**
 * Send a data-only push to every token registered for `usernameLc`. Returns the count of
 * successfully delivered messages. Tokens that fail with an "unregistered" error are
 * automatically pruned from the caller's tokens map (call removeUnregisteredTokens).
 */
export async function sendPush(
  tokens: string[],
  payload: PushPayload
): Promise<{ successes: number; toRemove: string[] }> {
  if (!tryInit() || tokens.length === 0) {
    return { successes: 0, toRemove: [] };
  }
  const data: Record<string, string> = {
    type: payload.type,
    sender: payload.sender,
  };
  if (payload.text) data.text = payload.text;
  if (payload.kind) data.kind = payload.kind;
  if (payload.extra) for (const [k, v] of Object.entries(payload.extra)) data[k] = String(v);

  const successes: string[] = [];
  const toRemove: string[] = [];

  // sendEachForMulticast handles up to 500 tokens per call. Most users will have 1-3.
  try {
    const resp = await admin.messaging().sendEachForMulticast({
      tokens,
      data,
      android: {
        priority: 'high',           // wakes the device — bypasses doze for the message
        ttl: 60_000,                // 60s; if not delivered by then, drop. Calls are time-sensitive.
        // No notification block — we handle display in AllineMessagingService so we get
        // our channels/sounds/full-screen intents.
      },
      // iOS: APNs needs an explicit alert payload to display a banner (the
      // app isn't always running to build one from `data`). `mutable-content`
      // lets a Notification Service Extension decrypt the real preview later.
      // Android ignores this block, so its data-only behaviour is unchanged.
      // A call that stopped ringing is housekeeping, not news: silent on iOS.
      apns: payload.type === 'call_cancelled'
        ? { headers: { 'apns-priority': '5', 'apns-push-type': 'background' }, payload: { aps: { contentAvailable: true } } }
        : {
            headers: { 'apns-priority': '10', 'apns-push-type': 'alert' },
            payload: {
              aps: {
                alert: { title: payload.sender, body: iosAlertBody(payload) },
                sound: 'default',
                mutableContent: true,
              },
            },
          },
    });
    resp.responses.forEach((r, i) => {
      if (r.success) {
        successes.push(tokens[i]);
      } else {
        const code = r.error?.code || '';
        // These mean the token is dead — recipient uninstalled, cleared data, or token rotated.
        if (
          code.includes('registration-token-not-registered') ||
          code.includes('invalid-registration-token') ||
          code.includes('mismatched-credential')
        ) {
          toRemove.push(tokens[i]);
        }
      }
    });
  } catch (e) {
    console.error('FCM send error:', e);
  }
  return { successes: successes.length, toRemove };
}
