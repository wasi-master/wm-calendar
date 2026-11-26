/*
 * WM Calendar's sync proxy: a Cloudflare Worker that lets the web app reach calendar servers
 * that send no CORS headers (most CalDAV servers and .ics hosts). The app sends
 *
 *     <this worker>/?url=<the encoded https:// address>
 *
 * and the worker makes the same request to that address and hands the answer back with CORS
 * headers. It sees everything that passes, passwords included, which is why the app has no
 * default proxy and why this is meant to be deployed by the person who uses it (README.md).
 *
 * Settings (wrangler.toml [vars], or `wrangler secret put` for the secret):
 *   ALLOWED_ORIGINS  Comma-separated origins allowed to use the proxy, for example
 *                    "https://wmcalendar.pages.dev". Empty: any origin.
 *   PROXY_SECRET     Optional. When set, a request must carry it, either as the header
 *                    X-Proxy-Key or as the first path segment (<worker>/<secret>/?url=...); the
 *                    app's proxy setting can hold the second form, since the app adds no headers.
 *   MAX_BODY_BYTES   The largest request body passed on. Default 10 MiB.
 *
 * Responses: the server's status and body, with ETag, DAV, Location (made absolute), Content-Type,
 * Retry-After, Last-Modified and a few more. WWW-Authenticate comes back renamed as
 * X-WWW-Authenticate: a browser that sees a 401 with WWW-Authenticate may show its own password
 * box, and the app asks for the password itself. X-Final-URL is the address that answered, after
 * redirects, which the worker follows itself (checking every hop).
 */

const METHODS = ['GET', 'HEAD', 'OPTIONS', 'PUT', 'POST', 'DELETE', 'PROPFIND', 'REPORT', 'PROPPATCH', 'MKCALENDAR', 'MOVE', 'COPY'];

// Request headers passed on to the server. Cookies never are. Destination and Overwrite are what
// MOVE and COPY need.
const FORWARD = ['authorization', 'depth', 'if-match', 'if-none-match', 'if-modified-since', 'content-type', 'prefer', 'accept', 'user-agent', 'destination', 'overwrite'];

// Response headers passed back. Set-Cookie never is.
const RETURN = ['content-type', 'content-language', 'etag', 'dav', 'retry-after', 'last-modified', 'cache-control', 'expires', 'allow', 'preference-applied', 'schedule-tag', 'content-disposition'];

const EXPOSE = 'ETag, DAV, Location, Content-Type, Content-Language, Retry-After, Last-Modified, Cache-Control, Expires, Allow, Preference-Applied, Schedule-Tag, Content-Disposition, X-WWW-Authenticate, X-Final-URL';

const DEFAULT_MAX_BODY = 10 * 1024 * 1024;
const MAX_REDIRECTS = 5;

export default {
    async fetch(request, env) {
        const origin = request.headers.get('Origin');
        if (!originAllowed(origin, env)) return plain(403, 'This origin may not use this proxy.', origin);

        const method = request.method.toUpperCase();
        if (!METHODS.includes(method)) return plain(405, 'Method not allowed.', origin);

        const here = new URL(request.url);
        // A preflight carries no credentials or custom header values, so it is answered before
        // the secret is checked; it only says which requests the proxy would take.
        if (method === 'OPTIONS') return preflight(request, origin);

        if (!secretGiven(request, here, env)) return plain(403, 'This proxy needs its key.', origin);

        let target;
        try {
            target = targetOf(here);
        } catch (e) {
            return plain(400, e.message, origin);
        }

        const max = Number(env.MAX_BODY_BYTES) > 0 ? Number(env.MAX_BODY_BYTES) : DEFAULT_MAX_BODY;
        let body = null;
        if (method !== 'GET' && method !== 'HEAD') {
            const declared = Number(request.headers.get('Content-Length'));
            if (declared > max) return plain(413, 'The request is too large for this proxy.', origin);
            body = await readCapped(request, max);
            if (body === null) return plain(413, 'The request is too large for this proxy.', origin);
        }

        const headers = new Headers();
        for (const name of FORWARD) {
            const value = request.headers.get(name);
            if (value !== null) headers.set(name, value);
        }
        if (!headers.has('user-agent')) headers.set('user-agent', 'WM-Calendar-Proxy');

        let answer;
        try {
            answer = await follow(target, method, headers, body);
        } catch (e) {
            return plain(e.status || 502, e.message || 'The server could not be reached.', origin);
        }
        return relay(answer.response, answer.url, origin);
    },
};

