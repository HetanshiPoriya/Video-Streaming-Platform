import { api, restoreSession } from './api.js';
import { age, pager, videoCard } from './cards.js';

const $ = id => document.getElementById(id);

function say(text, isError = false) {
  $('message').textContent = text;
  $('message').classList.toggle('error', isError);
}

const showEmpty = () => say($('history').children.length ? '' : 'Videos you watch appear here.');

function historyCard({ video, positionSec, watchedAt }) {
  const card = videoCard(video, { watchedSec: positionSec });
  const watched = document.createElement('span');
  watched.className = 'hint';
  watched.textContent = `Watched ${age(watchedAt)}`;
  const remove = document.createElement('button');
  remove.type = 'button';
  remove.className = 'link';
  remove.textContent = 'Remove';
  remove.setAttribute('aria-label', `Remove ${video.title} from the history`);
  remove.addEventListener('click', async () => {
    try {
      await api('DELETE', `/api/history/${video.id}`);
      card.remove();
      showEmpty();
    } catch (error) {
      say(error.message, true);
    }
  });
  card.append(watched, remove);
  return card;
}

restoreSession().then(signedIn => {
  if (!signedIn) {
    say('Please log in on the Upload page to see your history.');
    return;
  }
  pager({
    button: $('more'),
    load: last => api('GET', `/api/history${last ? `?cursor=${encodeURIComponent(last.nextCursor)}` : ''}`),
    show: page => {
      $('history').append(...page.items.map(historyCard));
      showEmpty();
    },
    hasMore: page => page.nextCursor !== null,
    fail: error => say(error.message, true),
  });
}).catch(error => say(error.message, true));
