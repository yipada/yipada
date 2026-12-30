# Releasing

This is for maintainers. Each part has its own version. Release one by publishing a GitHub release with one of these tags:

| Tag | Publishes |
|-----|-----------|
| `server/v1.2.3` | Docker images `ghcr.io/yipada/yipada-{admin-server,api-server,frontend}` |
| `sdks/javascript/v1.2.3` | `@yipada/web-provider` and `@yipada/server-provider` on npm |
| `sdks/python/v1.2.3` | `yipada-sdk` on PyPI |
| `sdks/java/v1.2.3` | `dev.yipada:yipada-sdk` on Maven Central |
| `sdks/go/v1.2.3` | `yipada.dev/go`: the tag itself is the release |

The version comes from the tag, so there is no version to change in the code first. Use `1.2.3`, or `1.2.3-rc.1` (also `alpha` and `beta`) for a pre-release. The commit has to be on `main`.

## Releasing the server

1. Check that CI is green on `main`, and start the "Publish server images" workflow by hand from the Actions tab. That is a trial run, which builds, starts and scans the images without publishing them.
2. Create a GitHub release on `main` with the tag `server/v1.2.3` and the title "Server 1.2.3". Describe what changed, and say so if people have to change a setting or download a new `docker-compose.yml`. Tick "Set as a pre-release" for a pre-release.
3. The workflow builds the images, starts them on amd64 and arm64, scans them for vulnerabilities, then waits. A maintainer approves the upload under "Review deployments" on the workflow run.
4. Follow the [self-hosting guide](https://docs.yipada.dev/docs/self-hosting) in an empty folder, and check that you can sign in and read a flag. For a pre-release, set `YIPADA_VERSION`.

A release also moves the `1.2` and `latest` tags, unless there is a newer one. A pre-release only gets its own tag.

People download `docker-compose.yml` and `.env.example` from `main`, so both have to work with the newest release. When a change to them needs a new version of the server, merge it right after that release.

After a release, its database migrations can't be changed, and CI checks that.

## Releasing an SDK

1. Check that CI is green on `main`. For JavaScript, Python and Java you can also start the SDK's publish workflow by hand from the Actions tab. That is a trial run, which builds and checks the packages without publishing them.
2. Create a GitHub release on `main` with a new tag from the table, a title such as "Python SDK 1.2.3" and a short description of what changed. Tick "Set as a pre-release" for a pre-release.
3. Go is now released. For the others, the workflow builds and tests the package, then waits. A maintainer approves it under "Review deployments" on the workflow run.
4. Finish the release:
   - **Python**: nothing more to do, the approval publishes it on PyPI.
   - **JavaScript**: approve both packages under "Staged Packages" on [npmjs.com](https://www.npmjs.com).
   - **Java**: open [the deployments on Maven Central](https://central.sonatype.com/publishing/deployments), check the files and press "Publish". It can take a while before the version can be downloaded.
5. Install the new version in an empty project and check that it can read a flag.
6. For Java, update the version in `docs/content/docs/sdks/java.mdx` and `frontend/src/lib/sdk-snippets.ts`. The other install commands have no version.

A published version is permanent, and release tags can't be moved or deleted. If something is wrong, fix it and release the next version, never the same number again. If a workflow fails before anything was uploaded, run its failed jobs again.
