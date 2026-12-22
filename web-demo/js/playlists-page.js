import { api, restoreSession } from './api.js';

const $ = id => document.getElementById(id);
const VISIBILITY = { PRIVATE: 'Private', UNLISTED: 'Unlisted', PUBLIC: 'Public' };

function say(text, isError = false) {
  $('message').textContent = text;
  $('message').classList.toggle('error', isError);
}

async function load() {
  const { playlists } = await api('GET', '/api/playlists');
  $('list').replaceChildren(...playlists.map(({ id, title, visibility, videoCount }) => {
    const item = document.createElement('li');
    const link = document.createElement('a');
    link.href = `playlist.html?id=${id}`;
    link.textContent = title;
    const facts = document.createElement('span');
    facts.className = 'hint';
    facts.textContent = `${videoCount} ${videoCount === 1 ? 'video' : 'videos'} · ${VISIBILITY[visibility]}`;
    item.append(link, facts);
    return item;
  }));
  say(playlists.length ? '' : 'You have no playlists yet.');
}

$('new').addEventListener('submit', async event => {
  event.preventDefault();
  const form = event.target;
  form.querySelector('button').disabled = true;
  try {
    await api('POST', '/api/playlists', { title: form.elements.title.value });
    form.reset();
    await load();
  } catch (error) {
    say(error.message, true);
  }
  form.querySelector('button').disabled = false;
});

restoreSession().then(signedIn => {
  $('new').hidden = !signedIn;
  if (signedIn) return load();
  say('Please log in on the Upload page to use playlists.');
}).catch(error => say(error.message, true));
