import "jsr:@supabase/functions-js/edge-runtime.d.ts";
import { createClient } from "jsr:@supabase/supabase-js@2";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type, x-zero-passcode",
  "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
};

interface ServiceAccount {
  project_id: string;
  client_email: string;
  private_key: string;
  token_uri?: string;
}

function jsonResponse(data: unknown, status = 200): Response {
  return new Response(JSON.stringify(data), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json" },
  });
}

function base64UrlEncode(input: Uint8Array | string): string {
  const bytes = typeof input === "string" ? new TextEncoder().encode(input) : input;
  let binary = "";
  for (let i = 0; i < bytes.length; i++) {
    binary += String.fromCharCode(bytes[i]);
  }
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

function pemToArrayBuffer(pem: string): ArrayBuffer {
  const cleaned = pem
    .replace(/-----BEGIN PRIVATE KEY-----/g, "")
    .replace(/-----END PRIVATE KEY-----/g, "")
    .replace(/\s+/g, "");
  const binary = atob(cleaned);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) {
    bytes[i] = binary.charCodeAt(i);
  }
  return bytes.buffer;
}

function timingSafeEqualStr(a: string, b: string): boolean {
  const enc = new TextEncoder();
  const ab = enc.encode(a);
  const bb = enc.encode(b);
  if (ab.length !== bb.length) return false;
  let diff = 0;
  for (let i = 0; i < ab.length; i++) {
    diff |= ab[i] ^ bb[i];
  }
  return diff === 0;
}

async function verifyMetaSignature(rawBody: string, signatureHeader: string | null): Promise<boolean> {
  const appSecret = Deno.env.get("META_APP_SECRET") ?? "";
  if (!appSecret) return true; // Optional: set META_APP_SECRET in secrets to strictly enforce HMAC
  if (!signatureHeader || !signatureHeader.startsWith("sha256=")) return false;

  const expectedHex = signatureHeader.slice("sha256=".length).toLowerCase();
  const key = await crypto.subtle.importKey(
    "raw",
    new TextEncoder().encode(appSecret),
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"]
  );
  const sig = await crypto.subtle.sign("HMAC", key, new TextEncoder().encode(rawBody));
  const actualHex = Array.from(new Uint8Array(sig))
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
  return timingSafeEqualStr(actualHex, expectedHex);
}

async function getFirebaseAccessToken(sa: ServiceAccount): Promise<string> {
  const now = Math.floor(Date.now() / 1000);
  const tokenUri = sa.token_uri || "https://oauth2.googleapis.com/token";
  const headerB64 = base64UrlEncode(JSON.stringify({ alg: "RS256", typ: "JWT" }));
  const claimB64 = base64UrlEncode(
    JSON.stringify({
      iss: sa.client_email,
      scope: "https://www.googleapis.com/auth/firebase.messaging",
      aud: tokenUri,
      iat: now,
      exp: now + 3600,
    })
  );
  const signingInput = `${headerB64}.${claimB64}`;

  const cryptoKey = await crypto.subtle.importKey(
    "pkcs8",
    pemToArrayBuffer(sa.private_key),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"]
  );
  const signature = await crypto.subtle.sign(
    "RSASSA-PKCS1-v1_5",
    cryptoKey,
    new TextEncoder().encode(signingInput)
  );
  const jwt = `${signingInput}.${base64UrlEncode(new Uint8Array(signature))}`;

  const form = new URLSearchParams({
    grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
    assertion: jwt,
  });

  const resp = await fetch(tokenUri, {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: form.toString(),
  });
  const json = await resp.json();
  if (!resp.ok || !json.access_token) {
    throw new Error(`OAuth2 token error: ${JSON.stringify(json)}`);
  }
  return String(json.access_token);
}

