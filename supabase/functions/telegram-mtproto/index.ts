import "jsr:@supabase/functions-js/edge-runtime.d.ts";
import { MemoryStorage, TelegramClient, tl } from "jsr:@mtcute/web@0.32.8";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
};

function jsonResponse(data: unknown, status = 200): Response {
  return new Response(JSON.stringify(data), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json" },
  });
}

async function resolveTargetPeer(tg: TelegramClient, chatId: string | number) {
  const raw = String(chatId ?? "").trim();
  if (!raw || raw === "me" || raw === "self") return "me";
  if (raw.startsWith("@") || raw.startsWith("+")) return raw;

  // Populate peer access_hash cache in MemoryStorage before resolving numeric IDs or display names
  const numeric = /^-?\d+$/.test(raw) ? Number(raw) : null;
  const lower = raw.toLowerCase();

  for await (const dialog of tg.iterDialogs({ limit: 100 })) {
    if (numeric !== null && dialog.chat.id === numeric) {
      return dialog.chat.inputPeer;
    }
    const name = (dialog.chat.displayName ?? "").toLowerCase();
    const uname = (dialog.chat.username ?? "").toLowerCase();
    if (name === lower || (uname && uname === lower.replace(/^@/, ""))) {
      return dialog.chat.inputPeer;
    }
  }

  if (numeric !== null) return numeric;

  for await (const dialog of tg.iterDialogs({ limit: 150 })) {
    const name = (dialog.chat.displayName ?? "").toLowerCase();
    if (name.includes(lower)) {
      return dialog.chat.inputPeer;
    }
  }

  return raw;
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") {
    return new Response("ok", { headers: corsHeaders });
  }

  let tg: TelegramClient | null = null;
  try {
    const body = await req.json();
    const action = String(body.action ?? "").trim();
    const apiId = Number(body.apiId);
    const apiHash = String(body.apiHash ?? "").trim();

    if (!apiId || !apiHash) {
      return jsonResponse({ ok: false, error: "apiId and apiHash are required" }, 400);
    }

    tg = new TelegramClient({
      apiId,
      apiHash,
      storage: new MemoryStorage(),
      disableUpdates: true,
    });

    if (action === "send_code") {
      const phone = String(body.phone ?? "").trim();
      if (!phone) return jsonResponse({ ok: false, error: "phone is required" }, 400);

      await tg.connect();
      const sent = await tg.sendCode({ phone });
      const pendingSession = await tg.exportSession();
      return jsonResponse({
        ok: true,
        status: "code_sent",
        phoneCodeHash: sent.phoneCodeHash,
        pendingSession,
      });
    }

    if (action === "sign_in") {
      const phone = String(body.phone ?? "").trim();
      const phoneCodeHash = String(body.phoneCodeHash ?? "").trim();
      const phoneCode = String(body.phoneCode ?? "").trim();
      const pendingSession = String(body.pendingSession ?? "").trim();

      if (!phone || !phoneCodeHash || !phoneCode || !pendingSession) {
        return jsonResponse({ ok: false, error: "phone, phoneCodeHash, phoneCode, and pendingSession are required" }, 400);
      }

      await tg.importSession(pendingSession, true);
      await tg.connect();

      try {
        const user = await tg.signIn({ phone, phoneCodeHash, phoneCode });
        const sessionString = await tg.exportSession();
        return jsonResponse({
          ok: true,
          status: "authenticated",
          sessionString,
          user: {
            id: user.id,
            username: user.username ?? "",
            displayName: user.displayName,
          },
        });
      } catch (err) {
        if (tl.RpcError.is(err, "SESSION_PASSWORD_NEEDED")) {
          const updatedPending = await tg.exportSession();
          let passwordHint = "";
          try {
            const pwdInfo = await tg.call({ _: "account.getPassword" });
            passwordHint = pwdInfo?.hint ?? "";
          } catch {
            // ignore hint error
          }
          return jsonResponse({
            ok: true,
            status: "need_password",
            pendingSession: updatedPending,
            passwordHint,
          });
        }
        throw err;
      }
    }

    if (action === "check_password") {
      const password = String(body.password ?? "").replace(/[\r\n]+$/g, "");
      const pendingSession = String(body.pendingSession ?? "").trim();
      if (!password || !pendingSession) {
        return jsonResponse({ ok: false, error: "password and pendingSession are required" }, 400);
      }

      await tg.importSession(pendingSession, true);
      await tg.connect();
      const user = await tg.checkPassword(password);
      const sessionString = await tg.exportSession();
      return jsonResponse({
        ok: true,
        status: "authenticated",
        sessionString,
        user: {
          id: user.id,
          username: user.username ?? "",
          displayName: user.displayName,
        },
      });
    }

    // All remaining actions require an authenticated sessionString
    const sessionString = String(body.sessionString ?? "").trim();
    if (!sessionString) {
      return jsonResponse({ ok: false, error: "sessionString is required" }, 401);
    }

    await tg.importSession(sessionString, true);
    await tg.connect();

    if (action === "get_me") {
      const me = await tg.getMe();
      return jsonResponse({
        ok: true,
        user: {
          id: me.id,
          username: me.username ?? "",
          displayName: me.displayName,
          phone: me.phoneNumber ?? "",
        },
      });
    }

    if (action === "list_dialogs") {
      const limit = Math.min(Math.max(Number(body.limit ?? 25), 1), 80);
      const query = String(body.query ?? "").trim().toLowerCase();
      const unreadOnly = Boolean(body.unreadOnly ?? false);

      const chats = [];
      for await (const d of tg.iterDialogs({ limit: query || unreadOnly ? 100 : limit })) {
        if (unreadOnly && d.unreadCount <= 0) continue;
        const title = d.chat.displayName ?? "";
        const username = d.chat.username ?? "";
        if (query && !title.toLowerCase().includes(query) && !username.toLowerCase().includes(query)) continue;

        chats.push({
          id: d.chat.id,
          title,
          username,
          type: d.chat.chatType,
          unreadCount: d.unreadCount,
          lastMessage: d.lastMessage?.text?.slice(0, 220) ?? "",
          lastDate: d.lastMessage?.date?.toISOString() ?? "",
        });
        if (chats.length >= limit) break;
      }
      return jsonResponse({ ok: true, count: chats.length, chats });
    }

    if (action === "get_history") {
      const chatId = body.chatId;
      if (!chatId) return jsonResponse({ ok: false, error: "chatId is required" }, 400);
      const limit = Math.min(Math.max(Number(body.limit ?? 25), 1), 80);
      const query = String(body.query ?? "").trim().toLowerCase();

      const peer = await resolveTargetPeer(tg, chatId);
      const history = await tg.getHistory(peer, { limit: query ? 100 : limit });
      const messages = [];

      for (const m of history) {
        const text = m.text ?? "";
        if (query && !text.toLowerCase().includes(query)) continue;
        messages.push({
          id: m.id,
          date: m.date?.toISOString() ?? "",
          sender: m.sender?.displayName ?? "Unknown",
          outgoing: m.isOutgoing,
          text: text.slice(0, 1200),
        });
        if (messages.length >= limit) break;
      }
      return jsonResponse({ ok: true, count: messages.length, messages });
    }

    if (action === "search_messages") {
      const query = String(body.query ?? "").trim();
      if (!query) return jsonResponse({ ok: false, error: "query is required" }, 400);
      const limit = Math.min(Math.max(Number(body.limit ?? 25), 1), 60);

      const results = [];
      const found = await tg.searchGlobal({ query, limit });
      for (const m of found) {
        results.push({
          id: m.id,
          chatId: m.chat?.id ?? null,
          chatTitle: m.chat?.displayName ?? "",
          sender: m.sender?.displayName ?? "",
          date: m.date?.toISOString() ?? "",
          text: (m.text ?? "").slice(0, 800),
        });
      }
      return jsonResponse({ ok: true, count: results.length, messages: results });
    }

    if (action === "send_message") {
      const chatId = body.chatId;
      const text = String(body.text ?? "").trim();
      const replyTo = body.replyToMessageId ? Number(body.replyToMessageId) : undefined;
      if (!chatId || !text) {
        return jsonResponse({ ok: false, error: "chatId and text are required" }, 400);
      }

      const peer = await resolveTargetPeer(tg, chatId);
      const sent = await tg.sendText(peer, text, replyTo ? { replyTo } : undefined);
      return jsonResponse({
        ok: true,
        sent: true,
        messageId: sent.id,
        chatId: sent.chat?.id ?? chatId,
      });
    }

    return jsonResponse({ ok: false, error: `Unknown action '${action}'` }, 400);
  } catch (err) {
    const message = err instanceof Error ? err.message : String(err);
    return jsonResponse({ ok: false, error: message }, 500);
  } finally {
    if (tg) {
      try {
        await tg.close();
      } catch {
        // ignore close errors
      }
    }
  }
});