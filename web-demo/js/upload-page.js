import { api, login, logout, register, restoreSession } from './api.js';
import { listen } from './live.js';
import { Uploader } from './uploader.js';

const SAVED_KEY = 'streamtube.upload';
const POLL_MS = 10_000;
const $ = id => document.getElementById(id);

let uploader = null;
let session = null;
let running = false;
let stopWatching = () => {};

// The browser cannot keep a chosen file across a page reload, so an unfinished upload is
// remembered here and continues when the same file is chosen again.
const saved = {
  get: () => JSON.parse(localStorage.getItem(SAVED_KEY) ?? 'null'),
  set: value => localStorage.setItem(SAVED_KEY, JSON.stringify(value)),
  clear: () => localStorage.removeItem(SAVED_KEY),
};
const fingerprint = file => `${file.name}:${file.size}:${file.lastModified}`;

function say(text, isError = false) {
  $('message').textContent = text;
  $('message').classList.toggle('error', isError);
}

function show(signedIn) {
  $('account').hidden = signedIn;
  $('upload').hidden = !signedIn;
  $('logout').hidden = !signedIn;
  if (signedIn) showForm();
}

function showForm() {
  $('upload-form').hidden = false;
  $('progress').hidden = true;
  const unfinished = saved.get();
  $('resume-hint').hidden = !unfinished;
  if (unfinished) {
    $('resume-hint').textContent =
      `Your upload of "${unfinished.fileName}" is unfinished. Choose the same file to continue it.`;
  }
  updateStartButton();
}

function resumable(file) {
  const unfinished = saved.get();
  return file && unfinished?.fingerprint === fingerprint(file) ? unfinished : null;
}

function updateStartButton() {
  const resume = resumable($('file').files[0]);
  $('start').textContent = resume ? 'Continue upload' : 'Upload';
  $('details').hidden = Boolean(resume);
}

const megabytes = bytes => (bytes / 1024 / 1024).toFixed(1);

function showProgress({ sent, total }) {
  $('bar').value = sent / total;
  $('numbers').textContent =
    `${Math.floor(sent / total * 100)}% (${megabytes(sent)} of ${megabytes(total)} MB)`;
}

async function begin(file, form) {
  const text = name => form.get(name)?.trim() || null;
  const created = await api('POST', '/api/videos/uploads', {
    fileName: file.name,
    sizeBytes: file.size,
    contentType: file.type || 'video/x-matroska', // some systems do not know .mkv
    title: text('title'),
    description: text('description'),
    category: text('category'),
    tags: (text('tags') ?? '').split(',').map(tag => tag.trim()).filter(Boolean),
    visibility: form.get('visibility'),
  });
  const { videoId, partSize, totalParts } = created;
  const started = { videoId, partSize, totalParts, fileName: file.name, fingerprint: fingerprint(file) };
  saved.set(started);
  return started;
}

function showProcessing({ videoId, title, status, progress, failureReason }) {
  $('processing').hidden = false;
  $('processing-title').textContent = title;
  $('processing-bar').value = progress;
  $('processing-text').textContent = {
    UPLOADED: 'Waiting to be processed…',
    PROCESSING: `Processing ${progress}%`,
    READY: 'Your video is ready.',
    FAILED: `Processing failed: ${failureReason}`,
  }[status] ?? status;
  $('retry').hidden = status !== 'FAILED';
  $('watch-link').hidden = status !== 'READY';
  $('watch-link').href = `watch.html?v=${videoId}`;
}

/** Updates arrive live. Asking now and then as well covers a dropped connection. */
function watchProcessing(videoId) {
  stopWatching();
  let timer = null;
  let stopListening = () => {};
  const stop = () => {
    clearInterval(timer);
    stopListening();
  };
  const update = status => {
    if (status.videoId !== videoId) return;
    showProcessing(status);
    if (status.status === 'READY' || status.status === 'FAILED') stop();
  };
  const poll = () => api('GET', `/api/videos/${videoId}/processing`).then(update).catch(() => {});
  $('retry').onclick = async () => {
    try {
      const status = await api('POST', `/api/videos/${videoId}/processing/retry`);
      watchProcessing(videoId);
      update(status);
    } catch (error) {
      say(error.message, true);
    }
  };
  stopWatching = stop;
  timer = setInterval(poll, POLL_MS);
  stopListening = listen('video-status', update);
  poll();
}

async function run() {
  running = true;
  $('pause').textContent = 'Pause';
  say('Uploading…');
  try {
    if (await uploader.run()) {
      saved.clear();
      $('upload-form').reset();
      showForm();
      say('Upload complete.');
      watchProcessing(session.videoId);
    } else {
      $('pause').textContent = 'Continue';
      say('Paused.');
    }
  } catch (error) {
    if (['INVALID_STATE', 'VIDEO_NOT_FOUND', 'NOT_A_VIDEO', 'UPLOAD_NOT_FOUND'].includes(error.code)) {
      saved.clear(); // this upload can never be finished
      showForm();
    } else {
      $('pause').textContent = 'Continue';
    }
    say(error.message, true);
  } finally {
    running = false;
  }
}

$('upload-form').addEventListener('submit', async event => {
  event.preventDefault();
  const file = $('file').files[0];
  $('start').disabled = true;
  try {
    session = resumable(file) ?? await begin(file, new FormData(event.target));
    uploader = new Uploader(file, session, showProgress);
    $('upload-form').hidden = true;
    $('resume-hint').hidden = true;
    $('progress').hidden = false;
    run();
  } catch (error) {
    say(error.message, true);
  } finally {
    $('start').disabled = false;
  }
});

$('file').addEventListener('change', updateStartButton);
$('pause').addEventListener('click', () => (running ? uploader.pause() : run()));

$('cancel').addEventListener('click', async () => {
  uploader.pause();
  try {
    await api('DELETE', `/api/videos/${session.videoId}/uploads`);
    saved.clear();
    $('upload-form').reset();
    showForm();
    say('Upload cancelled.');
  } catch (error) {
    say(error.message, true);
  }
});

function handleAccount(formId, action) {
  $(formId).addEventListener('submit', async event => {
    event.preventDefault();
    try {
      await action(Object.fromEntries(new FormData(event.target)));
      event.target.reset();
      say('');
      show(true);
    } catch (error) {
      say(error.message, true);
    }
  });
}
handleAccount('login-form', login);
handleAccount('register-form', register);

$('logout').addEventListener('click', async () => {
  uploader?.pause();
  stopWatching();
  $('processing').hidden = true;
  show(false);
  say('');
  await logout().catch(() => { /* the local session is gone either way */ });
});

window.addEventListener('beforeunload', event => {
  if (running) event.preventDefault();
});

restoreSession()
  .then(show)
  .catch(error => {
    show(false);
    say(error.message, true);
  });
