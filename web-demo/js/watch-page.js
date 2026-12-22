import { accessToken, api, restoreSession } from './api.js';
import { videoCard } from './cards.js';
import { showComments } from './comments.js';
import { showEngagement } from './engagement.js';
import { openPlaylist, showSaveButton } from './playlist-panel.js';
import { formatTime } from './time.js';

const VIEW_AFTER_SEC = 30;
const SAVE_EVERY_MS = 15_000;
const HLS = 'application/vnd.apple.mpegurl';
const $ = id => document.getElementById(id);
const player = $('player');
const address = new URLSearchParams(location.search);
const videoId = address.get('v');
const playlistId = address.get('list');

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

/** A view counts after 30 seconds of watching, or half of a shorter video. Skipped parts do not count. */
function reportView() {
  let watched = 0;
  for (let i = 0; i < player.played.length; i++) watched += player.played.end(i) - player.played.start(i);
  if (watched < Math.min(VIEW_AFTER_SEC, player.duration / 2)) return;
  player.removeEventListener('timeupdate', reportView);
  api('POST', `/api/videos/${videoId}/views`).catch(() => { /* one missing view is no reason to disturb */ });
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
  player.addEventListener('timeupdate', reportView);
  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'hidden' && !player.paused) savePosition();
  });
  player.addEventListener('error', () => say('The video could not be played. Please reload the page.', true));

  if (video.thumbnailUrl) player.poster = video.thumbnailUrl;
  player.src = video.playbackUrl;
  // Only when a playlist continues. The browser may refuse, and then the viewer presses play.
  if (address.has('autoplay')) player.play().catch(() => {});
}

async function showUpNext() {
  const { videos } = await api('GET', `/api/videos/${videoId}/up-next`);
  $('up-next').querySelector('ul').replaceChildren(...videos.map(video => videoCard(video)));
  $('up-next').hidden = videos.length === 0;
}

async function open() {
  if (!videoId) throw new Error('No video was chosen.');
  await restoreSession().catch(() => { /* watching works without signing in */ });
  const video = await api('GET', `/api/videos/${encodeURIComponent(videoId)}`);
  document.title = `${video.title} · StreamTube`;
  $('title').textContent = video.title;
  showEngagement(video);
  $('description').textContent = video.description ?? '';
  $('watch').hidden = false;
  player.hidden = !video.playbackUrl;
  $('player-info').hidden = !video.playbackUrl;
  if (video.status === 'READY') {
    showComments(video);
    showUpNext().catch(() => { /* the video matters more than suggestions */ });
    if (accessToken() && video.visibility !== 'PRIVATE') showSaveButton(videoId);
    if (playlistId) openPlaylist(playlistId, videoId, player).catch(() => { /* deleted or private by now */ });
  }
  if (video.playbackUrl) {
    play(video);
    if (video.visibility === 'PRIVATE') say('This video is private. Only you can watch it.');
  } else {
    say('This video is not ready yet.');
  }
}

open().catch(error => say(error.message, true));
