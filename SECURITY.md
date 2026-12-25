# Security policy

## Reporting a vulnerability

Please do not open a public issue for security problems. Use GitHub's private vulnerability reporting ("Report a vulnerability" under the Security tab of this repository) and include:

- what you found and which version or commit it affects,
- steps to reproduce,
- the impact as you understand it.

We aim to acknowledge reports within a few days and to ship a fix or mitigation before details are made public.

## Supported versions

Only the latest release and the `main` branch receive security fixes.

## Operating Yipada safely

- Serve Yipada over HTTPS and set `SECURE_COOKIES=true`.
- Keep `JWT_SECRET` and `ENCRYPTION_KEY` secret, and back up `ENCRYPTION_KEY`. Rotating `JWT_SECRET` signs everyone out.
- Do not expose PostgreSQL to the internet.
- Environment API keys are bearer credentials. Rotate them if they leak.
