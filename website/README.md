# yipada.dev

The front page of `yipada.dev`: plain HTML with no build step. `go.html` is what makes `go get yipada.dev/go` work, so keep it when you change this site.

To preview it, run `npx wrangler dev` in this folder.

Deployed by Cloudflare Workers Builds (root directory `website`, no build command, deploy command `npx wrangler deploy`).

Pull requests that change this folder get a preview address, in a comment from Cloudflare. That needs `preview_urls` in `wrangler.jsonc`: without it, every deploy turns the addresses off.
