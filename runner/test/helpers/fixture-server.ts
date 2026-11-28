import { readFileSync } from 'node:fs';
import { createServer, type Server } from 'node:http';
import path from 'node:path';

export interface FixtureServer {
  origin: string;
  url: string;
  close: () => Promise<void>;
}

/** 只服务本地固定契约页：其他路径一律 404，杜绝任意目标导航。 */
export function startFixtureServer(): Promise<FixtureServer> {
  const html = readFileSync(path.resolve('test/fixtures/fixed-page/index.html'), 'utf8');
  const server: Server = createServer((request, response) => {
    if (request.url === '/' || (request.url ?? '').startsWith('/?')) {
      response.writeHead(200, { 'content-type': 'text/html; charset=utf-8' });
      response.end(html);
      return;
    }
    response.writeHead(404, { 'content-type': 'text/plain; charset=utf-8' });
    response.end('not found');
  });

  return new Promise((resolve) => {
    server.listen(0, '127.0.0.1', () => {
      const address = server.address();
      const port = typeof address === 'object' && address !== null ? address.port : 0;
      const origin = `http://127.0.0.1:${port}`;
      resolve({
        origin,
        url: `${origin}/`,
        close: () =>
          new Promise((done) => {
            server.close(() => done());
          }),
      });
    });
  });
}
