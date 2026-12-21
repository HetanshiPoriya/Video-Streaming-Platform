import { accessToken, api, restoreSession } from './api.js';
import { formatTime } from './time.js';

const SAVE_EVERY_MS = 15_000;
const HLS = 'application/vnd.apple.mpegurl';
const $ = id => document.getElementById(id);
const player = $('player');
const videoId = new URLSearchParams(location.search).get('v');

let lastSaved = null;

function say(text, isError = false) {
  $('message').textContent = text;
  $('message').classList.toggle('error', isError);
}

function savePosition() {
  const position = Math.floor(player.currentTime);
  if (!accessToken() || position === lastSaved) return;
  lastSaved = position;
  api('PUT', `/api/videos/${videoId}/progress`, { positionSec: position })
    .catch(() => { lastSaved = null; }); // the next save tries again
}

function play(video) {
  if (!player.canPlayType(HLS)) {
    say('This browser cannot play HLS video by itself. Please use a current version of Chrome, Edge or Safari.', true);
    return;
  }
  player.addEventListener('loadedmetadata', () => {
    if (video.resumeAt === null) return;
    player.currentTime = video.resumeAt;
    $('resumed-text').textContent = `Continuing from ${formatTime(video.resumeAt)}.`;
    $('resumed').hidden = false;
  }, { once: true });
  $('start-over').addEventListener('click', () => {
    player.currentTime = 0;
    $('resumed').hidden = true;
  });

  // The browser switches quality by itself; the picture size shows which one is playing.
  player.addEventListener('resize', () => {
    const lines = Math.min(player.videoWidth, player.videoHeight);
    $('quality').textContent = `Quality: ${lines}p (automatic, from ${video.renditions.join(', ')}).`;
  });

  setInterval(() => { if (!player.paused) savePosition(); }, SAVE_EVERY_MS);
  player.addEventListener('pause', savePosition);
  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'hidden' && !player.paused) savePosition();
  });
  player.addEventListener('error', () => say('The video could not be played. Please reload the page.', true));

  if (video.thumbnailUrl) player.poster = video.thumbnailUrl;
  player.src = video.playbackUrl;
}

async function open() {
  if (!videoId) throw new Error('No video was chosen.');
  await restoreSession().catch(() => { /* watching works without signing in */ });
  const video = await api('GET', `/api/videos/${encodeURIComponent(videoId)}`);
  document.title = `${video.title} · StreamTube`;
  $('title').textContent = video.title;
  $('channel').textContent = `${video.channel.name} (${video.channel.handle})`;
  $('description').textContent = video.description ?? '';
  $('watch').hidden = false;
  player.hidden = !video.playbackUrl;
  $('player-info').hidden = !video.playbackUrl;
  if (video.playbackUrl) {
    play(video);
  } else if (video.status === 'READY') {
    say('Private videos cannot be played yet. Choose "Unlisted" on My videos to watch it with the link.');
  } else {
    say('This video is not ready yet.');
  }
}

open().catch(error => say(error.message, true));
