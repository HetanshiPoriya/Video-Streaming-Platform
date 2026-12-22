// Talks to the REST API and renews the access token when it expires.

const REFRESH_KEY = 'streamtube.refreshToken';
let token = null;
let refreshing = null;

export class ApiError extends Error {
  constructor(status, body) {
    super(body?.message ?? `Request failed (${status})`);
    this.status = status;
    this.code = body?.code;
  }
}

async function call(method, path, body) {
  const headers = {};
  if (body) headers['Content-Type'] = 'application/json';
  if (token) headers.Authorization = `Bearer ${token}`;
  const response = await fetch(path, {
    method,
    headers,
    body: body && JSON.stringify(body),
    keepalive: method === 'PUT', // the watch position is still saved when the page closes
  });
  const text = await response.text();
  let data = null;
  try { data = text ? JSON.parse(text) : null; } catch { /* not JSON, for example a proxy error page */ }
  if (!response.ok) throw new ApiError(response.status, data);
  return data;
}

export const accessToken = () => token;

export async function api(method, path, body) {
  try {
    return await call(method, path, body);
  } catch (error) {
    if (error.status !== 401 || !localStorage.getItem(REFRESH_KEY)) throw error;
    await refresh();
    return call(method, path, body);
  }
}

function keep(tokens) {
  token = tokens.accessToken;
  localStorage.setItem(REFRESH_KEY, tokens.refreshToken);
}

/** A refresh token works once, so parallel requests must share a single refresh. */
function refresh() {
  refreshing ??= call('POST', '/api/auth/refresh', { refreshToken: localStorage.getItem(REFRESH_KEY) })
    .then(keep)
    .catch(error => {
      if (error.status === 401) forget();
      throw error;
    })
    .finally(() => { refreshing = null; });
  return refreshing;
}

function forget() {
  token = null;
  localStorage.removeItem(REFRESH_KEY);
}

/** The access token, renewed if it is about to expire. Null for guests. */
export async function freshToken() {
  if (!token) return null;
  const expires = JSON.parse(atob(token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/'))).exp * 1000;
  if (expires - Date.now() < 30_000) await refresh();
  return token;
}

/** Several parts of a page may ask; only the first one contacts the server. */
export async function restoreSession() {
  if (token) return true;
  if (!localStorage.getItem(REFRESH_KEY)) return false;
  try {
    await refresh();
    return true;
  } catch (error) {
    if (error.status === 401) return false;
    throw error;
  }
}

export async function login(credentials) {
  keep(await call('POST', '/api/auth/login', credentials));
  dispatchEvent(new Event('signed-in'));
}

export async function register(details) {
  keep((await call('POST', '/api/auth/register', details)).tokens);
  dispatchEvent(new Event('signed-in'));
}

export async function logout() {
  const refreshToken = localStorage.getItem(REFRESH_KEY);
  forget();
  dispatchEvent(new Event('signed-out'));
  if (refreshToken) await call('POST', '/api/auth/logout', { refreshToken });
}
