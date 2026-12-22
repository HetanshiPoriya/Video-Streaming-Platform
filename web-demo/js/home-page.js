import { api, restoreSession } from './api.js';
import { pager, videoCard } from './cards.js';

const $ = id => document.getElementById(id);

function fail(error) {
  $('message').textContent = error.message;
  $('message').classList.add('error');
}

let request = 0;

async function showTrending() {
  const current = ++request;
  const category = $('category').value;
  const { videos } = await api('GET', `/api/trending${category && `?category=${category}`}`);
  if (current !== request) return; // another category was chosen in the meantime
  $('trending').replaceChildren(...videos.map(video => videoCard(video)));
  $('message').classList.remove('error');
  $('message').textContent = videos.length ? '' : 'There are no videos here yet.';
}

function showFeed() {
  $('feed').hidden = false;
  return pager({
    button: $('feed-more'),
    load: last => api('GET', `/api/feed${last ? `?cursor=${encodeURIComponent(last.nextCursor)}` : ''}`),
    show: page => {
      $('feed-videos').append(...page.videos.map(video => videoCard(video)));
      $('feed-empty').hidden = $('feed-videos').children.length > 0;
    },
    hasMore: page => page.nextCursor !== null,
    fail,
  });
}

$('category').addEventListener('change', () => showTrending().catch(fail));
showTrending().catch(fail);
restoreSession().then(signedIn => signedIn && showFeed()).catch(fail);
