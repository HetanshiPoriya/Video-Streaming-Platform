// The header of every page: search with suggestions, and the menu.
import { api } from './api.js';

const SUGGEST_AFTER_MS = 200;
const PAGES = [['index.html', 'Home'], ['history.html', 'History'], ['studio.html', 'My videos'], ['upload.html', 'Upload']];

const header = document.querySelector('header');
header.innerHTML = `
  <a class="brand" href="index.html">StreamTube</a>
  <form action="search.html" role="search">
    <input name="q" type="search" maxlength="100" required placeholder="Search" aria-label="Search"
           list="suggestions" autocomplete="off">
    <datalist id="suggestions"></datalist>
    <button>Search</button>
  </form>
  <nav></nav>`;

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
