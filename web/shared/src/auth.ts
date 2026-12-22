import Keycloak from 'keycloak-js';

/**
 * Sign-in for the whole portal, through Keycloak (OpenID Connect, authorization code flow with PKCE).
 *
 * The portal never sees a password: `login()` sends the browser to Keycloak's own page, and Keycloak
 * sends it back with a one-time code that this library swaps for tokens. PKCE ties that code to this
 * browser tab, so a stolen code is useless.
 *
 * This module is a Module Federation singleton (via @harbour/shared), so the shell and every remote use
 * the SAME Keycloak instance, and one sign-in covers them all.
 *
 * Tokens are kept in memory only: not in localStorage, not in the Redux store. A script injected into the
 * page could read either of those; in-memory is the smaller target. The cost is that a page reload
 * signs in again silently (Keycloak's session cookie makes that invisible to the user).
 */
const keycloak = new Keycloak({
  url: 'http://localhost:8180',
  realm: 'harbour',
  clientId: 'harbour-portal',
});

let initialised: Promise<boolean> | undefined;

/** Call once before rendering. Resolves to whether the user is signed in. */
export function initAuth(): Promise<boolean> {
  initialised ??= keycloak
    .init({
      onLoad: 'check-sso', // notice an existing Keycloak session, but do not force a sign-in
      pkceMethod: 'S256',
      checkLoginIframe: false, // the hidden iframe is blocked by modern browsers' third-party cookie rules
    })
    .catch((e: unknown) => {
      console.error('Keycloak is not reachable', e);
      return false;
    });
  return initialised;
}

export const isAuthenticated = (): boolean => keycloak.authenticated === true;

export const login = (): Promise<void> => keycloak.login({ redirectUri: window.location.href });

export const logout = (): Promise<void> => keycloak.logout({ redirectUri: window.location.origin });

/** A token that is valid for at least 30 more seconds, refreshed if needed; null if signed out. */
export async function getAccessToken(): Promise<string | null> {
  if (!keycloak.authenticated) return null;
  try {
    await keycloak.updateToken(30);
  } catch {
    // The session ended (idle timeout, signed out elsewhere): start over.
    await keycloak.login({ redirectUri: window.location.href });
    return null;
  }
  return keycloak.token ?? null;
}

export interface CurrentUser {
  username: string;
  name?: string;
  email?: string;
  roles: string[];
}

/** What the portal may show about the signed-in user. The API never trusts this: it checks the token itself. */
export function currentUser(): CurrentUser | null {
  const token = keycloak.tokenParsed as
    | { preferred_username?: string; name?: string; email?: string; realm_access?: { roles?: string[] } }
    | undefined;
  if (!keycloak.authenticated || !token) return null;
  return {
    username: token.preferred_username ?? 'unknown',
    name: token.name,
    email: token.email,
    roles: token.realm_access?.roles ?? [],
  };
}
