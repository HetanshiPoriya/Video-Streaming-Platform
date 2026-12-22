// Shows videos as cards, the same way on every page.
import { formatTime } from './time.js';

const AGES = [['year', 31_536_000], ['month', 2_592_000], ['week', 604_800], ['day', 86_400], ['hour', 3600], ['minute', 60]];
const ago = new Intl.RelativeTimeFormat('en', { numeric: 'auto' });
const compact = new Intl.NumberFormat('en', { notation: 'compact' });

export function age(date) {
  const seconds = (Date.now() - new Date(date)) / 1000;
  const [unit, length] = AGES.find(([, size]) => seconds >= size) ?? ['minute', 60];
  return ago.format(-Math.floor(seconds / length), unit);
}

function element(tag, className, text = '') {
  const result = document.createElement(tag);
  result.className = className;
  result.textContent = text;
  return result;
}

/**
 * @param watchedSec where the viewer stopped, for a line below the picture
 * @param playlistId opens the video as part of this playlist
 */
export function videoCard(video, { watchedSec = 0, playlistId = null } = {}) {
  const card = element('li', 'card');
  const link = element('a', '');
  link.href = `watch.html?v=${video.id}${playlistId ? `&list=${playlistId}` : ''}`;

  const picture = element('span', 'picture');
  const image = element('img', '');
  image.alt = '';
  image.loading = 'lazy';
  image.addEventListener('error', () => image.remove()); // the dark background stays
  image.src = video.thumbnailUrl;
  picture.append(image, element('span', 'length', formatTime(video.durationSec)));
  if (watchedSec > 0) {
    const watched = element('span', 'watched');
    watched.style.width = `${Math.min(100, watchedSec / video.durationSec * 100)}%`;
    picture.append(watched);
  }
  link.append(picture, element('strong', 'title', video.title));

  const facts = [`${compact.format(video.viewCount)} ${video.viewCount === 1 ? 'view' : 'views'}`];
  if (video.publishedAt) facts.push(age(video.publishedAt));
  card.append(link, element('span', 'hint', video.channelName), element('span', 'hint', facts.join(' · ')));
  return card;
}

/** Fills a list page by page. `load` gets the last answer, or null at first, and returns the next one. */
export function pager({ button, load, show, hasMore, fail }) {
  let last = null;
  const next = async () => {
    button.disabled = true;
    try {
      last = await load(last);
      show(last);
      button.hidden = !hasMore(last);
    } catch (error) {
      fail(error);
    } finally {
      button.disabled = false;
    }
  };
  button.addEventListener('click', next);
  return next();
}
