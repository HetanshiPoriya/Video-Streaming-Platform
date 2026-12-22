// A minimal STOMP client. All parts of a page share one WebSocket for their live messages.

import { freshToken } from './api.js';

const RECONNECT_MS = 5000;
const listeners = new Map(); // queue name -> function
let socket = null;
let connecting = false;

const frame = (command, headers) =>
  `${command}\n${Object.entries(headers).map(([key, value]) => `${key}:${value}`).join('\n')}\n\n\0`;

const send = (command, headers) => {
  if (socket?.ready) socket.send(frame(command, headers));
};
const subscribe = queue => send('SUBSCRIBE', { id: queue, destination: `/user/queue/${queue}` });

async function connect() {
  if (socket || connecting || listeners.size === 0) return;
  connecting = true;
  const token = await freshToken().catch(() => null);
  connecting = false;
  if (listeners.size === 0) return; // stopped in the meantime
  if (!token) {
    setTimeout(connect, RECONNECT_MS);
    return;
  }
  const scheme = location.protocol === 'https:' ? 'wss' : 'ws';
  const current = socket = new WebSocket(`${scheme}://${location.host}/ws`);
  current.onopen = () => current.send(frame('CONNECT', {
    'accept-version': '1.2',
    host: location.host,
    'heart-beat': '0,0',
    Authorization: `Bearer ${token}`,
  }));
  current.onmessage = ({ data }) => {
    const command = data.slice(0, data.indexOf('\n'));
    if (command === 'CONNECTED') {
      current.ready = true;
      for (const queue of listeners.keys()) subscribe(queue);
    } else if (command === 'MESSAGE') {
      const queue = data.match(/^subscription:(.*)$/m)[1].trim();
      listeners.get(queue)?.(JSON.parse(data.slice(data.indexOf('\n\n') + 2, data.lastIndexOf('\0'))));
    }
  };
  current.onclose = () => {
    if (socket === current) socket = null;
    setTimeout(connect, RECONNECT_MS); // does nothing when nobody is listening any more
  };
}

/** Calls onMessage for every live message of a queue until the returned function is called. */
export function listen(queue, onMessage) {
  listeners.set(queue, onMessage);
  subscribe(queue);
  connect();
  return () => {
    if (listeners.get(queue) !== onMessage) return;
    listeners.delete(queue);
    if (listeners.size > 0) {
      send('UNSUBSCRIBE', { id: queue });
    } else {
      const last = socket;
      socket = null;
      last?.close();
    }
  };
}
