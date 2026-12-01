# Harbour web

React micro-frontends for the Harbour banking API (see `docs/adr/ADR-014-react-module-federation-front-end.md`).

| Package | Port | Role |
|---|---|---|
| `shell` | 3000 | Host: layout, router, Redux store, error boundaries |
| `accounts` | 3001 | Remote: account list, balances, transaction history, deposits |
| `shared` | n/a | Types, RTK Query `baseApi`, formatting helpers |

## Run

1. Start the API on port 8080 (`./mvnw spring-boot:run -Dspring-boot.run.profiles=local`, with PostgreSQL available).
2. Create a customer and an account with the API, for example `POST /api/v1/customers`, then `POST /api/v1/accounts`.
3. `cd web && npm install && npm run dev`
4. Open http://localhost:3000, paste the customer id on the Home page, then open Accounts.

Other commands: `npm run typecheck`, `npm run build`. The Accounts remote also runs alone at http://localhost:3001/?customerId=<uuid>.

## Things to try (learning exercises)

- Stop the accounts dev server and open `/accounts`: the error boundary should show a retry card and the rest of the shell should keep working.
- Open the network tab and notice `remoteEntry.js` and the Accounts chunks load only when `/accounts` is first visited.
- Change the `react` version in only one package and read the shared-module warning in the console.
