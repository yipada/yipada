# Security policy

## Reporting a vulnerability

Please don't open a public issue or pull request for security problems, not even with a fix. [Report it privately on GitHub](https://github.com/yipada/yipada/security/advisories/new) and include:

- what you found and which version or commit it affects,
- steps to reproduce,
- the impact as you understand it,
- your fix, if you have one.

We aim to acknowledge reports within a few days and to ship a fix or mitigation before details are made public.

## Supported versions

Only the latest release and the `main` branch receive security fixes.

## Operating Yipada safely

- Serve Yipada over HTTPS and set `SECURE_COOKIES=true`.
- Keep `JWT_SECRET` and `ENCRYPTION_KEY` secret, and back up `ENCRYPTION_KEY`. Rotating `JWT_SECRET` signs everyone out.
- Do not expose PostgreSQL to the internet.
- Environment API keys are bearer credentials. Rotate them if they leak.
