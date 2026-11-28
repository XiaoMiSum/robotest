import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import path from 'node:path';

export const SERVICE_MARKER_FILE = 'service-origin.json';

export function shouldClearSession(previousOrigin, nextOrigin) {
  if (typeof previousOrigin !== 'string' || previousOrigin.length === 0) return false;
  if (typeof nextOrigin !== 'string' || nextOrigin.length === 0) return false;
  return previousOrigin !== nextOrigin;
}

export function readServiceOrigin(userDataPath) {
  const marker = path.join(userDataPath, SERVICE_MARKER_FILE);
  if (!existsSync(marker)) return null;
  try {
    const parsed = JSON.parse(readFileSync(marker, 'utf8'));
    return typeof parsed?.serverOrigin === 'string' ? parsed.serverOrigin : null;
  } catch {
    return null;
  }
}

export function writeServiceOrigin(userDataPath, serverOrigin) {
  mkdirSync(userDataPath, { recursive: true });
  const marker = path.join(userDataPath, SERVICE_MARKER_FILE);
  writeFileSync(marker, `${JSON.stringify({ serverOrigin: serverOrigin ?? null }, null, 2)}\n`);
}

export async function isolateSessionForService(session, userDataPath, serverOrigin) {
  const previousOrigin = readServiceOrigin(userDataPath);
  if (shouldClearSession(previousOrigin, serverOrigin)) {
    await session.clearStorageData();
  }
  writeServiceOrigin(userDataPath, serverOrigin);
  return { previousOrigin, nextOrigin: serverOrigin ?? null };
}
