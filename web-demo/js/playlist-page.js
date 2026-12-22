import { api, restoreSession } from './api.js';
import { videoCard } from './cards.js';

const $ = id => document.getElementById(id);
const id = new URLSearchParams(location.search).get('id');
const path = `/api/playlists/${encodeURIComponent(id)}`;

function say(text, isError = false) {
  $('message').textContent = text;
  $('message').classList.toggle('error', isError);
}

async function attempt(action) {
  try {
    await action();
  } catch (error) {
    say(error.message, true);
  }
}

function show(playlist) {
  document.title = `${playlist.title} · StreamTube`;
  $('title').textContent = playlist.title;
  $('owner').textContent = `${playlist.ownerName} (${playlist.ownerHandle})`;
  $('controls').hidden = !playlist.mine;
  $('visibility').value = playlist.visibility;
  $('items').replaceChildren(...playlist.videos.map(video => {
    const card = videoCard(video, { playlistId: playlist.id });
    if (playlist.mine) {
      const remove = document.createElement('button');
      remove.type = 'button';
      remove.className = 'link';
      remove.textContent = 'Remove';
      remove.setAttribute('aria-label', `Remove ${video.title} from the playlist`);
      remove.addEventListener('click', () => attempt(async () => {
        await api('DELETE', `${path}/items/${video.id}`);
        show(await api('GET', path));
      }));
      card.append(remove);
    }
    return card;
  }));
  $('playlist').hidden = false;
  say(playlist.videos.length ? '' : 'This playlist is empty. Use Save below a video to add it.');
}

$('visibility').addEventListener('change', event =>
  attempt(async () => {
    show(await api('PATCH', path, { visibility: event.target.value }));
    say('Saved.');
  }));
$('rename').addEventListener('click', () => {
  const title = prompt('New title', $('title').textContent)?.trim();
  if (title) attempt(async () => show(await api('PATCH', path, { title })));
});
$('delete').addEventListener('click', () => {
  if (!confirm('Delete this playlist? The videos themselves stay.')) return;
  attempt(async () => {
    await api('DELETE', path);
    location.href = 'playlists.html';
  });
});

attempt(async () => {
  if (!id) throw new Error('No playlist was chosen.');
  await restoreSession().catch(() => { /* public playlists work without signing in */ });
  show(await api('GET', path));
});
