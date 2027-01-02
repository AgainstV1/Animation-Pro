// Animation Pro relay — Cloudflare Worker + Durable Object.
// The Android app long-polls /t/<device>/poll, answers requests, and posts them back to /t/<device>/respond.
// Public endpoint for agents: https://animation-pro-relay.againstv1.workers.dev/t/<device>/mcp
//
// OAuth discovery also works on the RFC 8414 / 9728 path-inserted URLs, which clients try
// before the app-style ones:
//   /.well-known/oauth-authorization-server/t/<device>
//   /.well-known/openid-configuration/t/<device>
//   /.well-known/oauth-protected-resource/t/<device>/mcp

function json(o) {
  return new Response(JSON.stringify(o), { headers: { "content-type": "application/json" } });
}

function bytesToB64(buf) {
  const bytes = new Uint8Array(buf);
  let s = "";
  for (let i = 0; i < bytes.length; i += 0x8000) s += String.fromCharCode.apply(null, bytes.subarray(i, i + 0x8000));
  return btoa(s);
}

function b64ToBytes(b64) {
  const bin = atob(b64 || "");
  const bytes = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
  return bytes;
}

/** Resolve a public URL path to (device, appPath). Returns null when it is not for a device. */
function route(pathname) {
  let m = pathname.match(/^\/t\/([A-Za-z0-9_-]+)(\/.*)?$/);
  if (m) return { device: m[1], path: m[2] || "/" };

  m = pathname.match(/^\/\.well-known\/oauth-authorization-server\/t\/([A-Za-z0-9_-]+)$/);
  if (m) return { device: m[1], path: "/.well-known/oauth-authorization-server" };

  m = pathname.match(/^\/\.well-known\/openid-configuration\/t\/([A-Za-z0-9_-]+)$/);
  if (m) return { device: m[1], path: "/.well-known/oauth-authorization-server" };

  m = pathname.match(/^\/\.well-known\/oauth-protected-resource\/t\/([A-Za-z0-9_-]+)(\/.*)?$/);
  if (m) return { device: m[1], path: "/.well-known/oauth-protected-resource" + (m[2] || "") };

  return null;
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const r = route(url.pathname);
    if (!r) return new Response("Animation Pro relay. Endpoint: /t/<device>/mcp", { status: 200 });

    const id = env.TUNNEL.idFromName(r.device);
    const headers = new Headers(request.headers);
    headers.set("x-ap-path", r.path + url.search);
    headers.set("x-ap-prefix", "/t/" + r.device);

    const init = { method: request.method, headers };
    if (request.method !== "GET" && request.method !== "HEAD") init.body = await request.arrayBuffer();

    return env.TUNNEL.get(id).fetch(new Request(url.origin + "/__relay", init));
  },
};

export class Tunnel {
  constructor(state) {
    this.queue = [];
    this.pollWaiter = null;
    this.results = new Map();
    this.seq = 1;
  }

  async fetch(request) {
    const apPath = request.headers.get("x-ap-path") || "/";
    const prefix = request.headers.get("x-ap-prefix") || "";
    const sub = apPath.split("?")[0];

    if (sub === "/poll") {
      const item = this.queue.shift();
      if (item) return json(item);
      const got = await new Promise((resolve) => {
        const timer = setTimeout(() => {
          if (this.pollWaiter === waiter) this.pollWaiter = null;
          resolve(null);
        }, 25000);
        const waiter = (it) => {
          clearTimeout(timer);
          resolve(it);
        };
        this.pollWaiter = waiter;
      });
      return got ? json(got) : new Response(null, { status: 204 });
    }

    if (sub === "/respond") {
      const msg = await request.json();
      const r = this.results.get(msg.id);
      if (r) {
        this.results.delete(msg.id);
        r(msg);
      }
      return json({ ok: true });
    }

    // Anything else is an agent request: queue it for the app and wait for the answer.
    const id = String(this.seq++);
    const body = bytesToB64(await request.arrayBuffer());
    const headers = {};
    for (const [k, v] of request.headers) {
      if (k.toLowerCase().startsWith("x-ap-")) continue;
      headers[k] = v;
    }
    headers["x-forwarded-proto"] = "https";
    headers["x-forwarded-prefix"] = prefix;
    const item = { id, method: request.method, path: apPath, headers, body };

    const waiter = this.pollWaiter;
    if (waiter) {
      this.pollWaiter = null;
      waiter(item);
    } else {
      this.queue.push(item);
    }

    return await new Promise((resolve) => {
      const timer = setTimeout(() => {
        this.results.delete(id);
        resolve(new Response(JSON.stringify({ error: "device timeout" }), { status: 504, headers: { "content-type": "application/json" } }));
      }, 120000);
      this.results.set(id, (msg) => {
        clearTimeout(timer);
        resolve(new Response(b64ToBytes(msg.body), { status: msg.status || 200, headers: msg.headers || {} }));
      });
    });
  }
}
