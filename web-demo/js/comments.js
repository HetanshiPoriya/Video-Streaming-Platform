// The comments of the watch page, with one level of replies.
import { accessToken, api } from './api.js';

const $ = id => document.getElementById(id);
const list = $('comment-list');
let video;
let total = 0;
let nextCursor = null;
let request = 0;

function say(text, isError = false) {
  $('comments-message').textContent = text;
  $('comments-message').classList.toggle('error', isError);
}

async function attempt(action) {
  try {
    await action();
    say('');
  } catch (error) {
    say(error.message, true);
  }
}

function changeTotal(change) {
  total += change;
  $('comment-count').textContent = `${total.toLocaleString()} ${total === 1 ? 'comment' : 'comments'}`;
}

const pageOf = (path, cursor) => api('GET', cursor
  ? `${path}${path.includes('?') ? '&' : '?'}cursor=${encodeURIComponent(cursor)}` : path);

const send = (body, parentId = null) => api('POST', `/api/videos/${video.id}/comments`, { body, parentId });

/** Opens a small form below a comment. It stays open, with its text, when saving fails. */
function openForm(place, label, text, save) {
  const form = $('comment-form').content.cloneNode(true).querySelector('form');
  const field = form.querySelector('textarea');
  field.setAttribute('aria-label', label);
  field.value = text;
  form.querySelector('.cancel').addEventListener('click', () => form.remove());
  form.addEventListener('submit', event => {
    event.preventDefault();
    submit(form, async () => {
      await save(field.value);
      form.remove();
    });
  });
  place.replaceChildren(form);
  field.focus();
}

async function submit(form, action) {
  const button = form.querySelector('button');
  button.disabled = true;
  await attempt(action);
  button.disabled = false;
}

/** @param parent the item this one replies to, or null */
function createItem(comment, parent = null) {
  const item = $('comment').content.cloneNode(true).querySelector('li');
  const part = name => item.querySelector(`:scope > .${name}, :scope > p > .${name}`);
  const replies = part('replies');
  const self = { element: item, addReply, changeReplies };
  let replyCursor = null;
  let loaded = comment.replyCount === 0;

  function show() {
    part('author').textContent = comment.deleted ? '' : `${comment.authorName} (${comment.authorHandle})`;
    part('when').textContent = new Date(comment.createdAt).toLocaleString() + (comment.editedAt ? ' (edited)' : '');
    part('body').textContent = comment.deleted ? 'This comment was deleted.' : comment.body;
    part('body').classList.toggle('hint', comment.deleted);
    part('like').textContent = `${comment.likedByMe ? 'Liked' : 'Like'} (${comment.likeCount.toLocaleString()})`;
    part('like').setAttribute('aria-pressed', comment.likedByMe);
    const signedIn = Boolean(accessToken());
    part('like').disabled = !signedIn;
    part('like').hidden = comment.deleted;
    part('reply').hidden = !signedIn || comment.deleted || parent !== null;
    part('edit').hidden = !comment.mine;
    part('delete').hidden = !comment.mine && !(video.mine && !comment.deleted);
    showRepliesButton();
  }

  function showRepliesButton() {
    const button = part('show-replies');
    button.hidden = comment.replyCount === 0 || (loaded && !replyCursor);
    button.textContent = loaded ? 'Show more replies' : `Show replies (${comment.replyCount})`;
  }

  async function loadReplies() {
    const page = await pageOf(`/api/comments/${comment.id}/replies`, replyCursor);
    // A reply written here a moment ago is already in the list.
    page.comments.filter(reply => !replies.querySelector(`[data-id="${reply.id}"]`))
      .forEach(reply => replies.append(createItem(reply, self).element));
    replyCursor = page.nextCursor;
    loaded = true;
    replies.hidden = false;
    showRepliesButton();
  }

  function addReply(reply) {
    replies.append(createItem(reply, self).element);
    replies.hidden = false;
    changeReplies(1);
  }

  function changeReplies(change) {
    comment.replyCount += change;
    if (comment.deleted && comment.replyCount === 0) item.remove();
    showRepliesButton();
  }

  part('like').addEventListener('click', () => attempt(async () => {
    const { liked, likeCount } = await api(comment.likedByMe ? 'DELETE' : 'PUT', `/api/comments/${comment.id}/like`);
    Object.assign(comment, { likedByMe: liked, likeCount });
    show();
  }));
  part('reply').addEventListener('click', () => openForm(part('editor'), 'Your reply', '', async text => {
    const reply = await send(text, comment.id);
    if (!loaded && comment.replyCount > 0) await loadReplies(); // includes the new one
    if (replies.querySelector(`[data-id="${reply.id}"]`)) changeReplies(1);
    else addReply(reply);
    changeTotal(1);
  }));
  part('edit').addEventListener('click', () => openForm(part('editor'), 'Edit comment', comment.body, async text => {
    const { body, editedAt } = await api('PATCH', `/api/comments/${comment.id}`, { body: text });
    Object.assign(comment, { body, editedAt });
    show();
  }));
  part('delete').addEventListener('click', () => {
    if (!confirm('Delete this comment?')) return;
    attempt(async () => {
      await api('DELETE', `/api/comments/${comment.id}`);
      changeTotal(-1);
      part('editor').replaceChildren();
      Object.assign(comment, { deleted: true, mine: false, body: null, editedAt: null });
      if (parent || comment.replyCount === 0) item.remove();
      else show();
      parent?.changeReplies(-1);
    });
  });
  part('show-replies').addEventListener('click', () => attempt(loadReplies));

  item.dataset.id = comment.id;
  show();
  return self;
}

async function loadPage() {
  const current = ++request;
  const page = await pageOf(`/api/videos/${video.id}/comments?sort=${$('sort').value}`, nextCursor);
  if (current !== request) return; // the order was changed while this page was loading
  page.comments.filter(comment => !list.querySelector(`[data-id="${comment.id}"]`))
    .forEach(comment => list.append(createItem(comment).element));
  nextCursor = page.nextCursor;
  $('more-comments').hidden = !nextCursor;
}

export function showComments(shownVideo) {
  video = shownVideo;
  changeTotal(video.commentCount);
  $('comments').hidden = false;
  $('new-comment').hidden = !accessToken();
  $('comments-login').hidden = Boolean(accessToken());

  $('new-comment').addEventListener('submit', event => {
    event.preventDefault();
    const field = event.target.querySelector('textarea');
    submit(event.target, async () => {
      list.prepend(createItem(await send(field.value)).element);
      field.value = '';
      changeTotal(1);
    });
  });
  $('sort').addEventListener('change', () => {
    nextCursor = null;
    list.replaceChildren();
    $('more-comments').hidden = true;
    attempt(loadPage);
  });
  $('more-comments').addEventListener('click', () => attempt(loadPage));
  attempt(loadPage);
}