async function sendFcmDataPush(
  fcmToken: string,
  payload: Record<string, string>
): Promise<{ messageId: string }> {
  const rawSa = Deno.env.get("FIREBASE_SERVICE_ACCOUNT_JSON");
  if (!rawSa) {
    throw new Error("Missing FIREBASE_SERVICE_ACCOUNT_JSON secret in Supabase.");
  }
  const sa = JSON.parse(rawSa) as ServiceAccount;
  const accessToken = await getFirebaseAccessToken(sa);

  const fcmResp = await fetch(
    `https://fcm.googleapis.com/v1/projects/${sa.project_id}/messages:send`,
    {
      method: "POST",
      headers: {
        Authorization: `Bearer ${accessToken}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({
        message: {
          token: fcmToken,
          data: payload,
          android: {
            priority: "HIGH",
          },
        },
      }),
    }
  );

  const fcmJson = await fcmResp.json();
  if (!fcmResp.ok) {
    throw new Error(`FCM send failed (${fcmResp.status}): ${JSON.stringify(fcmJson)}`);
  }
  return { messageId: String(fcmJson.name ?? "") };
}

function getSupabaseAdmin() {
  const url = Deno.env.get("SUPABASE_URL") ?? "";
  const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  if (!url || !serviceKey) {
    throw new Error("Missing SUPABASE_URL or SUPABASE_SERVICE_ROLE_KEY runtime env.");
  }
  return createClient(url, serviceKey, { auth: { persistSession: false } });
}
async function syncMetaInbox(
  supabase: ReturnType<typeof getSupabaseAdmin>,
  preferredDeviceId: string | null,
  pushNewViaFcm: boolean
): Promise<{ synced: number; pushed: number; skipped?: string }> {
  const pageToken = (Deno.env.get("META_PAGE_ACCESS_TOKEN") ?? "").trim();
  if (!pageToken) {
    return { synced: 0, pushed: 0, skipped: "missing_meta_page_token" };
  }

  let targetDevice = null;
  if (preferredDeviceId) {
    const cleanDev = preferredDeviceId.split(":")[0].trim();
    const { data } = await supabase
      .from("zero_chat_devices")
      .select("*")
      .eq("device_id", cleanDev)
      .maybeSingle();
    targetDevice = data;
  }
  if (!targetDevice) {
    const { data } = await supabase
      .from("zero_chat_devices")
      .select("*")
      .order("last_seen_at", { ascending: false })
      .limit(1)
      .maybeSingle();
    targetDevice = data;
  }
  if (!targetDevice) {
    return { synced: 0, pushed: 0, skipped: "no_registered_device" };
  }

  const fields = encodeURIComponent("id,updated_time,messages.limit(10){message,from,created_time}");
  const metaUrl = `https://graph.facebook.com/v21.0/me/conversations?fields=${fields}&access_token=${encodeURIComponent(pageToken)}`;
  const metaResp = await fetch(metaUrl);
  const metaJson = await metaResp.json();
  if (!metaResp.ok) {
    throw new Error(`Meta Graph error (${metaResp.status}): ${JSON.stringify(metaJson)}`);
  }

  const { data: existingRows } = await supabase
    .from("zero_chat_messages")
    .select("fcm_message_id")
    .eq("recipient_device_id", targetDevice.device_id)
    .like("fcm_message_id", "meta:%")
    .order("created_at", { ascending: false })
    .limit(200);

  const seenMetaIds = new Set<string>();
  for (const row of existingRows ?? []) {
    const val = String(row.fcm_message_id ?? "");
    if (val.startsWith("meta:")) {
      const mId = val.slice(5).split("|")[0].trim();
      if (mId) seenMetaIds.add(mId);
    }
  }

  const candidates: Array<{ metaId: string; senderId: string; senderName: string; text: string; createdTime: string }> = [];
  const conversations = Array.isArray(metaJson?.data) ? metaJson.data : [];
  for (const conv of conversations) {
    const msgs = Array.isArray(conv?.messages?.data) ? conv.messages.data : [];
    for (const m of msgs) {
      const metaId = String(m?.id ?? "").trim();
      const text = String(m?.message ?? "").trim();
      const senderId = String(m?.from?.id ?? "meta_user").trim();
      const senderName = String(m?.from?.name ?? "Meta User").trim();
      const createdTime = String(m?.created_time ?? "").trim();
      if (!metaId || !text || seenMetaIds.has(metaId)) continue;
      candidates.push({ metaId, senderId, senderName, text, createdTime });
      seenMetaIds.add(metaId);
    }
  }

  // Insert oldest -> newest so chat history stays chronological
  candidates.reverse();

  let synced = 0;
  let pushed = 0;
  const maxPushCount = 3;

  for (let i = 0; i < candidates.length; i++) {
    const item = candidates[i];
    const shouldPush = pushNewViaFcm && (candidates.length - i) <= maxPushCount;
    const rowPayload: Record<string, unknown> = {
      sender_device_id: `meta:${item.senderId}`,
      recipient_device_id: targetDevice.device_id,
      body: item.text,
      transport: "meta_sync",
      status: shouldPush ? "queued" : "db_only",
      fcm_message_id: `meta:${item.metaId}`,
    };
    if (item.createdTime) {
      const parsedDate = new Date(item.createdTime);
      if (!Number.isNaN(parsedDate.getTime())) {
        rowPayload.created_at = parsedDate.toISOString();
      }
    }

    const { data: inserted, error: insErr } = await supabase
      .from("zero_chat_messages")
      .insert(rowPayload)
      .select("id")
      .single();

    if (insErr) {
      console.error("[zero-chat] meta_sync insert failed:", insErr);
      continue;
    }
    synced++;

    if (shouldPush && inserted?.id && targetDevice.fcm_token) {
      try {
        const encoder = new TextEncoder();
        const bytes = encoder.encode(item.text).length;
        const previewText = bytes > 3400 ? item.text.slice(0, 1200) : item.text;
        const fcmRes = await sendFcmDataPush(targetDevice.fcm_token, {
          type: "zero_chat",
          id: String(inserted.id),
          sender_name: `${item.senderName} (Meta)`,
          sender_device_id: `meta:${item.senderId}`,
          body: previewText,
          transport: "meta_sync",
          ts: String(Date.now()),
          is_truncated: bytes > 3400 ? "true" : "false",
          byte_size: String(bytes),
        });
        pushed++;
        await supabase
          .from("zero_chat_messages")
          .update({ status: "pushed", fcm_message_id: `meta:${item.metaId}|${fcmRes.messageId}` })
          .eq("id", inserted.id);
      } catch (pushErr) {
        const errMsg = pushErr instanceof Error ? pushErr.message : String(pushErr);
        await supabase
          .from("zero_chat_messages")
          .update({ status: "failed", error_message: errMsg })
          .eq("id", inserted.id);
      }
    }
  }

  return { synced, pushed };
}
async function syncMetaInbox(
  supabase: ReturnType<typeof getSupabaseAdmin>,
  preferredDeviceId: string | null,
  pushNewViaFcm: boolean
): Promise<{ synced: number; pushed: number; skipped?: string }> {
  const pageToken = (Deno.env.get("META_PAGE_ACCESS_TOKEN") ?? "").trim();
  if (!pageToken) {
    return { synced: 0, pushed: 0, skipped: "missing_meta_page_token" };
  }

  let targetDevice = null;
  if (preferredDeviceId) {
    const cleanDev = preferredDeviceId.split(":")[0].trim();
    const { data } = await supabase
      .from("zero_chat_devices")
      .select("*")
      .eq("device_id", cleanDev)
      .maybeSingle();
    targetDevice = data;
  }
  if (!targetDevice) {
    const { data } = await supabase
      .from("zero_chat_devices")
      .select("*")
      .order("last_seen_at", { ascending: false })
      .limit(1)
      .maybeSingle();
    targetDevice = data;
  }
  if (!targetDevice) {
    return { synced: 0, pushed: 0, skipped: "no_registered_device" };
  }

  const fields = encodeURIComponent("id,updated_time,messages.limit(10){message,from,created_time}");
  const metaUrl = `https://graph.facebook.com/v21.0/me/conversations?fields=${fields}&access_token=${encodeURIComponent(pageToken)}`;
  const metaResp = await fetch(metaUrl);
  const metaJson = await metaResp.json();
  if (!metaResp.ok) {
    throw new Error(`Meta Graph error (${metaResp.status}): ${JSON.stringify(metaJson)}`);
  }

  const { data: existingRows } = await supabase
    .from("zero_chat_messages")
    .select("fcm_message_id")
    .eq("recipient_device_id", targetDevice.device_id)
    .like("fcm_message_id", "meta:%")
    .order("created_at", { ascending: false })
    .limit(200);

  const seenMetaIds = new Set<string>();
  for (const row of existingRows ?? []) {
    const val = String(row.fcm_message_id ?? "");
    if (val.startsWith("meta:")) {
      const mId = val.slice(5).split("|")[0].trim();
      if (mId) seenMetaIds.add(mId);
    }
  }

  const candidates: Array<{ metaId: string; senderId: string; senderName: string; text: string; createdTime: string }> = [];
  const conversations = Array.isArray(metaJson?.data) ? metaJson.data : [];
  for (const conv of conversations) {
    const msgs = Array.isArray(conv?.messages?.data) ? conv.messages.data : [];
    for (const m of msgs) {
      const metaId = String(m?.id ?? "").trim();
      const text = String(m?.message ?? "").trim();
      const senderId = String(m?.from?.id ?? "meta_user").trim();
      const senderName = String(m?.from?.name ?? "Meta User").trim();
      const createdTime = String(m?.created_time ?? "").trim();
      if (!metaId || !text || seenMetaIds.has(metaId)) continue;
      candidates.push({ metaId, senderId, senderName, text, createdTime });
      seenMetaIds.add(metaId);
    }
  }

  // Insert oldest -> newest so chat history stays chronological
  candidates.reverse();

  let synced = 0;
  let pushed = 0;
  const maxPushCount = 3;

  for (let i = 0; i < candidates.length; i++) {
    const item = candidates[i];
    const shouldPush = pushNewViaFcm && (candidates.length - i) <= maxPushCount;
    const rowPayload: Record<string, unknown> = {
      sender_device_id: `meta:${item.senderId}`,
      recipient_device_id: targetDevice.device_id,
      body: item.text,
      transport: "meta_sync",
      status: shouldPush ? "queued" : "db_only",
      fcm_message_id: `meta:${item.metaId}`,
    };
    if (item.createdTime) {
      const parsedDate = new Date(item.createdTime);
      if (!Number.isNaN(parsedDate.getTime())) {
        rowPayload.created_at = parsedDate.toISOString();
      }
    }

    const { data: inserted, error: insErr } = await supabase
      .from("zero_chat_messages")
      .insert(rowPayload)
      .select("id")
      .single();

    if (insErr) {
      console.error("[zero-chat] meta_sync insert failed:", insErr);
      continue;
    }
    synced++;

    if (shouldPush && inserted?.id && targetDevice.fcm_token) {
      try {
        const encoder = new TextEncoder();
        const bytes = encoder.encode(item.text).length;
        const previewText = bytes > 3400 ? item.text.slice(0, 1200) : item.text;
        const fcmRes = await sendFcmDataPush(targetDevice.fcm_token, {
          type: "zero_chat",
          id: String(inserted.id),
          sender_name: `${item.senderName} (Meta)`,
          sender_device_id: `meta:${item.senderId}`,
          body: previewText,
          transport: "meta_sync",
          ts: String(Date.now()),
          is_truncated: bytes > 3400 ? "true" : "false",
          byte_size: String(bytes),
        });
        pushed++;
        await supabase
          .from("zero_chat_messages")
          .update({ status: "pushed", fcm_message_id: `meta:${item.metaId}|${fcmRes.messageId}` })
          .eq("id", inserted.id);
      } catch (pushErr) {
        const errMsg = pushErr instanceof Error ? pushErr.message : String(pushErr);
        await supabase
          .from("zero_chat_messages")
          .update({ status: "failed", error_message: errMsg })
          .eq("id", inserted.id);
      }
    }
  }

  return { synced, pushed };
}
async function syncMetaInbox(
  supabase: ReturnType<typeof getSupabaseAdmin>,
  preferredDeviceId: string | null,
  pushNewViaFcm: boolean
): Promise<{ synced: number; pushed: number; skipped?: string }> {
  const pageToken = (Deno.env.get("META_PAGE_ACCESS_TOKEN") ?? "").trim();
  if (!pageToken) {
    return { synced: 0, pushed: 0, skipped: "missing_meta_page_token" };
  }

  let targetDevice = null;
  if (preferredDeviceId) {
    const cleanDev = preferredDeviceId.split(":")[0].trim();
    const { data } = await supabase
      .from("zero_chat_devices")
      .select("*")
      .eq("device_id", cleanDev)
      .maybeSingle();
    targetDevice = data;
  }
  if (!targetDevice) {
    const { data } = await supabase
      .from("zero_chat_devices")
      .select("*")
      .order("last_seen_at", { ascending: false })
      .limit(1)
      .maybeSingle();
    targetDevice = data;
  }
  if (!targetDevice) {
    return { synced: 0, pushed: 0, skipped: "no_registered_device" };
  }

  const fields = encodeURIComponent("id,updated_time,messages.limit(10){message,from,created_time}");
  const metaUrl = `https://graph.facebook.com/v21.0/me/conversations?fields=${fields}&access_token=${encodeURIComponent(pageToken)}`;
  const metaResp = await fetch(metaUrl);
  const metaJson = await metaResp.json();
  if (!metaResp.ok) {
    throw new Error(`Meta Graph error (${metaResp.status}): ${JSON.stringify(metaJson)}`);
  }

  const { data: existingRows } = await supabase
    .from("zero_chat_messages")
    .select("fcm_message_id")
    .eq("recipient_device_id", targetDevice.device_id)
    .like("fcm_message_id", "meta:%")
    .order("created_at", { ascending: false })
    .limit(200);

  const seenMetaIds = new Set<string>();
  for (const row of existingRows ?? []) {
    const val = String(row.fcm_message_id ?? "");
    if (val.startsWith("meta:")) {
      const mId = val.slice(5).split("|")[0].trim();
      if (mId) seenMetaIds.add(mId);
    }
  }

  const candidates: Array<{ metaId: string; senderId: string; senderName: string; text: string; createdTime: string }> = [];
  const conversations = Array.isArray(metaJson?.data) ? metaJson.data : [];
  for (const conv of conversations) {
    const msgs = Array.isArray(conv?.messages?.data) ? conv.messages.data : [];
    for (const m of msgs) {
      const metaId = String(m?.id ?? "").trim();
      const text = String(m?.message ?? "").trim();
      const senderId = String(m?.from?.id ?? "meta_user").trim();
      const senderName = String(m?.from?.name ?? "Meta User").trim();
      const createdTime = String(m?.created_time ?? "").trim();
      if (!metaId || !text || seenMetaIds.has(metaId)) continue;
      candidates.push({ metaId, senderId, senderName, text, createdTime });
      seenMetaIds.add(metaId);
    }
  }

  // Insert oldest -> newest so chat history stays chronological
  candidates.reverse();

  let synced = 0;
  let pushed = 0;
  const maxPushCount = 3;

  for (let i = 0; i < candidates.length; i++) {
    const item = candidates[i];
    const shouldPush = pushNewViaFcm && (candidates.length - i) <= maxPushCount;
    const rowPayload: Record<string, unknown> = {
      sender_device_id: `meta:${item.senderId}`,
      recipient_device_id: targetDevice.device_id,
      body: item.text,
      transport: "meta_sync",
      status: shouldPush ? "queued" : "db_only",
      fcm_message_id: `meta:${item.metaId}`,
    };
    if (item.createdTime) {
      const parsedDate = new Date(item.createdTime);
      if (!Number.isNaN(parsedDate.getTime())) {
        rowPayload.created_at = parsedDate.toISOString();
      }
    }

    const { data: inserted, error: insErr } = await supabase
      .from("zero_chat_messages")
      .insert(rowPayload)
      .select("id")
      .single();

    if (insErr) {
      console.error("[zero-chat] meta_sync insert failed:", insErr);
      continue;
    }
    synced++;

    if (shouldPush && inserted?.id && targetDevice.fcm_token) {
      try {
        const encoder = new TextEncoder();
        const bytes = encoder.encode(item.text).length;
        const previewText = bytes > 3400 ? item.text.slice(0, 1200) : item.text;
        const fcmRes = await sendFcmDataPush(targetDevice.fcm_token, {
          type: "zero_chat",
          id: String(inserted.id),
          sender_name: `${item.senderName} (Meta)`,
          sender_device_id: `meta:${item.senderId}`,
          body: previewText,
          transport: "meta_sync",
          ts: String(Date.now()),
          is_truncated: bytes > 3400 ? "true" : "false",
          byte_size: String(bytes),
        });
        pushed++;
        await supabase
          .from("zero_chat_messages")
          .update({ status: "pushed", fcm_message_id: `meta:${item.metaId}|${fcmRes.messageId}` })
          .eq("id", inserted.id);
      } catch (pushErr) {
        const errMsg = pushErr instanceof Error ? pushErr.message : String(pushErr);
        await supabase
          .from("zero_chat_messages")
          .update({ status: "failed", error_message: errMsg })
          .eq("id", inserted.id);
      }
    }
  }

  return { synced, pushed };
}

Deno.serve(async (req: Request) => {
  const reqId = crypto.randomUUID().slice(0, 8);
  const ua = req.headers.get("user-agent") ?? "unknown";
  console.log(`[zero-chat][${reqId}] ${req.method} hit | ua="${ua.slice(0, 80)}" | hasSig=${req.headers.has("x-hub-signature-256")} | hasPass=${req.headers.has("x-zero-passcode")}`);

  if (req.method === "OPTIONS") {
    return new Response("ok", { headers: corsHeaders });
  }

  // 1. Meta Messenger Webhook Verification (GET)
  if (req.method === "GET") {
    const url = new URL(req.url);
    const mode = url.searchParams.get("hub.mode");
    const token = url.searchParams.get("hub.verify_token");
    const challenge = url.searchParams.get("hub.challenge") ?? "";
    const verifyToken = Deno.env.get("META_VERIFY_TOKEN") ?? "";
    const matched = Boolean(mode === "subscribe" && verifyToken && token && timingSafeEqualStr(token, verifyToken));
    console.log(`[zero-chat][${reqId}] GET verify | mode=${mode} | hasVerifySecret=${Boolean(verifyToken)} | matched=${matched}`);

    if (matched) {
      return new Response(challenge, { status: 200 });
    }
    return new Response("Verification failed", { status: 403 });
  }

  if (req.method !== "POST") {
    console.warn(`[zero-chat][${reqId}] Rejected method ${req.method}`);
    return jsonResponse({ ok: false, error: "Method not allowed" }, 405);
  }

  try {
    const rawBody = await req.text();
    const body = rawBody ? JSON.parse(rawBody) : {};
    console.log(`[zero-chat][${reqId}] POST parsed | bytes=${rawBody.length} | object=${body?.object ?? "none"} | action=${body?.action ?? "none"}`);
    const supabase = getSupabaseAdmin();

    // 2. Meta Messenger Incoming Webhook (POST object === "page")
    if (body?.object === "page" && Array.isArray(body?.entry)) {
      console.log(`[zero-chat][${reqId}] Meta raw payload: ${rawBody.slice(0, 2000)}`);
      const sigOk = await verifyMetaSignature(rawBody, req.headers.get("x-hub-signature-256"));
      if (!sigOk) {
        console.error(`[zero-chat][${reqId}] Meta signature verification FAILED (check META_APP_SECRET)`);
        return jsonResponse({ ok: false, error: "Invalid Meta signature" }, 403);
      }

      const incomingTexts: Array<{ senderPsid: string; text: string; source: string }> = [];

      for (const entry of body.entry) {
        const messagingEvents = [
          ...(Array.isArray(entry?.messaging) ? entry.messaging : []),
          ...(Array.isArray(entry?.standby) ? entry.standby : []),
        ];
        for (const ev of messagingEvents) {
          const text = String(ev?.message?.text ?? "").trim();
          const senderPsid = String(ev?.sender?.id ?? "meta_user");
          const isEcho = Boolean(ev?.message?.is_echo);
          if (!text) {
            console.log(`[zero-chat][${reqId}] Skipped non-text messaging event keys=${Object.keys(ev ?? {}).join(",")}`);
            continue;
          }
          if (isEcho) {
            console.log(`[zero-chat][${reqId}] Skipped page echo message`);
            continue;
          }
          incomingTexts.push({ senderPsid, text, source: "messaging" });
        }

        const changes = Array.isArray(entry?.changes) ? entry.changes : [];
        for (const ch of changes) {
          if (ch?.field === "messages") {
            const val = ch?.value ?? {};
            const text = String(
              val?.message?.text ??
              val?.text ??
              (typeof val?.message === "string" ? val.message : "") ??
              "Meta Webhook Test Event"
            ).trim();
            const senderPsid = String(val?.sender?.id ?? "meta_test");
            incomingTexts.push({ senderPsid, text, source: "changes_test" });
          }
        }
      }

      console.log(`[zero-chat][${reqId}] Extracted ${incomingTexts.length} Meta text message(s)`);

      for (const msgItem of incomingTexts) {
        const text = msgItem.text;
        const senderPsid = msgItem.senderPsid;

        // Optional routing prefix: "@DeviceName: your message"
        let targetHint: string | null = null;
        let cleanText = text;
        const match = text.match(/^@([^:]{1,40}):\s*([\s\S]+)$/);
        if (match) {
          targetHint = match[1].trim();
          cleanText = match[2].trim();
        }

        let targetDevice = null;
        if (targetHint) {
          const { data } = await supabase
            .from("zero_chat_devices")
            .select("*")
            .ilike("display_name", targetHint)
            .order("last_seen_at", { ascending: false })
            .limit(1)
            .maybeSingle();
          targetDevice = data;
        }
        if (!targetDevice) {
          const { data } = await supabase
            .from("zero_chat_devices")
            .select("*")
            .order("last_seen_at", { ascending: false })
            .limit(1)
            .maybeSingle();
          targetDevice = data;
        }

        if (!targetDevice) {
          console.warn(`[zero-chat][${reqId}] No registered device found in zero_chat_devices; dropping Meta message.`);
          continue;
        }

        const { data: inserted, error: insErr } = await supabase
          .from("zero_chat_messages")
          .insert({
            sender_device_id: `meta:${senderPsid}`,
            recipient_device_id: targetDevice.device_id,
            body: cleanText,
            transport: "meta_webhook",
            status: "queued",
          })
          .select("id")
          .single();

        if (insErr) {
          console.error(`[zero-chat][${reqId}] DB insert error:`, insErr);
          continue;
        }
        console.log(`[zero-chat][${reqId}] Saved Meta msg id=${inserted?.id} (${msgItem.source}) -> target=${targetDevice.display_name}`);

        try {
          const push = await sendFcmDataPush(targetDevice.fcm_token, {
            type: "zero_chat",
            id: String(inserted?.id ?? crypto.randomUUID()),
            sender_name: "Meta Bot Relay",
            body: cleanText,
            transport: "meta_webhook",
            ts: String(Date.now()),
          });
          console.log(`[zero-chat][${reqId}] FCM push OK id=${push.messageId}`);

          if (inserted?.id) {
            await supabase
              .from("zero_chat_messages")
              .update({ status: "pushed", fcm_message_id: push.messageId })
              .eq("id", inserted.id);
          }
        } catch (pushErr) {
          const errStr = pushErr instanceof Error ? pushErr.message : String(pushErr);
          console.error(`[zero-chat][${reqId}] FCM push FAILED:`, errStr);
          if (inserted?.id) {
            await supabase
              .from("zero_chat_messages")
              .update({
                status: "failed",
                error_message: errStr,
              })
              .eq("id", inserted.id);
          }
        }
      }

      return new Response("EVENT_RECEIVED", { status: 200 });
    }

    // 3. Omni Plugin API (Passcode-gated)
    const expectedPasscode = Deno.env.get("ZERO_CHAT_PASSCODE") ?? "";
    const providedPasscode = String(
      req.headers.get("x-zero-passcode") ?? body?.passcode ?? ""
    ).trim();

    if (!expectedPasscode || !providedPasscode || !timingSafeEqualStr(providedPasscode, expectedPasscode)) {
      return jsonResponse({ ok: false, error: "Invalid or missing ZERO_CHAT_PASSCODE" }, 401);
    }

    const action = String(body?.action ?? "").trim();

    if (action === "register") {
      const deviceId = String(body?.device_id ?? "").trim();
      const displayName = String(body?.display_name ?? "Omni Device").trim().slice(0, 60);
      const fcmToken = String(body?.fcm_token ?? "").trim();
      if (!deviceId || !fcmToken) {
        return jsonResponse({ ok: false, error: "device_id and fcm_token are required" }, 400);
      }

      const { error } = await supabase
        .from("zero_chat_devices")
        .upsert(
          {
            device_id: deviceId,
            display_name: displayName || "Omni Device",
            fcm_token: fcmToken,
            last_seen_at: new Date().toISOString(),
          },
          { onConflict: "device_id" }
        );
      if (error) throw error;
      return jsonResponse({ ok: true, registered: true, device_id: deviceId });
    }

    if (action === "list_devices") {
      const { data, error } = await supabase
        .from("zero_chat_devices")
        .select("device_id, display_name, last_seen_at")
        .order("last_seen_at", { ascending: false })
        .limit(50);
      if (error) throw error;
      return jsonResponse({ ok: true, devices: data ?? [] });
    }

    if (action === "list_messages") {
      const deviceId = String(body?.device_id ?? "").trim();
      if (!deviceId) {
        return jsonResponse({ ok: false, error: "device_id is required" }, 400);
      }
      const metaSync = await syncMetaInbox(supabase, deviceId, false).catch((err) => ({
        synced: 0,
        pushed: 0,
        error: err instanceof Error ? err.message : String(err),
      }));
      const { data, error } = await supabase
        .from("zero_chat_messages")
        .select("id, sender_device_id, recipient_device_id, body, transport, status, fcm_message_id, error_message, created_at")
        .or(`recipient_device_id.eq.${deviceId},sender_device_id.eq.${deviceId},sender_device_id.like.${deviceId}:%`)
        .order("created_at", { ascending: false })
        .limit(80);
      if (error) throw error;
      const encoder = new TextEncoder();
      const enriched = (data ?? []).map((m) => ({
        ...m,
        byte_size: encoder.encode(String(m.body ?? "")).length,
      }));
      return jsonResponse({ ok: true, messages: enriched, meta_sync: metaSync });
    }

    if (action === "sync_meta") {
      const deviceId = String(body?.device_id ?? "").trim() || null;
      const pushNew = body?.push !== false;
      const result = await syncMetaInbox(supabase, deviceId, pushNew);
      return jsonResponse({ ok: true, ...result });
    }

    if (action === "send_meta") {
      const pageToken = (Deno.env.get("META_PAGE_ACCESS_TOKEN") ?? "").trim();
      if (!pageToken) {
        return jsonResponse({ ok: false, error: "META_PAGE_ACCESS_TOKEN secret is not set." }, 500);
      }
      const senderDeviceId = String(body?.sender_device_id ?? "").trim() || null;
      const rawRecipient = String(body?.recipient_device_id ?? senderDeviceId ?? "").trim();
      const recipientDeviceId = rawRecipient.split(":")[0].trim();
      const text = String(body?.body ?? "").trim();
      let recipientPsid = String(body?.meta_recipient_id ?? "").trim();

      if (!recipientDeviceId || !text) {
        return jsonResponse({ ok: false, error: "recipient_device_id and body are required" }, 400);
      }

      if (!recipientPsid) {
        const { data: lastMeta } = await supabase
          .from("zero_chat_messages")
          .select("sender_device_id")
          .like("sender_device_id", "meta:%")
          .order("created_at", { ascending: false })
          .limit(1)
          .maybeSingle();
        if (lastMeta?.sender_device_id) {
          recipientPsid = String(lastMeta.sender_device_id).slice(5).trim();
        }
      }

      if (!recipientPsid) {
        return jsonResponse({ ok: false, error: "No Meta sender PSID found yet. Send 1 message in Free FB first and tap Fetch." }, 404);
      }

      const sendResp = await fetch(
        `https://graph.facebook.com/v21.0/me/messages?access_token=${encodeURIComponent(pageToken)}`,
        {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({
            recipient: { id: recipientPsid },
            messaging_type: "RESPONSE",
            message: { text: text.slice(0, 1950) },
          }),
        }
      );
      const sendJson = await sendResp.json();
      if (!sendResp.ok) {
        return jsonResponse(
          { ok: false, error: `Meta send failed (${sendResp.status}): ${JSON.stringify(sendJson)}` },
          502
        );
      }

      const metaMessageId = String(sendJson?.message_id ?? crypto.randomUUID());
      const { data: inserted } = await supabase
        .from("zero_chat_messages")
        .insert({
          sender_device_id: senderDeviceId,
          recipient_device_id: recipientDeviceId,
          body: text,
          transport: "meta_reply",
          status: "pushed",
          fcm_message_id: `meta:${metaMessageId}`,
        })
        .select("id")
        .single();

      return jsonResponse({
        ok: true,
        message_id: inserted?.id ?? null,
        meta_message_id: metaMessageId,
        recipient_psid: recipientPsid,
      });
    }

    if (action === "send_push") {
      const encoder = new TextEncoder();
      const senderDeviceId = String(body?.sender_device_id ?? "").trim() || null;
      const senderName = String(body?.sender_name ?? "Omni Device").trim().slice(0, 60);
      const rawRecipient = String(body?.recipient_device_id ?? senderDeviceId ?? "").trim();
      const recipientDeviceId = rawRecipient.split(":")[0].trim();
      const text = String(body?.body ?? "").trim();
      const fcmEnabled = body?.fcm_enabled !== false;
      const rawDelay = Number(body?.delay_seconds ?? 0);
      const delaySeconds = Number.isFinite(rawDelay)
        ? Math.min(Math.max(Math.round(rawDelay), 0), 60)
        : 0;
      const testMode = String(body?.test_mode ?? "").trim();

      if (!recipientDeviceId || !text) {
        return jsonResponse({ ok: false, error: "recipient_device_id and body are required" }, 400);
      }

      const fullBytes = encoder.encode(text).length;

      // Safe UTF-8 truncation so massive messages never exceed FCM's 4 KB hard cap
      const truncateUtf8 = (input: string, maxBytes: number): string => {
        let used = 0;
        let out = "";
        for (const ch of input) {
          const b = encoder.encode(ch).length;
          if (used + b > maxBytes) break;
          used += b;
          out += ch;
        }
        return out;
      };

      const { data: device, error: devErr } = await supabase
        .from("zero_chat_devices")
        .select("device_id, display_name, fcm_token")
        .eq("device_id", recipientDeviceId)
        .maybeSingle();
      if (devErr) throw devErr;
      if (fcmEnabled && !device?.fcm_token) {
        return jsonResponse({ ok: false, error: "Recipient device not registered." }, 404);
      }

      const transport = fcmEnabled ? "fcm_direct" : "db_fetch";
      const initialStatus = fcmEnabled ? "queued" : "db_only";

      const { data: inserted, error: insErr } = await supabase
        .from("zero_chat_messages")
        .insert({
          sender_device_id: senderDeviceId,
          recipient_device_id: recipientDeviceId,
          body: text,
          transport,
          status: initialStatus,
        })
        .select("id")
        .single();
      if (insErr) throw insErr;

      // Manual fetch test mode: store in DB only, intentionally skip Google FCM
      if (!fcmEnabled) {
        return jsonResponse({
          ok: true,
          db_only: true,
          message_id: inserted.id,
          byte_size: fullBytes,
        });
      }

      const MAX_FCM_BODY_BYTES = 3400;
      const isTruncated = fullBytes > MAX_FCM_BODY_BYTES;
      const fcmBody = isTruncated ? truncateUtf8(text, 2200) : text;

      const executeDispatch = async (): Promise<{ messageId: string }> => {
        if (delaySeconds > 0) {
          await new Promise((resolve) => setTimeout(resolve, delaySeconds * 1000));
        }

        const pushPayload: Record<string, string> = {
          type: "zero_chat",
          id: String(inserted.id),
          sender_name: senderName,
          sender_device_id: senderDeviceId ?? "",
          body: fcmBody,
          transport: "fcm_direct",
          ts: String(Date.now()),
          is_truncated: isTruncated ? "true" : "false",
          byte_size: String(fullBytes),
        };
        if (testMode) {
          pushPayload.test_mode = testMode;
        }

        try {
          const push = await sendFcmDataPush(device!.fcm_token, pushPayload);
          await supabase
            .from("zero_chat_messages")
            .update({ status: "pushed", fcm_message_id: push.messageId })
            .eq("id", inserted.id);
          return push;
        } catch (pushErr) {
          const msg = pushErr instanceof Error ? pushErr.message : String(pushErr);
          await supabase
            .from("zero_chat_messages")
            .update({ status: "failed", error_message: msg })
            .eq("id", inserted.id);
          throw pushErr;
        }
      };

      if (delaySeconds > 0) {
        const edgeRuntime = (
          globalThis as { EdgeRuntime?: { waitUntil: (p: Promise<unknown>) => void } }
        ).EdgeRuntime;
        if (edgeRuntime && typeof edgeRuntime.waitUntil === "function") {
          edgeRuntime.waitUntil(
            executeDispatch().catch(() => {
              // Error already recorded in zero_chat_messages.error_message
            })
          );
          return jsonResponse({
            ok: true,
            queued: true,
            message_id: inserted.id,
            delay_seconds: delaySeconds,
            byte_size: fullBytes,
            preview_only: isTruncated,
            server_time: new Date().toISOString(),
          });
        }
      }

      try {
        const push = await executeDispatch();
        return jsonResponse({
          ok: true,
          message_id: inserted.id,
          fcm_message_id: push.messageId,
          delay_seconds: delaySeconds,
          byte_size: fullBytes,
          preview_only: isTruncated,
        });
      } catch (pushErr) {
        const msg = pushErr instanceof Error ? pushErr.message : String(pushErr);
        return jsonResponse({ ok: false, error: msg }, 502);
      }
    }

    return jsonResponse({ ok: false, error: `Unknown action '${action}'` }, 400);
  } catch (err) {
    const message = err instanceof Error ? err.message : String(err);
    return jsonResponse({ ok: false, error: message }, 500);
  }
});