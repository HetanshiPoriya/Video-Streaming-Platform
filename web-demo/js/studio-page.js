import { api, restoreSession } from './api.js';
import { formatTime } from './time.js';

const $ = id => document.getElementById(id);
let nextCursor = null;

function say(text, isError = false) {
  $('message').textContent = text;
  $('message').classList.toggle('error', isError);
}

function describe(video) {
  switch (video.status) {
    case 'UPLOADING': return 'Upload not finished';
    case 'UPLOADED': return 'Waiting to be processed';
    case 'PROCESSING': return `Processing ${video.progress}%`;
    case 'FAILED': return `Failed: ${video.failureReason}`;
    default: return formatTime(video.durationSec);
  }
}

function fill(row, video) {
  const title = row.querySelector('.title');
  title.textContent = video.title;
  if (video.status === 'READY') title.href = `watch.html?v=${video.id}`;
  row.querySelector('.state').textContent = describe(video);
  row.querySelector('select').value = video.visibility;
  const image = row.querySelector('img');
  image.hidden = !video.thumbnailUrl;
  if (video.thumbnailUrl) image.src = video.thumbnailUrl;
}

function addRow(video) {
  const row = $('row').content.cloneNode(true).querySelector('li');
  fill(row, video);

  row.querySelector('select').addEventListener('change', async event => {
    try {
      Object.assign(video, await api('PATCH', `/api/videos/${video.id}`, { visibility: event.target.value }));
      say('Saved.');
    } catch (error) {
      say(error.message, true);
    }
    fill(row, video);
  });

  const remove = row.querySelector('.delete');
  remove.hidden = video.status === 'UPLOADING'; // cancelled on the upload page instead
  remove.addEventListener('click', async () => {
    if (!confirm(`Delete "${video.title}"?`)) return;
    try {
      await api('DELETE', `/api/videos/${video.id}`);
      row.remove();
      say('Deleted.');
    } catch (error) {
      say(error.message, true);
    }
  });
  $('videos').append(row);
}

async function loadPage() {
  $('more').disabled = true;
  try {
    const page = await api('GET', `/api/studio/videos${nextCursor ? `?cursor=${encodeURIComponent(nextCursor)}` : ''}`);
    page.videos.forEach(addRow);
    nextCursor = page.nextCursor;
    $('more').hidden = !nextCursor;
    say($('videos').children.length ? '' : 'You have not uploaded any videos yet.');
  } catch (error) {
    say(error.message, true);
  } finally {
    $('more').disabled = false;
  }
}

$('more').addEventListener('click', loadPage);

restoreSession()
  .then(signedIn => {
    if (signedIn) return loadPage();
    say('Please log in on the Upload page first.');
  })
  .catch(error => say(error.message, true));
