# Single sign-on with Keycloak

Yipada and [Keycloak](https://www.keycloak.org) on your own computer, set up to work together, with two users to sign in as.

This is for trying it out. Everyone can read the passwords and secrets in this folder, so it only listens on your own computer. To set up your real installation, see [Single sign-on](https://docs.yipada.dev/docs/self-hosting/single-sign-on).

## Start it

You need Docker with Compose, and ports 3001 and 8180 free:

```bash
git clone https://github.com/yipada/yipada.git
cd yipada/examples/oidc-keycloak
docker compose up -d
```

The command returns when you can sign in. It has its own database, so it doesn't touch another Yipada on the same computer.

| | Address | Sign in with |
|---|---|---|
| Yipada | <http://yipada.localhost:3001> | `alice` / `alice` or `bob` / `bob` |
| Keycloak's admin pages | <http://keycloak.localhost:8180> | `admin` / `admin` |

## Try it

Alice is an administrator, because her email is in `OIDC_ADMIN_EMAILS`. Bob is an ordinary user who gets his access from a group.

1. Open Yipada, choose **Sign in with SSO** and sign in as `alice`.
2. Create the organization `Example` with the project `My App`, and then a flag. New users join the organization with this name, so spell it the same way.
3. Go to the organization's **Groups / Permissions** and create the group `Developers`. New users are added to this one too.
4. Open the group, go to **Permissions** and turn on:
   - **View Organization**
   - **View Project** for `My App`
   - **Manage Flag Rules** for `My App`, only in the `Development` environment
5. Choose **Save Permissions**.
6. Open Yipada in a private window, so that you aren't still signed in as Alice, and sign in as `bob`.

Bob sees the project without an invitation. He can turn the flag on and off in Development, but not in Production.

Bob is added to the organization and the group the first time he signs in, so they have to exist before that. If he was too early, Alice can add him from the group's page.

## How it works

- [`compose.yml`](compose.yml) starts the normal [`docker-compose.yml`](../../docker-compose.yml) together with Keycloak.
- [`compose.keycloak.yml`](compose.keycloak.yml) has Keycloak and Yipada's single sign-on settings.
- [`realm.json`](realm.json) registers Yipada in Keycloak, and has the two users.
- [`test.sh`](test.sh) signs in as both users. CI runs it.

Your browser and Yipada's server both have to reach Keycloak at the same address. `localhost` can't be that address, because inside a container it means the container itself. The example uses `keycloak.localhost`: browsers look for it on your own computer, and a network alias in `compose.keycloak.yml` leads the containers to Keycloak.

If you recreate Keycloak, it gets new signing keys. Signing in can then fail for up to a minute, until Yipada has fetched them.

## Remove it

This also deletes the example's database:

```bash
docker compose down -v
```
