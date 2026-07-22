/*
 * Read-only JWT claim decoding for UI purposes only (ADR-0012 claim design). The client NEVER trusts
 * these for authorization — the backend re-verifies signature/expiry/issuer and enforces RBAC/ABAC on
 * every request. We decode claims solely to shape the UI: whose name to show, which actions to offer,
 * and to pre-empt an obviously-expired token before firing a request.
 */
export interface JwtClaims {
  sub: string;
  tenant_id: string;
  roles: string[];
  facility_ids: string[];
  department_ids: string[];
  exp: number; // seconds since epoch
  iat: number;
}

function base64UrlDecode(segment: string): string {
  const padded = segment.replace(/-/g, '+').replace(/_/g, '/');
  const withPad = padded + '='.repeat((4 - (padded.length % 4)) % 4);
  return decodeURIComponent(
    atob(withPad)
      .split('')
      .map((c) => '%' + c.charCodeAt(0).toString(16).padStart(2, '0'))
      .join(''),
  );
}

export function decodeClaims(token: string): JwtClaims | null {
  try {
    const [, payload] = token.split('.');
    if (!payload) return null;
    const raw = JSON.parse(base64UrlDecode(payload));
    return {
      sub: String(raw.sub ?? ''),
      tenant_id: String(raw.tenant_id ?? ''),
      roles: Array.isArray(raw.roles) ? raw.roles.map(String) : [],
      facility_ids: Array.isArray(raw.facility_ids) ? raw.facility_ids.map(String) : [],
      department_ids: Array.isArray(raw.department_ids) ? raw.department_ids.map(String) : [],
      exp: Number(raw.exp ?? 0),
      iat: Number(raw.iat ?? 0),
    };
  } catch {
    return null;
  }
}

export function isExpired(claims: JwtClaims | null): boolean {
  if (!claims) return true;
  return claims.exp * 1000 <= Date.now();
}
