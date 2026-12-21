// A minimal STOMP client that receives this user's processing updates over a WebSocket.

import { accessToken } from './api.js';

const RECONNECT_MS = 5000;

const frame = (command, headers) =>
  `${command}\n${Object.entries(headers).map(([key, value]) => `${key}:${value}`).join('\n')}\n\n\0`;

/** Calls onStatus for every update until the returned function is called. */
export function watchVideoStatus(onStatus) {
  let socket = null;
  let closed = false;

  function connect() {
    const scheme = location.protocol === 'https:' ? 'wss' : 'ws';
    socket = new WebSocket(`${scheme}://${location.host}/ws`);
    socket.onopen = () => socket.send(frame('CONNECT', {
      'accept-version': '1.2',
      host: location.host,
      'heart-beat': '0,0',
      Authorization: `Bearer ${accessToken()}`,
    }));
    socket.onmessage = ({ data }) => {
      const command = data.slice(0, data.indexOf('\n'));
      if (command === 'CONNECTED') {
        socket.send(frame('SUBSCRIBE', { id: 'status', destination: '/user/queue/video-status' }));
      } else if (command === 'MESSAGE') {
        onStatus(JSON.parse(data.slice(data.indexOf('\n\n') + 2, data.lastIndexOf('\0'))));
      }
    };
    socket.onclose = () => { if (!closed) setTimeout(() => { if (!closed) connect(); }, RECONNECT_MS); };
  }

  connect();
  return () => {
    closed = true;
    socket.close();
  };
}
