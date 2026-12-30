# Contributing to Yipada

Thanks for helping. Bug reports, fixes, docs and new features are all welcome.

## Where to start

- **Question or idea**: use [Discussions](https://github.com/yipada/yipada/discussions).
- **Bug or feature request**: [open an issue](https://github.com/yipada/yipada/issues/new/choose). Search first, someone may have reported it already.
- **Security problem**: report it privately, see [SECURITY.md](SECURITY.md). Don't open an issue or a pull request.
- **Something to work on**: look for [good first issue](https://github.com/yipada/yipada/labels/good%20first%20issue) or [help wanted](https://github.com/yipada/yipada/labels/help%20wanted). Leave a comment before you start, so that two people don't do the same work.

Small fixes don't need an issue. For anything larger, open one first so we can agree on the approach before you spend time on it.

## Set up

Fork the repository, and create a branch from `main`. You only need the tools for the part you change:

| Part | Tools | Guide |
|------|-------|-------|
| `backend/` | JDK 21+, sbt, Docker | [backend/README.md](backend/README.md) |
| `frontend/` | Node.js 22.18+, and the backend running | [frontend/README.md](frontend/README.md) |
| `docs/` | Node.js 22.18+ | [docs/README.md](docs/README.md) |
| `website/` | Node.js 22.18+ | [website/README.md](website/README.md) |
| `sdks/javascript/` | Node.js 22.18+ | [sdks/javascript/README.md](sdks/javascript/README.md) |
| `sdks/python/` | Python 3.10+ | [sdks/python/README.md](sdks/python/README.md) |
| `sdks/java/` | JDK 17+, Maven | [sdks/java/README.md](sdks/java/README.md) |
| `sdks/go/` | Go 1.26+ | [sdks/go/README.md](sdks/go/README.md) |

The [README](README.md#development) shows how to start the server and dashboard together.

## Before you open a pull request

Run the checks for the parts you changed. CI runs the same ones, and for the server and dashboard it also runs E2E tests and starts everything in Docker.

**Backend**, in `backend/`. The first command formats the code and sorts the imports, so commit what it changes. The integration tests need the database from `local_dev/`.

```bash
sbt "scalafixAll; scalafmtAll; scalafmtSbt"
sbt test
sbt "admin-impl/ItTest/test; flag-impl/ItTest/test"
```

Don't use `sbt ItTest/test`. It runs both modules at the same time against one database, and they can fail with a deadlock.

**Dashboard**, in `frontend/`. The API types aren't in Git, so generate them before you run lint:

```bash
npm ci
npm run generate:api
npm run lint
npm test
npm run build
```

**Docs**, in `docs/`:

```bash
npm ci
npm run lint
npm run build
```

**JavaScript SDK**, in `sdks/javascript/`:

```bash
npm ci
npm run build
npm run typecheck
npm test
```

**Python SDK**, in `sdks/python/`, in a virtual environment:

```bash
pip install -e ".[dev]"
pytest
```

**Java SDK**, in `sdks/java/`:

```bash
mvn verify
```

**Go SDK**, in `sdks/go/`. `gofmt` lists files that need formatting, so it should print nothing:

```bash
gofmt -l .
go vet ./...
go test -race ./...
```

## Open the pull request

- **One change per pull request.** Leave unrelated cleanup for another one.
- **Title**: say what changes, in plain words, such as "Stop the JSON editor from losing characters". It becomes the commit message on `main`, because pull requests are squashed. It doesn't need a prefix such as `fix:`.
- **Description**: what changes and why, in a few sentences. Add `Closes #123` if there is an issue, and a screenshot if the dashboard looks different.
- **Testing**: CI already runs the checks above, so don't list them. Do mention what CI can't show, such as something you tried by hand or couldn't test.
- **Tests**: add one when you fix a bug or change how something works.
- **Docs**: update `docs/content/docs/` in the same pull request if users will notice the change.

Open it as a draft if you want feedback before it is finished.

### What happens next

1. A maintainer starts CI. GitHub doesn't run it for outside contributors until then, so it is normal that the checks wait at first.
2. CI looks at which files changed, and only runs the checks for those parts. "CI passed" has to be green.
3. A maintainer reviews it, and may ask for changes. Push them as new commits, there is no need to squash or force-push.
4. A maintainer merges it. It is included in the next release.

## Changing the API

1. Change the endpoint in `admin-api` and `admin-impl`, or `flag-api` and `flag-impl`.
2. Run `sbt generateOpenApi`, and commit the changes in `api-spec/`. CI fails if they are out of date.
3. In `frontend/`, run `npm run generate:api`. It creates `src/api/generated.ts`, which isn't in Git.
4. If the dashboard needs a new type, export it from `frontend/src/api/types.ts` as `components['schemas']['MyNewType']`. Don't write API types by hand.
5. Run `npm run build` to check that the dashboard still compiles.

## Changing the database

Migrations are in `backend/modules/admin-impl/src/main/resources/db/migration`. Add a new file with the next number, such as `V003__add_something.sql`. Never change one that has been released, CI checks that.

## Changing CI

`.github/workflows/ci.yml` decides which checks run. The server is compiled once, in `server-build.yml`, and the backend, Docker and E2E checks use the result. A new part of the repository needs a filter and a job there. To run everything, start the CI workflow by hand from the Actions tab.

## Good to know

- To have `git blame` skip commits that only change formatting, run `git config blame.ignoreRevsFile .git-blame-ignore-revs` once.
- Maintainers publish releases as described in [RELEASING.md](RELEASING.md).
- [GOVERNANCE.md](GOVERNANCE.md) explains how decisions are made, and how to become a maintainer.
- By contributing you agree that your contributions are licensed under the [Apache License 2.0](LICENSE), and that you follow the [Code of Conduct](CODE_OF_CONDUCT.md).
