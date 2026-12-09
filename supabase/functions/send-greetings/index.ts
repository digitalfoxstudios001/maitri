import "jsr:@supabase/functions-js/edge-runtime.d.ts";
import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
import { importPKCS8, SignJWT } from "npm:jose@5.9.6";

async function firebaseAccessToken(sa: Record<string, string>) {
  const key = await importPKCS8(sa.private_key, "RS256");
  const now = Math.floor(Date.now() / 1000);
  const assertion = await new SignJWT({ scope: "https://www.googleapis.com/auth/firebase.messaging" })
    .setProtectedHeader({ alg: "RS256", typ: "JWT" }).setIssuer(sa.client_email).setSubject(sa.client_email)
    .setAudience("https://oauth2.googleapis.com/token").setIssuedAt(now).setExpirationTime(now + 3600).sign(key);
  const response = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST", headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({ grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer", assertion }),
  });
  const body = await response.json();
  if (!response.ok) throw new Error(body.error_description || "Firebase OAuth failed.");
  return body.access_token as string;
}

function localDateParts(timeZone: string) {
  const parts = new Intl.DateTimeFormat("en-CA", {
    timeZone, year: "numeric", month: "2-digit", day: "2-digit",
  }).formatToParts(new Date());
  const value = (type: string) => parts.find((part) => part.type === type)?.value ?? "";
  return { year: Number(value("year")), month: value("month"), day: value("day") };
}

Deno.serve(async (req) => {
  if (req.method !== "POST") return new Response("Method not allowed", { status: 405 });
  const expected = Deno.env.get("MAITRI_CRON_SECRET");
  if (!expected || req.headers.get("x-maitri-cron-secret") !== expected) {
    return Response.json({ error: "Unauthorized" }, { status: 401 });
  }
  try {
    const url = Deno.env.get("SUPABASE_URL")!;
    const service = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
    const admin = createClient(url, service);
    const saText = Deno.env.get("FIREBASE_SERVICE_ACCOUNT_JSON");
    if (!saText) throw new Error("Firebase service account secret is not configured.");
    const sa = JSON.parse(saText);
    const projectId = sa.project_id || Deno.env.get("FIREBASE_PROJECT_ID");
    if (!projectId) throw new Error("Firebase project ID is missing.");
    const accessToken = await firebaseAccessToken(sa);

    const { data: profiles, error } = await admin.from("profiles")
      .select("id,username,display_name,date_of_birth,anniversary_date,receive_birthday_greetings,receive_anniversary_greetings,timezone_name")
      .or("and(receive_birthday_greetings.eq.true,date_of_birth.not.is.null),and(receive_anniversary_greetings.eq.true,anniversary_date.not.is.null)");
    if (error) throw error;

    let sent = 0, skipped = 0, failed = 0;
    for (const profile of profiles ?? []) {
      let today;
      try { today = localDateParts(profile.timezone_name || "Asia/Kolkata"); }
      catch { skipped++; continue; }
      const types = [
        { type: "birthday", date: profile.date_of_birth, enabled: profile.receive_birthday_greetings, title: "Birthday today 🎂", body: `${profile.display_name || profile.username || "Your friend"} has a birthday today. Send your wishes!` },
        { type: "anniversary", date: profile.anniversary_date, enabled: profile.receive_anniversary_greetings, title: "Anniversary today 💐", body: `${profile.display_name || profile.username || "Your friend"} is celebrating an anniversary today. Send your wishes!` },
      ];
      for (const item of types) {
        if (!item.enabled || !item.date) continue;
        const date = String(item.date).slice(0, 10);
        const [month, day] = date.slice(5, 10).split("-");
        if (month !== today.month || day !== today.day) continue;
        const { data: relations, error: relationError } = await admin.from("friend_requests")
          .select("sender_id,receiver_id").eq("status", "accepted")
          .or(`sender_id.eq.${profile.id},receiver_id.eq.${profile.id}`);
        if (relationError) { failed++; continue; }
        const friendIds = [...new Set((relations ?? []).map((r) => r.sender_id === profile.id ? r.receiver_id : r.sender_id))];
        for (const recipientId of friendIds) {
          const { data: prior } = await admin.from("greeting_push_deliveries").select("id")
            .eq("profile_id", profile.id).eq("recipient_id", recipientId).eq("greeting_type", item.type)
            .eq("event_year", today.year).maybeSingle();
          if (prior) { skipped++; continue; }
          const { data: tokens, error: tokenError } = await admin.from("device_push_tokens")
            .select("token").eq("user_id", recipientId);
          if (tokenError) { failed++; continue; }
          if (!tokens?.length) { skipped++; continue; }
          let recipientSent = 0;
          for (const token of tokens) {
            const response = await fetch(`https://fcm.googleapis.com/v1/projects/${projectId}/messages:send`, {
              method: "POST", headers: { Authorization: `Bearer ${accessToken}`, "Content-Type": "application/json" },
              body: JSON.stringify({ message: {
                token: token.token,
                data: { type: "friend_greeting", greeting_type: item.type, profile_id: profile.id, title: item.title, body: item.body },
                android: { priority: "HIGH", ttl: "86400s" },
              } }),
            });
            if (response.ok) recipientSent++;
            else { failed++; await response.text(); }
          }
          if (recipientSent > 0) {
            const { error: insertError } = await admin.from("greeting_push_deliveries").insert({
              profile_id: profile.id, recipient_id: recipientId, greeting_type: item.type, event_year: today.year,
            });
            if (!insertError) sent++;
            else if (insertError.code !== "23505") failed++;
          }
        }
      }
    }
    return Response.json({ sent, skipped, failed });
  } catch (error) {
    return Response.json({ error: error instanceof Error ? error.message : "Greeting dispatch failed." }, { status: 500 });
  }
});
