# WM Calendar sync proxy

A browser lets a page fetch from another site only when that site allows it with CORS headers. Google Calendar, Microsoft Graph and the weather service do. Most CalDAV servers (Fastmail, iCloud, Nextcloud, Radicale and the rest) and most `.ics` hosts don't, so the web app can't reach them on its own. This proxy, a Cloudflare Worker in one file (`worker.js`), makes those requests for it and adds the headers.

## What it sees

Everything that passes through it: the addresses of your calendars, every event, and the user name and password the app sends to your CalDAV server. That is why the app has no default proxy. Deploy your own, on your own Cloudflare account, and don't use one run by someone you wouldn't give your calendar password to.

The worker keeps nothing. It logs nothing beyond what Cloudflare logs for any Worker, and it stores nothing except a minute-long note of which host names resolve to private addresses.

## What it does

- Takes `GET`, `HEAD`, `OPTIONS`, `PUT`, `POST`, `DELETE`, `PROPFIND`, `REPORT`, `PROPPATCH`, `MKCALENDAR`, `MOVE` and `COPY` on `/?url=<encoded address>`, and makes the same request to that address.
- Takes only `http` and `https` addresses (`webcal://` is read as `https://`). It refuses private, loopback and link-local addresses, `localhost` and names under `.local`, `.internal`, `.lan` and `.home.arpa`. For other names it looks up their addresses over DNS-over-HTTPS and refuses any that point into a private range.
- Passes on `Authorization`, `Depth`, `If-Match`, `If-None-Match`, `If-Modified-Since`, `Content-Type`, `Prefer`, `Accept`, `User-Agent`, `Destination` and `Overwrite`. Cookies go neither way.
- Follows redirects itself and checks every hop. A password is dropped when a redirect leads to another site, as a browser would do.
- Answers CORS preflights. The page may read `ETag`, `DAV`, `Location` (made absolute), `Content-Type`, `Retry-After`, `Last-Modified` and a few more headers.
- Renames `WWW-Authenticate` to `X-WWW-Authenticate`. A browser that sees a 401 with `WWW-Authenticate` may pop up its own password box, and the app asks for the password itself. `X-Final-URL` holds the address that answered, after any redirects.
- Refuses request bodies over 10 MiB (`MAX_BODY_BYTES`).

## Deploy

You need a Cloudflare account; the free plan is enough.

1. Install Node.js, then sign in: `npx wrangler login`.
2. In this folder, set `ALLOWED_ORIGINS` in `wrangler.toml` to the address you open the web app from (`https://wmcalendar.pages.dev` already is), or leave it empty to let any page use the proxy.
3. Optionally, set a key: `npx wrangler secret put PROXY_SECRET`, then type a long random string. Without the key the proxy answers nobody.
4. Deploy: `npx wrangler deploy`. Wrangler prints the worker's address, such as `https://wm-calendar-proxy.<you>.workers.dev`.

The Cloudflare dashboard works too: Workers and Pages, Create, Worker, paste `worker.js` in, and add the variables under Settings, Variables.

## Set it in the app

In the web app, open Settings, Sync, and put the worker's address in the proxy field:

- Without a key: `https://wm-calendar-proxy.<you>.workers.dev`
- With a key: `https://wm-calendar-proxy.<you>.workers.dev/<your key>`

The app then sends requests for servers that don't allow browsers through `<that address>/?url=<the server's address>`. Requests to Google, Microsoft, the weather service and the AI providers still go direct. Other clients can send the key as an `X-Proxy-Key` header instead of in the path.

## Other hosts

The worker uses nothing but `fetch`, so it runs with small changes on any host that runs a fetch handler (Deno Deploy, Bun, a Node server with a small adapter). The private-address check relies on Cloudflare's DNS-over-HTTPS service and on Cloudflare not routing Workers' requests into private networks. On a server inside your own network, also block private ranges at the firewall: a name can resolve to a public address when checked and to a private one a moment later.
