export type Role = 'STUDENT' | 'TEACHER' | 'ADMIN';

export type Profile = {
  id: number;
  name: string;
  email: string;
  role: Role;
  status: 'PENDING' | 'ACTIVE' | 'DISABLED';
  hasPhoto?: boolean;
  photoVersion?: number;
  displacedDevice?: string | null;
};

export function profilePhotoUrl(profile: Profile) {
  return `/api/v1/auth/profile/photo?v=${profile.photoVersion ?? 0}`;
}

const prefix = '/api/v1';
const messages: Record<number, string> = {
  400: 'Check the information you entered and try again.',
  401: 'Sign in again to continue.',
  403: 'This action is unavailable. Check your access or reload the page.',
  404: 'This item is unavailable or you do not have access.',
  429: 'Too many requests. Wait a few minutes and try again.',
};

export class ApiError extends Error {
  readonly status: number;
  readonly code?: string;

  constructor(status: number, detail?: string, code?: string) {
    super(detail ?? messages[status] ?? 'The service is unavailable. Try again.');
    this.status = status;
    this.code = code;
  }
}

async function request<T>(path: string, options?: RequestInit): Promise<T> {
  const response = await fetch(prefix + path, { credentials: 'same-origin', ...options });
  if (!response.ok) {
    const body: unknown = await response.json().catch(() => null);
    const detail = response.status < 500 && typeof body === 'object' && body !== null
      && 'detail' in body && typeof body.detail === 'string' ? body.detail : undefined;
    const code = response.status < 500 && typeof body === 'object' && body !== null
      && 'code' in body && typeof body.code === 'string' ? body.code : undefined;
    throw new ApiError(response.status, detail, code);
  }
  if (response.status === 204 || response.status === 202) return undefined as T;
  return response.json() as Promise<T>;
}

export function get<T>(path: string) {
  return request<T>(path);
}

export async function post<T = void>(path: string, body?: object): Promise<T> {
  return mutation<T>('POST', path, body);
}

export async function put<T = void>(path: string, body: object): Promise<T> {
  return mutation<T>('PUT', path, body);
}

export function remove(path: string): Promise<void> {
  return mutation<void>('DELETE', path);
}

export function postForm<T>(path: string, body: FormData): Promise<T> {
  return submitForm('POST', path, body);
}

export function putForm<T>(path: string, body: FormData): Promise<T> {
  return submitForm('PUT', path, body);
}

async function submitForm<T>(method: 'POST' | 'PUT', path: string, body: FormData): Promise<T> {
  const csrf = await get<{ token: string; headerName: string }>('/auth/csrf');
  return request<T>(path, { method, headers: { [csrf.headerName]: csrf.token }, body });
}

async function mutation<T>(method: 'POST' | 'PUT' | 'DELETE', path: string, body?: object): Promise<T> {
  const csrf = await get<{ token: string; headerName: string }>('/auth/csrf');
  const headers: Record<string, string> = { [csrf.headerName]: csrf.token };
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  return request<T>(path, {
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body),
  });
}

export function homeFor(role: Role): string {
  switch (role) {
    case 'STUDENT': return '/student';
    case 'TEACHER': return '/teacher';
    case 'ADMIN': return '/admin';
  }
}
