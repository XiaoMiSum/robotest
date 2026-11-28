import { readFileSync, statSync } from 'node:fs';
import path from 'node:path';
import { APP_HOST, CORS_PROBE_ROUTE, SMOKE_ROUTE } from '../shared/origins.mjs';

const MIME = Object.freeze({
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.mjs': 'text/javascript; charset=utf-8',
  '.cjs': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.map': 'application/json; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.gif': 'image/gif',
  '.webp': 'image/webp',
  '.ico': 'image/x-icon',
  '.woff': 'font/woff',
  '.woff2': 'font/woff2',
  '.ttf': 'font/ttf',
  '.otf': 'font/otf',
  '.wasm': 'application/wasm',
  '.txt': 'text/plain; charset=utf-8',
});

export function mimeFor(filePath) {
  return MIME[path.extname(filePath).toLowerCase()] ?? 'application/octet-stream';
}

export function errorResponse(status, message) {
  return new Response(`${message}\n`, {
    status,
    headers: { 'Content-Type': 'text/plain; charset=utf-8', 'X-Content-Type-Options': 'nosniff' },
  });
}

function fileResponse(filePath, contentType) {
  const bytes = readFileSync(filePath);
  return new Response(new Uint8Array(bytes), {
    status: 200,
    headers: {
      'Content-Type': contentType,
      'X-Content-Type-Options': 'nosniff',
      'Cache-Control': 'no-cache',
    },
  });
}

export function resolveResource(pathname, webDist) {
  if (pathname.includes('\\') || pathname.includes('\0')) {
    return { kind: 'error', status: 403, message: 'forbidden path' };
  }

  let relative;
  try {
    relative = decodeURIComponent(pathname).replace(/^\/+/, '');
  } catch {
    return { kind: 'error', status: 400, message: 'malformed path' };
  }

  if (relative.includes('\\') || relative.includes('\0')) {
    return { kind: 'error', status: 403, message: 'forbidden path' };
  }

  const target = path.resolve(webDist, relative);
  const inside = path.relative(webDist, target);
  if (inside.startsWith('..') || path.isAbsolute(inside)) {
    return { kind: 'error', status: 403, message: 'directory traversal denied' };
  }

  let stats;
  try {
    stats = statSync(target);
  } catch {
    return path.extname(target)
      ? { kind: 'error', status: 404, message: 'resource not found' }
      : { kind: 'spa' };
  }

  if (stats.isDirectory()) return { kind: 'spa' };
  if (stats.isFile()) return { kind: 'file', path: target };
  return { kind: 'error', status: 404, message: 'resource not found' };
}

export function createAppProtocolHandler({ webDist, smokeEntry, corsEntry, smoke = false, corsProbe = false }) {
  const debug = (message) => {
    if (process.env.ROBOTEST_DESKTOP_DEBUG === '1') console.error(`[desktop:protocol] ${message}`);
  };

  return async (request) => {
    debug(`request ${request.url}`);
    let url;
    try {
      url = new URL(request.url);
    } catch {
      return errorResponse(400, 'malformed url');
    }

    if (url.protocol !== 'app:' || url.hostname !== APP_HOST) {
      return errorResponse(403, 'forbidden origin');
    }

    if (smoke && url.pathname.startsWith(SMOKE_ROUTE)) {
      try {
        return fileResponse(smokeEntry, 'text/html; charset=utf-8');
      } catch {
        return errorResponse(500, 'smoke entry missing');
      }
    }

    if (corsProbe && url.pathname.startsWith(CORS_PROBE_ROUTE)) {
      try {
        return fileResponse(corsEntry, 'text/html; charset=utf-8');
      } catch {
        return errorResponse(500, 'cors probe entry missing');
      }
    }

    const resolved = resolveResource(url.pathname, webDist);
    if (resolved.kind === 'error') return errorResponse(resolved.status, resolved.message);

    const target = resolved.kind === 'spa' ? path.join(webDist, 'index.html') : resolved.path;
    try {
      return fileResponse(target, mimeFor(target));
    } catch {
      return errorResponse(404, 'resource not found');
    }
  };
}

export function registerAppScheme(protocol) {
  protocol.registerSchemesAsPrivileged([
    {
      scheme: 'app',
      privileges: { standard: true, secure: true, supportFetchAPI: true, stream: true },
    },
  ]);
}

export function installAppProtocol(protocol, options) {
  protocol.handle('app', createAppProtocolHandler(options));
}
