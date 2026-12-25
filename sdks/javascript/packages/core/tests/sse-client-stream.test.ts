import { describe, it, expect, afterEach } from 'vitest';
import http from 'node:http';
import type { AddressInfo } from 'node:net';
import { SseClient } from '../src/sse-client';
import type { FlagChangeEvent, SseConnectionStatus } from '../src/types';

const wait = (ms: number) => new Promise<void>((r) => setTimeout(r, ms));

async function until(condition: () => boolean): Promise<void> {
  const deadline = Date.now() + 3000;
  while (!condition()) {
    if (Date.now() > deadline) throw new Error('Timed out');
    await wait(5);
  }
}

describe('SseClient stream handling', () => {
  let server: http.Server;
  let client: SseClient;
  let connections: http.ServerResponse[];
  let events: FlagChangeEvent[];
  let statuses: SseConnectionStatus[];

  async function start(): Promise<void> {
    connections = [];
    events = [];
    statuses = [];
    server = http.createServer((_req, res) => {
      res.writeHead(200, { 'Content-Type': 'text/event-stream' });
      res.flushHeaders();
      connections.push(res);
    });
    await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve));
    const { port } = server.address() as AddressInfo;
    client = new SseClient(
      `http://127.0.0.1:${port}`,
      'key',
      (event) => events.push(event),
      (status) => statuses.push(status),
    );
    client.connect();
    await until(() => client.getStatus() === 'connected');
  }

  afterEach(async () => {
    client.close();
    server.closeAllConnections();
    await new Promise((resolve) => server.close(resolve));
  });

  it('handles an event whose lines arrive in separate chunks', async () => {
    await start();
    connections[0].write('event: flag-updated\n');
    await wait(50);
    connections[0].write('data: {"flagKey":"dark-mode","timestamp":"2026-01-01T00:00:00Z"}\n');
    await wait(50);
    connections[0].write('\n');

    await until(() => events.length === 1);
    expect(events[0].flagKey).toBe('dark-mode');
  });

  it('does not report an error when paused', async () => {
    await start();
    client.pause();
    await wait(50);

    expect(statuses).not.toContain('error');
    expect(client.getStatus()).toBe('disconnected');
  });

  it('keeps one connection after a quick pause and resume', async () => {
    await start();
    client.pause();
    await wait(50);
    client.resume();
    await until(() => connections.length === 2);
    // Longer than the first retry delay, so a leftover reconnect would show up
    await wait(1500);

    expect(connections).toHaveLength(2);
    expect(client.getStatus()).toBe('connected');
  });
});
