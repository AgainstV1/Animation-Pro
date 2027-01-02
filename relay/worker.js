// Animation Pro relay — Cloudflare Worker + Durable Object.
// The Android app long-polls /t/<device>/poll, answers requests, and posts them back to /t/<device>/respond.
// Public endpoint for agents: https://animation-pro-relay.againstv1.workers.dev/t/<device>/mcp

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

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const m = url.pathname.match(/^\/t\/([A-Za-z0-9_-]+)(\/.*)?$/);
    if (!m) return new Response("Animation Pro relay. Endpoint: /t/<device>/mcp", { status: 200 });
    const id = env.TUNNEL.idFromName(m[1]);
    return env.TUNNEL.get(id).fetch(request);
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
    const url = new URL(request.url);
    const sub = url.pathname.replace(/^\/t\/[^/]+/, "") || "/";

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
    for (const [k, v] of request.headers) headers[k] = v;
    headers["x-forwarded-proto"] = "https";
    const prefixMatch = url.pathname.match(/^\/t\/[^/]+/);
    headers["x-forwarded-prefix"] = prefixMatch ? prefixMatch[0] : "";
    const item = { id, method: request.method, path: sub + url.search, headers, body };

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
