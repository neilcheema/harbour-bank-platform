# ADR-014: React shell with Module Federation remotes, plus an Angular remote

- Status: Accepted
- Date: 2026-12-01

## Context
The plan (Week 8) called for a single Angular client. The goal of the project's front end is now broader: to practise React with TypeScript, Redux Toolkit, React Router, Suspense, error boundaries and Webpack Module Federation, while keeping the Angular strength already built up. A banking portal is a natural fit for independently deployed features (accounts, payments, statements).

## Decision
- `web/` is an npm workspace with three packages: `shell` (host), `accounts` (React remote) and `shared` (types, RTK Query base API, formatters).
- The **shell** owns layout, routing, the Redux store, session state and error boundaries. Remotes are loaded with `React.lazy` inside `Suspense` and an error boundary, so a remote that is down degrades to a "temporarily unavailable" card.
- `react`, `react-dom`, `react-router-dom`, `react-redux`, `@reduxjs/toolkit` and `@harbour/shared` are **singletons** in every Module Federation config. Two copies would break hooks and the Redux context.
- One RTK Query `baseApi` lives in `shared`. The shell registers its reducer and middleware once; each remote adds endpoints with `injectEndpoints`, so there is a single cache and no per-remote store.
- Planned remotes: Payments (needs Week 4 transfers), Insights (lazy-loaded charts, Week 11-12 stretch) and **Statements as an Angular remote**, to demonstrate incremental migration between frameworks.
- Development uses webpack-dev-server proxies for `/api` to Spring Boot on port 8080, so no CORS configuration is needed locally. Deployed environments need either the same proxy (one origin) or CORS on the API.

## Consequences
- More build and deployment machinery than a single SPA; each remote has its own pipeline and version risk.
- Types in `shared` are written by hand until the API publishes OpenAPI, then they should be generated.
- The shell's session slice is a placeholder until the Week 5 OAuth2/JWT work lands.
