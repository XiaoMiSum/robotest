import { createServer, type IncomingMessage } from 'node:http';
import { WebSocketServer, type WebSocket, type RawData } from 'ws';

export interface MockRunnerServerOptions {
  path?: string;
  expectedAuthorization?: string;
  onRegister?: (frame: Record<string, unknown>, ws: WebSocket) => void;
  onHeartbeat?: (frame: Record<string, unknown>, ws: WebSocket) => void;
}

export interface MockRunnerServer {
  url: string;
  close: () => Promise<void>;
  connections: WebSocket[];
  received: Array<Record<string, unknown>>;
  send: (ws: WebSocket, frame: Record<string, unknown>) => void;
}

export async function startMockRunnerServer(options: MockRunnerServerOptions = {}): Promise<MockRunnerServer> {
  const path = options.path ?? '/ws/runner';
  const connections: WebSocket[] = [];
  const received: Array<Record<string, unknown>> = [];
  const httpServer = createServer((_req, res) => {
    res.statusCode = 404;
    res.end('not found');
  });
  const wss = new WebSocketServer({ noServer: true });

  httpServer.on('upgrade', (req: IncomingMessage, socket, head) => {
    const url = new URL(req.url ?? '/', 'http://127.0.0.1');
    if (url.pathname !== path) {
      socket.write('HTTP/1.1 404 Not Found\r\n\r\n');
      socket.destroy();
      return;
    }
    if (options.expectedAuthorization !== undefined) {
      const auth = req.headers['authorization'];
      if (auth !== options.expectedAuthorization) {
        socket.write('HTTP/1.1 401 Unauthorized\r\n\r\n');
        socket.destroy();
        return;
      }
    }
    wss.handleUpgrade(req, socket, head, (ws) => {
      wss.emit('connection', ws, req);
    });
  });

  wss.on('connection', (ws) => {
    connections.push(ws);
    ws.on('message', (data: RawData) => {
      const text = Buffer.isBuffer(data) ? data.toString('utf8') : String(data);
      let parsed: unknown;
      try { parsed = JSON.parse(text); } catch { return; }
      if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return;
      const frame = parsed as Record<string, unknown>;
      received.push(frame);
      if (frame['type'] === 'register') options.onRegister?.(frame, ws);
      if (frame['type'] === 'heartbeat') options.onHeartbeat?.(frame, ws);
    });
  });

  await new Promise<void>((resolve) => httpServer.listen(0, '127.0.0.1', () => resolve()));
  const addr = httpServer.address();
  const port = typeof addr === 'object' && addr ? addr.port : 0;
  return {
    url: `ws://127.0.0.1:${port}${path}`,
    connections,
    received,
    send: (ws, frame) => ws.send(JSON.stringify(frame)),
    close: async () => {
      for (const ws of connections) try { ws.close(); } catch {}
      await new Promise<void>((resolve) => wss.close(() => resolve()));
      await new Promise<void>((resolve) => httpServer.close(() => resolve()));
    },
  };
}
