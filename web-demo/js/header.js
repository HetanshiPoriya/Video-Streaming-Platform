// The header of every page: search with suggestions, and the menu.
import { api, restoreSession } from './api.js';
import { listen } from './live.js';

const SUGGEST_AFTER_MS = 200;
const PAGES = [['index.html', 'Home'], ['history.html', 'History'], ['playlists.html', 'Playlists'],
  ['studio.html', 'My videos'], ['upload.html', 'Upload'], ['notifications.html', 'Notifications']];

const header = document.querySelector('header');
header.innerHTML = `
  <a class="brand" href="index.html">StreamTube</a>
  <form action="search.html" role="search">
    <input name="q" type="search" maxlength="100" required placeholder="Search" aria-label="Search"
           list="suggestions" autocomplete="off">
    <datalist id="suggestions"></datalist>
    <button>Search</button>
  </form>
  <nav></nav>
  <p class="toast" role="status" hidden></p>`;

const here = location.pathname.split('/').pop() || 'index.html';
for (const [href, label] of PAGES) {
  const link = document.createElement('a');
  link.href = href;
  link.textContent = label;
  if (href === here) link.setAttribute('aria-current', 'page');
  header.querySelector('nav').append(link);
}

const input = header.querySelector('input');
if (here === 'search.html') input.value = new URLSearchParams(location.search).get('q') ?? '';

let timer = null;
input.addEventListener('input', () => {
  clearTimeout(timer);
  const typed = input.value.trim();
  if (typed.length < 2) return;
  timer = setTimeout(async () => {
    try {
      const { suggestions } = await api('GET', `/api/search/suggest?q=${encodeURIComponent(typed)}`);
      if (input.value.trim() !== typed) return; // the visitor typed on
      header.querySelector('datalist').replaceChildren(...suggestions.map(title => new Option(title, title)));
    } catch { /* searching works without suggestions */ }
  }, SUGGEST_AFTER_MS);
});

// Notifications: a number in the menu, and a short message when a new one arrives.
const TOAST_MS = 8000;
const toast = header.querySelector('.toast');
const menuItem = header.querySelector('[href="notifications.html"]');
let stopListening = null;
let toastTimer = null;
let unread = 0;

function showUnread(count) {
  unread = count;
  menuItem.textContent = count ? `Notifications (${count > 99 ? '99+' : count})` : 'Notifications';
}

function onNotification(notification) {
  dispatchEvent(new CustomEvent('notification', { detail: notification }));
  if (here === 'notifications.html') return; // that page shows it and marks it as read
  showUnread(unread + 1);
  const link = document.createElement('a');
  link.href = `watch.html?v=${notification.videoId}`;
  link.textContent = notification.videoTitle;
  toast.replaceChildren(`${notification.channelName}: `, link);
  toast.hidden = false;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => { toast.hidden = true; }, TOAST_MS);
}

function start() {
  menuItem.hidden = false;
  stopListening ??= listen('notifications', onNotification);
  if (here !== 'notifications.html') {
    api('GET', '/api/notifications/unread').then(({ unread: count }) => showUnread(count)).catch(() => {});
  }
}

menuItem.hidden = true;
addEventListener('signed-in', start);
addEventListener('signed-out', () => {
  stopListening?.();
  stopListening = null;
  menuItem.hidden = true;
  toast.hidden = true;
});
restoreSession().then(signedIn => signedIn && start()).catch(() => { /* the page itself reports problems */ });
