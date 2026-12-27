import { createClient } from "npm:@supabase/supabase-js@2";

const PRODUCT_IDS = new Set([
  "safego_family_premium_monthly",
  "safego_family_premium_yearly",
]);
const PACKAGE_NAME = "de.safego.app";
const GOOGLE_SCOPE = "https://www.googleapis.com/auth/androidpublisher";

function base64Url(input: Uint8Array | string): string {
  const bytes = typeof input === "string" ? new TextEncoder().encode(input) : input;
  let binary = "";
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary).replace(/=/g, "").replace(/\+/g, "-").replace(/\//g, "_");
}

function pemToBytes(pem: string): Uint8Array {
  const body = pem.replace(/-----BEGIN PRIVATE KEY-----/g, "")
    .replace(/-----END PRIVATE KEY-----/g, "")
    .replace(/\s/g, "");
  const binary = atob(body);
  return Uint8Array.from(binary, (char) => char.charCodeAt(0));
}

async function googleAccessToken(serviceAccount: {
  client_email: string;
  private_key: string;
  token_uri?: string;
}): Promise<string> {
  const now = Math.floor(Date.now() / 1000);
  const header = base64Url(JSON.stringify({ alg: "RS256", typ: "JWT" }));
  const claims = base64Url(JSON.stringify({
    iss: serviceAccount.client_email,
    scope: GOOGLE_SCOPE,
    aud: serviceAccount.token_uri ?? "https://oauth2.googleapis.com/token",
    iat: now,
    exp: now + 3600,
  }));
  const unsigned = header + "." + claims;
  const key = await crypto.subtle.importKey(
    "pkcs8",
    pemToBytes(serviceAccount.private_key),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"],
  );
  const signature = await crypto.subtle.sign(
    "RSASSA-PKCS1-v1_5",
    key,
    new TextEncoder().encode(unsigned),
  );
  const assertion = unsigned + "." + base64Url(new Uint8Array(signature));
  const response = await fetch(serviceAccount.token_uri ?? "https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion,
    }),
  });
  const result = await response.json();
  if (!response.ok || typeof result.access_token !== "string") {
    throw new Error("Google-Zugriffstoken konnte nicht erstellt werden.");
  }
  return result.access_token;
}

async function sha256Hex(value: string): Promise<string> {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value));
  return Array.from(new Uint8Array(digest), (byte) => byte.toString(16).padStart(2, "0")).join("");
}