function originAllowed(origin, env) {
    const list = String(env.ALLOWED_ORIGINS || '').split(',').map((s) => s.trim()).filter(Boolean);
    if (!list.length) return true;
    return origin !== null && list.includes(origin);
}

function secretGiven(request, here, env) {
    const secret = env.PROXY_SECRET ? String(env.PROXY_SECRET) : '';
    if (!secret) return here.pathname === '/';
    const header = request.headers.get('X-Proxy-Key');
    if (header !== null && here.pathname === '/' && same(header, secret)) return true;
    let segment;
    try {
        segment = decodeURIComponent(here.pathname.replace(/^\/+|\/+$/g, ''));
    } catch (e) {
        return false;
    }
    return same(segment, secret);
}

// Compares in time that does not depend on where the strings differ.
function same(a, b) {
    if (a.length !== b.length) return false;
    let diff = 0;
    for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
    return diff === 0;
}

function targetOf(here) {
    const raw = here.searchParams.get('url');
    if (!raw) throw new Error('Give the address as ?url=.');
    let text = raw.trim();
    // A calendar subscription's webcal:// is https:// underneath.
    if (/^webcals?:\/\//i.test(text)) text = 'https://' + text.replace(/^webcals?:\/\//i, '');
    let url;
    try {
        url = new URL(text);
    } catch (e) {
        throw new Error('That is not a web address.');
    }
    if (url.protocol !== 'https:' && url.protocol !== 'http:') throw new Error('Only http and https addresses can go through this proxy.');
    if (url.username || url.password) throw new Error('Put the user name and password in the Authorization header, not the address.');
    return url;
}

// Reads the body, or null once it passes max bytes.
async function readCapped(request, max) {
    if (!request.body) return new Uint8Array(0);
    const reader = request.body.getReader();
    const chunks = [];
    let size = 0;
    for (;;) {
        const { done, value } = await reader.read();
        if (done) break;
        size += value.byteLength;
        if (size > max) {
            try { await reader.cancel(); } catch (e) { /* gone */ }
            return null;
        }
        chunks.push(value);
    }
    const out = new Uint8Array(size);
    let at = 0;
    for (const chunk of chunks) {
        out.set(chunk, at);
        at += chunk.byteLength;
    }
    return out;
}

// Makes the request, following redirects here so each hop is checked; the browser could not
// follow them through the proxy itself.
async function follow(url, method, headers, body) {
    let current = url;
    let currentMethod = method;
    let currentBody = body;
    let currentHeaders = headers;
    for (let hop = 0; ; hop++) {
        await refusePrivate(current);
        const response = await fetch(current.href, {
            method: currentMethod,
            headers: currentHeaders,
            body: currentBody,
            redirect: 'manual',
        });
        const location = response.headers.get('Location');
        if (![301, 302, 303, 307, 308].includes(response.status) || !location) return { response, url: current };
        if (hop >= MAX_REDIRECTS) throw Object.assign(new Error('Too many redirects.'), { status: 502 });
        const next = new URL(location, current);
        if (next.protocol !== 'https:' && next.protocol !== 'http:') throw Object.assign(new Error('The server redirected to an address the proxy will not follow.'), { status: 502 });
        // As a browser does: 303 (and 301/302 after a POST) turn into a GET without a body.
        if (response.status === 303 || ((response.status === 301 || response.status === 302) && currentMethod === 'POST')) {
            currentMethod = currentMethod === 'HEAD' ? 'HEAD' : 'GET';
            currentBody = null;
            currentHeaders = new Headers(currentHeaders);
            currentHeaders.delete('content-type');
        }
        // A password is for the server it was meant for.
        if (next.origin !== current.origin) {
            currentHeaders = new Headers(currentHeaders);
            currentHeaders.delete('authorization');
        }
        current = next;
    }
}

function relay(upstream, finalUrl, origin) {
    const headers = cors(origin);
    for (const name of RETURN) {
        const value = upstream.headers.get(name);
        if (value !== null) headers.set(name, value);
    }
    const location = upstream.headers.get('Location');
    if (location !== null) {
        try { headers.set('Location', new URL(location, finalUrl).href); } catch (e) { headers.set('Location', location); }
    }
    const challenge = upstream.headers.get('WWW-Authenticate');
    if (challenge !== null) headers.set('X-WWW-Authenticate', challenge);
    headers.set('X-Final-URL', finalUrl.href);
    headers.set('Access-Control-Expose-Headers', EXPOSE);
    // 204, 304 and the like carry no body.
    const empty = upstream.status === 204 || upstream.status === 304 || upstream.status < 200;
    return new Response(empty ? null : upstream.body, { status: upstream.status, statusText: upstream.statusText, headers });
}

function cors(origin) {
    const headers = new Headers();
    headers.set('Access-Control-Allow-Origin', origin || '*');
    headers.set('Vary', 'Origin');
    return headers;
}

function preflight(request, origin) {
    const headers = cors(origin);
    headers.set('Access-Control-Allow-Methods', METHODS.join(', '));
    headers.set('Access-Control-Allow-Headers', FORWARD.concat(['x-proxy-key']).join(', '));
    headers.set('Access-Control-Max-Age', '86400');
    return new Response(null, { status: 204, headers });
}

function plain(status, text, origin) {
    const headers = cors(origin);
    headers.set('Content-Type', 'text/plain; charset=utf-8');
    headers.set('Access-Control-Expose-Headers', EXPOSE);
    return new Response(text + '\n', { status, headers });
}

// ---- Private addresses ----
// The proxy must not become a way into a network behind it. Literal addresses are checked as
// they are; names are looked up over DNS-over-HTTPS and refused if any address is private. A
// name can still change between that lookup and the request (DNS rebinding); Cloudflare's own
// network does not route Workers' requests to private ranges either, which closes the rest.

const BLOCKED_SUFFIXES = ['localhost', 'local', 'internal', 'lan', 'home.arpa', 'intranet', 'corp'];
const lookups = new Map();

async function refusePrivate(url) {
    const host = url.hostname.replace(/^\[|\]$/g, '').toLowerCase();
    const refuse = () => { throw Object.assign(new Error('The proxy does not reach private or local addresses.'), { status: 403 }); };
    if (!host.includes('.') && !host.includes(':')) refuse();
    if (BLOCKED_SUFFIXES.some((s) => host === s || host.endsWith('.' + s))) refuse();
    if (isIPv4(host)) {
        if (privateIPv4(host)) refuse();
        return;
    }
    if (host.includes(':')) {
        if (privateIPv6(host)) refuse();
        return;
    }
    if (await resolvesPrivate(host)) refuse();
}

async function resolvesPrivate(host) {
    const kept = lookups.get(host);
    if (kept && kept.until > Date.now()) return kept.private;
    let found = false;
    for (const type of ['A', 'AAAA']) {
        try {
            const r = await fetch('https://cloudflare-dns.com/dns-query?name=' + encodeURIComponent(host) + '&type=' + type, {
                headers: { accept: 'application/dns-json' },
            });
            if (!r.ok) continue;
            const answer = await r.json();
            for (const record of answer.Answer || []) {
                if (record.type === 1 && privateIPv4(record.data)) found = true;
                if (record.type === 28 && privateIPv6(String(record.data).toLowerCase())) found = true;
            }
        } catch (e) {
            // No answer: the request itself will fail if the name does not resolve.
        }
    }
    lookups.set(host, { private: found, until: Date.now() + 60000 });
    if (lookups.size > 1000) lookups.clear();
    return found;
}

function isIPv4(host) {
    return /^\d{1,3}(\.\d{1,3}){3}$/.test(host);
}

function privateIPv4(text) {
    const p = String(text).split('.').map(Number);
    if (p.length !== 4 || p.some((n) => !(n >= 0 && n <= 255))) return true;
    const [a, b] = p;
    return a === 0 || a === 10 || a === 127 || a >= 224 ||
        (a === 100 && b >= 64 && b <= 127) ||
        (a === 169 && b === 254) ||
        (a === 172 && b >= 16 && b <= 31) ||
        (a === 192 && b === 168) ||
        (a === 192 && b === 0 && p[2] === 0) ||
        (a === 198 && (b === 18 || b === 19));
}

function privateIPv6(host) {
    if (host === '::' || host === '::1') return true;
    // IPv4-mapped, dotted (::ffff:10.0.0.1) or as hex (::ffff:a00:1).
    const mapped = host.match(/^::ffff:(\d+\.\d+\.\d+\.\d+)$/);
    if (mapped) return privateIPv4(mapped[1]);
    const mappedHex = host.match(/^::ffff:([0-9a-f]{1,4}):([0-9a-f]{1,4})$/);
    if (mappedHex) {
        const hi = parseInt(mappedHex[1], 16);
        const lo = parseInt(mappedHex[2], 16);
        return privateIPv4([hi >> 8, hi & 255, lo >> 8, lo & 255].join('.'));
    }
    const first = parseInt(host.split(':')[0] || '0', 16);
    return (first & 0xfe00) === 0xfc00 || // fc00::/7, unique local
        (first & 0xffc0) === 0xfe80 || // fe80::/10, link-local
        (first & 0xff00) === 0xff00; // multicast
}
