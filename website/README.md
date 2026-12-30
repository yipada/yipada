# yipada.dev

The front page of `yipada.dev`: plain HTML with no build step. `go.html` is what makes `go get yipada.dev/go` work, so keep it when you change this site.

To preview it, run `npx wrangler dev` in this folder. You need Node.js 22.19+.

Deployed by Cloudflare Workers Builds (root directory `website`, no build command, deploy command `npx wrangler deploy`).
