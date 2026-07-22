/*
 * The access token store, deliberately outside React so the API client (below the component tree) can
 * read it on every request and expire it on a 401 without prop-drilling.
 *
 * Storage tradeoff (ADR-0012/0027): the JWT lives in memory + sessionStorage — it survives a tab reload
 * but not tab close, and is never written to localStorage (narrower XSS blast radius, no cross-tab
 * lingering). httpOnly-cookie sessions + refresh tokens are the production hardening, deferred with the
 * rest of ADR-0012's auth backlog (refresh/logout/revocation).
 */
const STORAGE_KEY = 'clinova.accessToken';

let token: string | null = sessionStorage.getItem(STORAGE_KEY);
let onExpire: (() => void) | null = null;

export const session = {
  get(): string | null {
    return token;
  },
  set(next: string | null): void {
    token = next;
    if (next) sessionStorage.setItem(STORAGE_KEY, next);
    else sessionStorage.removeItem(STORAGE_KEY);
  },
  /** Register the reaction to an expiry/401 — AuthContext clears its state and the router redirects. */
  onExpire(cb: () => void): void {
    onExpire = cb;
  },
  /** Called by the API client on a 401: drop the token and notify (redirect to login — no silent failure). */
  expire(): void {
    this.set(null);
    onExpire?.();
  },
};
