export const APP_HOST = 'robotest';
export const APP_ORIGIN = `app://${APP_HOST}`;
export const SMOKE_ROUTE = '/__smoke__';
export const CORS_PROBE_ROUTE = '/__cors__';
export const SMOKE_SERVER_PORT = 5199;
export const CORS_PROBE_PORT = 5201;

export const DEV_ORIGINS = Object.freeze([
  'http://127.0.0.1:5173',
  'http://localhost:5173',
]);

export const SMOKE_ORIGINS = Object.freeze([
  `http://127.0.0.1:${SMOKE_SERVER_PORT}`,
  `http://localhost:${SMOKE_SERVER_PORT}`,
]);

export function originOf(url) {
  return `${url.protocol}//${url.host}`;
}

export function parseUrl(value) {
  try {
    return new URL(value);
  } catch {
    return null;
  }
}

export function isAppUrl(value, appOrigin = APP_ORIGIN) {
  const url = typeof value === 'string' ? parseUrl(value) : value;
  return url !== null && originOf(url) === appOrigin;
}

export function matchesOrigin(value, allowedOrigins) {
  const url = typeof value === 'string' ? parseUrl(value) : value;
  if (url === null) return false;
  const actual = originOf(url);
  return allowedOrigins.some((origin) => actual === origin);
}

export function isExternalHttps(value) {
  const url = typeof value === 'string' ? parseUrl(value) : value;
  return url !== null && url.protocol === 'https:' && url.hostname.length > 0;
}

export function isAllowedRendererOrigin(href, allowedOrigins) {
  return matchesOrigin(href, allowedOrigins);
}
