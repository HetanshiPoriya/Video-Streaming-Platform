import { api } from './api.js';
import { pager, videoCard } from './cards.js';

const $ = id => document.getElementById(id);
const address = new URLSearchParams(location.search);
const text = address.get('q')?.trim();

for (const select of $('filters').elements) {
  const chosen = address.get(select.name);
  if ([...select.options].some(option => option.value === chosen)) select.value = chosen;
}

// The filters are part of the address, so a search can be shared and the back button works.
$('filters').addEventListener('change', () => {
  const next = new URLSearchParams({ q: text ?? '' });
  for (const select of $('filters').elements) {
    if (select.selectedIndex > 0) next.set(select.name, select.value);
  }
  location.search = next;
});

if (text) {
  $('heading').textContent = `Results for “${text}”`;
  document.title = `${text} · StreamTube`;
  let page = 0;
  pager({
    button: $('more'),
    load: () => {
      const query = new URLSearchParams({ q: text, page });
      for (const select of $('filters').elements) if (select.value) query.set(select.name, select.value);
      return api('GET', `/api/search?${query}`);
    },
    show: result => {
      page++;
      $('results').append(...result.videos.map(video => videoCard(video)));
      $('similar').hidden = !result.similar;
      $('message').textContent = $('results').children.length ? '' : 'No videos found.';
    },
    hasMore: result => result.hasMore && page < 50,
    fail: error => {
      $('message').textContent = error.message;
      $('message').classList.add('error');
    },
  });
} else {
  $('message').textContent = 'Type something in the search box.';
}
