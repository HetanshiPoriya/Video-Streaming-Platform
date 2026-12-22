// Views, likes and the subscription of the watch page.
import { accessToken, api } from './api.js';

const $ = id => document.getElementById(id);
const count = (n, one, many) => `${n.toLocaleString()} ${n === 1 ? one : many}`;

function say(text, isError = false) {
  $('message').textContent = text;
  $('message').classList.toggle('error', isError);
}

/** Runs an action for signed-in viewers, with its button disabled until the server has answered. */
function onClick(button, action) {
  button.addEventListener('click', async () => {
    if (!accessToken()) {
      say('Please log in on the Upload page first.');
      return;
    }
    button.disabled = true;
    try {
      await action();
      say('');
    } catch (error) {
      say(error.message, true);
    } finally {
      button.disabled = false;
    }
  });
}

export function showEngagement(video) {
  const { channel } = video;
  $('channel').textContent = `${channel.name} (${channel.handle})`;
  $('views').textContent = count(video.viewCount, 'view', 'views');

  const showReaction = ({ reaction, likeCount, dislikeCount }) => {
    video.myReaction = reaction;
    $('like').querySelector('span').textContent = likeCount.toLocaleString();
    $('dislike').querySelector('span').textContent = dislikeCount.toLocaleString();
    $('like').setAttribute('aria-pressed', reaction === 'LIKE');
    $('dislike').setAttribute('aria-pressed', reaction === 'DISLIKE');
  };
  showReaction({ ...video, reaction: video.myReaction });
  for (const [id, reaction] of [['like', 'LIKE'], ['dislike', 'DISLIKE']]) {
    $(id).disabled = video.status !== 'READY';
    onClick($(id), async () => showReaction(await api('PUT', `/api/videos/${video.id}/reaction`,
      { reaction: video.myReaction === reaction ? 'NONE' : reaction })));
  }

  const showSubscription = ({ subscribed, subscriberCount }) => {
    channel.subscribed = subscribed;
    $('subscribers').textContent = count(subscriberCount, 'subscriber', 'subscribers');
    $('subscribe').textContent = subscribed ? 'Unsubscribe' : 'Subscribe';
    $('subscribe').classList.toggle('quiet', subscribed);
  };
  showSubscription(channel);
  $('subscribe').hidden = video.mine;
  onClick($('subscribe'), async () => showSubscription(
    await api(channel.subscribed ? 'DELETE' : 'POST', `/api/channels/${channel.handle}/subscribe`)));
}
