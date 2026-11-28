import path from 'node:path';
import { isAppUrl, isExternalHttps, matchesOrigin, parseUrl } from '../shared/origins.mjs';

export const NAVIGATION = Object.freeze({
  APP: 'app',
  EXTERNAL_HTTPS: 'external-https',
  DENY: 'deny',
});

export function classifyNavigation(rawUrl, { appOrigin, localOrigins = [] }) {
  const url = parseUrl(rawUrl);
  if (url === null) return NAVIGATION.DENY;
  if (isAppUrl(url, appOrigin)) return NAVIGATION.APP;
  if (localOrigins.length > 0 && matchesOrigin(url, localOrigins)) return NAVIGATION.APP;
  if (isExternalHttps(url)) return NAVIGATION.EXTERNAL_HTTPS;
  return NAVIGATION.DENY;
}

export function safeDownloadFilename(name) {
  const base = path.basename(String(name)).replace(/[\\/:*?"<>|\u0000-\u001f]/g, '_').trim();
  return base.slice(0, 120) || 'download';
}
