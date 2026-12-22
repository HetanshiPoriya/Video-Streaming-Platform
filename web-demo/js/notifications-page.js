import { api, restoreSession } from './api.js';
import { age, pager } from './cards.js';

const $ = id => document.getElementById(id);

function say(text, isError = false) {
  $('message').textContent = text;
  $('message').classList.toggle('error', isError);
}

function row({ id, videoId, videoTitle, channelName, createdAt, read }) {
  const item = document.createElement('li');
  item.dataset.id = id;
  const link = document.createElement('a');
  link.href = `watch.html?v=${videoId}`;
  link.textContent = `${channelName}: ${videoTitle}`;
  link.classList.toggle('new', !read);
  const when = document.createElement('span');
  when.className = 'hint';
  when.textContent = `${read ? '' : 'New · '}${age(createdAt)}`;
  item.append(link, when);
  return item;
}

const markRead = () => api('POST', '/api/notifications/read').catch(() => { /* they stay new until next time */ });
const isShown = id => $('list').querySelector(`[data-id="${id}"]`);

restoreSession().then(async signedIn => {
  if (!signedIn) {
    say('Please log in on the Upload page first.');
    return;
  }
  addEventListener('notification', ({ detail }) => {
    if (!isShown(detail.id)) $('list').prepend(row(detail));
    say('');
    markRead();
  });
  await pager({
    button: $('more'),
    load: last => api('GET', `/api/notifications${last ? `?cursor=${encodeURIComponent(last.nextCursor)}` : ''}`),
    show: page => {
      $('list').append(...page.notifications.filter(({ id }) => !isShown(id)).map(row));
      say($('list').children.length ? '' : 'New videos of channels you subscribe to are announced here.');
    },
    hasMore: page => page.nextCursor !== null,
    fail: error => say(error.message, true),
  });
  markRead(); // after loading, so this visit still shows which ones are new
}).catch(error => say(error.message, true));
