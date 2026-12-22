# Harbour web

React micro-frontends for the Harbour banking API (see `docs/adr/ADR-014-react-module-federation-front-end.md`).

| Package | Port | Role |
|---|---|---|
| `shell` | 3000 | Host: layout, router, Redux store, error boundaries |
| `accounts` | 3001 | Remote: account list, balances, transaction history, deposits |
| `shared` | n/a | Types, RTK Query `baseApi`, sign-in (`auth.ts`), formatting helpers |

## Run

1. Start PostgreSQL and Keycloak: `docker compose up -d` (from the repository root). Keycloak is at http://localhost:8180 and imports the `harbour` realm on first start.
2. Start the API on port 8080: `./mvnw spring-boot:run -Dspring-boot.run.profiles=local`.
3. `cd web && npm install && npm run dev`
4. Open http://localhost:3000 and choose **Sign in**. You sign in on Keycloak's page as `alice` / `alice-dev-only` (or `bob` / `bob-dev-only`); the browser then returns to the portal.
5. On the first sign-in the portal asks for your name and email and creates your customer profile. Then open Accounts. New accounts can be opened with the API (`POST /api/v1/accounts`, using a token from `docs/security.md`).

How sign-in works: `web/shared/src/auth.ts` (Keycloak, authorization code flow with PKCE, tokens in memory only) and `baseApi.ts` (adds `Authorization: Bearer ...` to every API call). The `auditor` and `admin` users can sign in but the portal is for customers; they use the API.

Other commands: `npm run typecheck`, `npm run build`. The Accounts remote also runs alone at http://localhost:3001/ (it signs in through Keycloak too).

## Things to try (learning exercises)

- Stop the accounts dev server and open `/accounts`: the error boundary should show a retry card and the rest of the shell should keep working.
- Open the network tab and notice `remoteEntry.js` and the Accounts chunks load only when `/accounts` is first visited.
- Change the `react` version in only one package and read the shared-module warning in the console.
