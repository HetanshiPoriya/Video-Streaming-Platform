// Playlists on the watch page: saving the video, and playing a playlist from start to end.
import { api } from './api.js';
import { videoCard } from './cards.js';

const $ = id => document.getElementById(id);

function say(text, isError = false) {
  $('save-message').textContent = text;
  $('save-message').classList.toggle('error', isError);
}

function addChoice(playlist, videoId) {
  const label = document.createElement('label');
  const box = document.createElement('input');
  box.type = 'checkbox';
  box.checked = playlist.containsVideo;
  box.addEventListener('change', async () => {
    box.disabled = true;
    try {
      if (box.checked) await api('POST', `/api/playlists/${playlist.id}/items`, { videoId });
      else await api('DELETE', `/api/playlists/${playlist.id}/items/${videoId}`);
      say(box.checked ? 'Saved.' : 'Removed.');
    } catch (error) {
      box.checked = !box.checked;
      say(error.message, true);
    }
    box.disabled = false;
  });
  label.append(box, playlist.title);
  $('save-lists').append(label);
}

export function showSaveButton(videoId) {
  const button = $('save');
  const panel = $('save-panel');
  button.hidden = false;
  button.addEventListener('click', async () => {
    panel.hidden = !panel.hidden;
    button.setAttribute('aria-expanded', !panel.hidden);
    if (panel.hidden) return;
    say('');
    try {
      const { playlists } = await api('GET', `/api/playlists?videoId=${videoId}`);
      $('save-lists').querySelectorAll('label').forEach(label => label.remove());
      playlists.forEach(playlist => addChoice(playlist, videoId));
    } catch (error) {
      say(error.message, true);
    }
  });
  panel.addEventListener('submit', async event => {
    event.preventDefault();
    const submit = panel.querySelector('button');
    submit.disabled = true;
    try {
      const created = await api('POST', '/api/playlists', { title: panel.elements.title.value });
      panel.reset();
      await api('POST', `/api/playlists/${created.id}/items`, { videoId });
      addChoice({ ...created, containsVideo: true }, videoId);
      say('Saved to a new private playlist.');
    } catch (error) {
      say(error.message, true);
    }
    submit.disabled = false;
  });
}

/** Lists the playlist below the video and continues with its next video at the end. */
export async function openPlaylist(id, videoId, player) {
  const playlist = await api('GET', `/api/playlists/${encodeURIComponent(id)}`);
  const place = playlist.videos.findIndex(video => video.id === videoId);
  $('playlist-title').textContent = playlist.title;
  $('playlist-title').href = `playlist.html?id=${playlist.id}`;
  $('playlist-place').textContent = place < 0 ? '' : `${place + 1} of ${playlist.videos.length}`;
  $('playlist').querySelector('ul').replaceChildren(...playlist.videos.map(video => {
    const card = videoCard(video, { playlistId: playlist.id });
    if (video.id === videoId) {
      card.classList.add('current');
      card.querySelector('a').setAttribute('aria-current', 'true');
    }
    return card;
  }));
  $('playlist').hidden = false;
  const next = place < 0 ? null : playlist.videos[place + 1];
  if (next) {
    player.addEventListener('ended', () => {
      location.href = `watch.html?v=${next.id}&list=${playlist.id}&autoplay=1`;
    });
  }
}
