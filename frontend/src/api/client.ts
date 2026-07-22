/*
 * The typed API client — the contract with the backend, generated (schema.d.ts) from the edge's OpenAPI
 * spec (ADR-0009 / ADR-0027), NOT hand-written. openapi-fetch gives full request/response typing off
 * `paths` with a near-zero runtime. Cross-cutting concerns (bearer token, dev tenant header, 401
 * handling) live in one middleware so no call site repeats them.
 */
import createClient, { type Middleware } from 'openapi-fetch';
import type { paths } from './schema';
import { session } from '../auth/session';
import { currentTenantSlug, usesDevTenantHeader } from '../tenant/tenant';
import { ApiError, toApiError } from './errors';

const LOGIN_PATH = '/api/auth/login';

const authTenantMiddleware: Middleware = {
  onRequest({ request }) {
    const token = session.get();
    if (token) request.headers.set('Authorization', `Bearer ${token}`);
    if (usesDevTenantHeader()) {
      const slug = currentTenantSlug();
      if (slug) request.headers.set('X-Clinova-Dev-Tenant-Slug', slug);
    }
    return request;
  },
  onResponse({ request, response }) {
    // 401 anywhere but the login call itself = missing/expired/invalid token. End the session loudly:
    // clear it and let AuthContext bounce to /login. A silent failure on a patient record is worse.
    if (response.status === 401 && !request.url.endsWith(LOGIN_PATH)) {
      session.expire();
    }
    return response;
  },
};

export const api = createClient<paths>({ baseUrl: '' });
api.use(authTenantMiddleware);

/**
 * Await an openapi-fetch call and return its typed data, or throw a typed {@link ApiError}. Keeps every
 * hook a one-liner (`unwrap(api.GET(...))`) and funnels every failure through one error shape so React
 * Query surfaces it and screens render the matching first-class state. The data type flows through from
 * the generated client, so callers stay fully typed without repeating the response shape.
 */
export async function unwrap<T>(
  call: Promise<{ data?: T; error?: unknown; response: Response }>,
): Promise<T> {
  const result = await call;
  if (result.error !== undefined || !result.response.ok) {
    throw toApiError(result.response.status, result.error);
  }
  return result.data as T;
}