function json(data: unknown, status = 200): Response {
  return new Response(JSON.stringify(data), {
    status,
    headers: { "Content-Type": "application/json", "Cache-Control": "no-store" },
  });
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") {
    return new Response("ok", {
      headers: {
        "Access-Control-Allow-Origin": "*",
        "Access-Control-Allow-Headers": "authorization, apikey, content-type",
        "Access-Control-Allow-Methods": "POST, OPTIONS",
      },
    });
  }
  if (req.method !== "POST") return json({ error: "Method not allowed" }, 405);

  try {
    const supabaseUrl = Deno.env.get("SUPABASE_URL");
    const anonKey = Deno.env.get("SUPABASE_ANON_KEY");
    const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
    const serviceAccountRaw = Deno.env.get("GOOGLE_PLAY_SERVICE_ACCOUNT_JSON");
    if (!supabaseUrl || !anonKey || !serviceRoleKey || !serviceAccountRaw) {
      return json({ error: "Server ist noch nicht vollständig konfiguriert." }, 503);
    }

    const authorization = req.headers.get("Authorization") ?? "";
    const jwt = authorization.startsWith("Bearer ") ? authorization.slice(7) : "";
    if (!jwt) return json({ error: "Anmeldung erforderlich." }, 401);

    const userClient = createClient(supabaseUrl, anonKey, {
      global: { headers: { Authorization: "Bearer " + jwt } },
      auth: { persistSession: false, autoRefreshToken: false },
    });
    const { data: userData, error: userError } = await userClient.auth.getUser(jwt);
    if (userError || !userData.user) return json({ error: "Sitzung ungültig." }, 401);

    const body = await req.json();
    const purchaseToken = typeof body.purchaseToken === "string" ? body.purchaseToken.trim() : "";
    const productId = typeof body.productId === "string" ? body.productId : "";
    if (!purchaseToken || purchaseToken.length > 4096 || !PRODUCT_IDS.has(productId)) {
      return json({ error: "Kaufdaten ungültig." }, 400);
    }

    const serviceAccount = JSON.parse(serviceAccountRaw);
    const googleToken = await googleAccessToken(serviceAccount);
    const googleUrl = "https://androidpublisher.googleapis.com/androidpublisher/v3/applications/"
      + encodeURIComponent(PACKAGE_NAME) + "/purchases/subscriptionsv2/tokens/"
      + encodeURIComponent(purchaseToken);
    const googleResponse = await fetch(googleUrl, {
      headers: { Authorization: "Bearer " + googleToken },
    });
    const subscription = await googleResponse.json();
    if (!googleResponse.ok) {
      console.error("Google Play purchase verification failed:", googleResponse.status);
      return json({ error: "Google Play konnte den Kaufbeleg nicht bestätigen." }, 400);
    }

    const linkedAccountId = subscription.externalAccountIdentifiers?.obfuscatedExternalAccountId;
    if (linkedAccountId !== userData.user.id) {
      return json({ error: "Dieser Google-Play-Kauf ist nicht mit diesem SAFEGO-Konto verknüpft." }, 403);
    }

    const matchingLine = Array.isArray(subscription.lineItems)
      ? subscription.lineItems.find((item: { productId?: string }) => item.productId === productId)
      : undefined;
    if (!matchingLine) return json({ error: "Der Kauf gehört nicht zum SAFEGO-Premiumprodukt." }, 400);

    const expiryMs = matchingLine.expiryTime ? Date.parse(matchingLine.expiryTime) : 0;
    const state = subscription.subscriptionState;
    const hasTime = Number.isFinite(expiryMs) && expiryMs > Date.now();
    const entitled = hasTime && (
      state === "SUBSCRIPTION_STATE_ACTIVE" ||
      state === "SUBSCRIPTION_STATE_IN_GRACE_PERIOD" ||
      state === "SUBSCRIPTION_STATE_CANCELED"
    );
    const status = state === "SUBSCRIPTION_STATE_CANCELED" ? "cancelled" :
      state === "SUBSCRIPTION_STATE_EXPIRED" ? "expired" :
      state === "SUBSCRIPTION_STATE_ON_HOLD" ? "past_due" :
      entitled ? "active" : "inactive";

    const admin = createClient(supabaseUrl, serviceRoleKey, {
      auth: { persistSession: false, autoRefreshToken: false },
    });
    const tokenHash = await sha256Hex(purchaseToken);
    const { error: saveError } = await admin.from("safego_user_entitlements").upsert({
      user_id: userData.user.id,
      premium_family_location: entitled,
      subscription_status: status,
      billing_provider: "google_play",
      product_id: productId,
      external_subscription_id: tokenHash,
      period_ends_at: hasTime ? new Date(expiryMs).toISOString() : null,
      updated_at: new Date().toISOString(),
    }, { onConflict: "user_id" });
    if (saveError) {
      console.error("Could not save SAFEGO entitlement:", saveError.message);
      return json({ error: "Premium-Status konnte nicht gespeichert werden." }, 500);
    }

    return json({
      verified: true,
      premiumFamilyLocation: entitled,
      subscriptionStatus: status,
      periodEndsAt: hasTime ? new Date(expiryMs).toISOString() : null,
    });
  } catch (error) {
    console.error("SAFEGO verify-google-play error:", error);
    return json({ error: "Kaufprüfung momentan nicht möglich." }, 500);
  }
});
