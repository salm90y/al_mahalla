# Security hardening notes

## Scope

This branch contains application-code hardening for authentication, administrator checks, WebSocket entry, provider token issuance, and outbound URL fetching. It is not a substitute for rotating credentials already exposed in Git history or for testing against the live Cloudflare account.

## Required Cloudflare secret rotation

The repository previously contained hard-coded signing material and provider credentials. Treat all previously committed values as compromised. Rotate them in the provider consoles before deploying this branch.

Set new values as Cloudflare Worker Secrets (never in `wrangler.toml`, source files, or committed `.env` files):

```sh
npx wrangler secret put JWT_SECRET
npx wrangler secret put ZEGO_SERVER_SECRET
npx wrangler secret put ZEGO_APP_SIGN
npx wrangler secret put AGORA_APP_CERTIFICATE
```

Use a newly generated, unique JWT secret with at least 32 characters. Rotate the Zego AppSign and Agora certificate in their respective provider dashboards. If a provider is not used, leave its secret unset.

The public Zego configuration endpoint now requires an authenticated user and issues a short-lived token using `ZEGO_SERVER_SECRET`; it no longer returns AppSign. The public Agora configuration endpoint also requires authentication and binds token identity to the authenticated account.

## Administrator account recovery

The historical `ahmed / 123456` bootstrap credential is disabled in Worker login and the local simulator no longer creates a default account or silently logs in. Use the existing trusted manager account only after setting a new password through a verified administrative recovery process. Do not restore the old password.

## Local Express simulator

Set `JWT_SECRET` in the local environment. Local administrator routes require the immutable user ID to be explicitly listed in `LOCAL_ADMIN_USER_IDS`. Passwords in the local simulator use per-password random salts and scrypt.

## Deployment checks

- Confirm the deployed Worker has D1, KV, R2, and Durable Object bindings configured for the intended production account.
- Confirm `JWT_SECRET`, `ZEGO_SERVER_SECRET`, and any used provider credentials are configured as Worker Secrets.
- Review the Worker name, route, API domain, and database/bucket identifiers in `wrangler.toml` before deployment. They were not changed automatically because doing so could redirect production traffic or bind the Worker to different resources.
- Existing sessions signed with the old JWT secret will be invalidated when the new secret is deployed; users will need to sign in again.
- Review Git history and rotate all exposed credentials. Removing a value from the latest commit does not erase it from prior commits, forks, caches, or clones.

## Known limitations requiring live verification

- The outbound URL guard rejects non-HTTP(S), credential-bearing URLs, local/internal hostnames, IP-literal hosts, and unsafe redirect targets. A live review should still verify DNS resolution behavior, upstream allowlists, and provider-specific stream requirements.
- WebSocket entry now requires a valid signed-in account. Fine-grained room membership/invite authorization still needs end-to-end testing against every room type before production deployment.
- No production deployment or database migration was run by this branch.
