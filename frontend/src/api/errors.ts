/*
 * A single typed error the whole app throws and renders. The backend returns real, meaningful statuses
 * (ADR-0027 Step 5) — 400 with field errors, 401 on expiry, 403 on RBAC/ABAC, 409 on conflicts — and
 * healthcare users must be able to trust them. So every failed call becomes an ApiError carrying the
 * status, a human message, and (for 400) per-field messages, and screens render each as a first-class
 * state rather than a generic "something went wrong".
 */
export type FieldErrors = Record<string, string>;

export class ApiError extends Error {
  readonly status: number;
  readonly fieldErrors: FieldErrors;
  readonly body: unknown;

  constructor(status: number, message: string, fieldErrors: FieldErrors = {}, body?: unknown) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.fieldErrors = fieldErrors;
    this.body = body;
  }

  /** True when the failure is authorization (403) — the UI shows a "not authorized" state, not a retry. */
  get isForbidden(): boolean {
    return this.status === 403;
  }

  get isConflict(): boolean {
    return this.status === 409;
  }

  get isNotFound(): boolean {
    return this.status === 404;
  }
}

/** Spring's error bodies vary (validation vs. our handlers vs. the security filter). Normalize them. */
export function toApiError(status: number, body: unknown): ApiError {
  const b = (body ?? {}) as Record<string, unknown>;
  const fieldErrors: FieldErrors = {};

  // Bean-validation 400s: `errors: [{ field, defaultMessage }]` (enabled in the local profile).
  const rawErrors = b.errors;
  if (Array.isArray(rawErrors)) {
    for (const e of rawErrors as Array<Record<string, unknown>>) {
      const field = typeof e.field === 'string' ? e.field : undefined;
      const msg = typeof e.defaultMessage === 'string' ? e.defaultMessage : 'Invalid value';
      if (field) fieldErrors[field] = msg;
    }
  }

  const message = pickMessage(status, b);
  return new ApiError(status, message, fieldErrors, body);
}

function pickMessage(status: number, b: Record<string, unknown>): string {
  // Our handlers return { error: "invalid_credentials" | "..." }; Spring returns { message } / { error }.
  const known = firstString(b.detail, b.message, b.error);
  if (status === 401) return 'Your session has expired. Please sign in again.';
  if (status === 403) return "You don't have access to do this.";
  if (status === 404) return 'Not found.';
  if (status === 409) return known ?? 'That conflicts with the current state.';
  if (status >= 500) return 'The server ran into a problem. Please try again.';
  if (known && known !== 'No message available') return humanize(known);
  return 'Request failed.';
}

function firstString(...vals: unknown[]): string | undefined {
  for (const v of vals) if (typeof v === 'string' && v.trim()) return v;
  return undefined;
}

// Turn machine codes like "invalid_credentials" / "outside_send_window" into a readable sentence.
function humanize(code: string): string {
  if (!/^[a-z0-9_]+$/.test(code)) return code;
  const s = code.replace(/_/g, ' ');
  return s.charAt(0).toUpperCase() + s.slice(1);
}
