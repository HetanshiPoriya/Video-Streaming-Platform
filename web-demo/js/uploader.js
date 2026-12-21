// Uploads a file in parts, several at a time, straight to storage.

import { api, ApiError } from './api.js';

const PARALLEL = 4;
const URLS_PER_REQUEST = 20;
const ATTEMPTS = 5;

const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));

export class Uploader {
  #file;
  #session;
  #onProgress;
  #etags = new Map();     // finished parts: number -> ETag
  #inFlight = new Map();  // running parts: number -> bytes sent
  #urls = new Map();
  #requests = new Set();
  #queue = [];
  #stopped = false;

  /** @param session {videoId, partSize, totalParts} */
  constructor(file, session, onProgress) {
    this.#file = file;
    this.#session = session;
    this.#onProgress = onProgress;
  }

  /** Uploads every part that storage does not have yet. Resolves to false when paused. */
  async run() {
    this.#stopped = false;
    this.#urls.clear();
    const { videoId, totalParts } = this.#session;
    const status = await api('GET', `/api/videos/${videoId}/uploads/status`);
    this.#etags = new Map(status.uploadedParts
      .filter(part => part.sizeBytes === this.#blob(part.partNumber).size)
      .map(part => [part.partNumber, part.etag]));
    this.#queue = Array.from({ length: totalParts }, (_, i) => i + 1).filter(n => !this.#etags.has(n));
    this.#report();

    try {
      await Promise.all(Array.from({ length: PARALLEL }, () => this.#work()));
    } catch (error) {
      this.pause(); // one part failed for good, so stop the others too
      throw error;
    }
    if (this.#stopped) return false;

    await api('POST', `/api/videos/${videoId}/uploads/complete`, {
      parts: [...this.#etags].map(([partNumber, etag]) => ({ partNumber, etag })),
    });
    return true;
  }

  pause() {
    this.#stopped = true;
    this.#requests.forEach(request => request.abort());
  }

  async #work() {
    while (!this.#stopped && this.#queue.length) {
      const number = this.#queue.shift();
      const etag = await this.#uploadWithRetries(number);
      if (etag) this.#etags.set(number, etag);
      this.#inFlight.delete(number);
      this.#report();
    }
  }

  async #uploadWithRetries(number) {
    for (let attempt = 1; !this.#stopped; attempt++) {
      try {
        return await this.#put(number, await this.#url(number));
      } catch (error) {
        if (this.#stopped) return null;
        const permanent = error instanceof ApiError && error.status < 500;
        if (permanent || attempt === ATTEMPTS) throw error;
        this.#urls.delete(number); // the URL may have expired
        await sleep(500 * 2 ** attempt);
      }
    }
    return null;
  }

  /** Asks for URLs in batches, and only shortly before use because they expire. */
  async #url(number) {
    if (!this.#urls.has(number)) {
      const partNumbers = [number, ...this.#queue.filter(n => !this.#urls.has(n)).slice(0, URLS_PER_REQUEST - 1)];
      const batch = api('POST', `/api/videos/${this.#session.videoId}/uploads/parts/urls`, { partNumbers })
        .then(urls => new Map(urls.map(({ partNumber, url }) => [partNumber, url])));
      batch.catch(() => partNumbers.forEach(n => this.#urls.delete(n)));
      partNumbers.forEach(n => this.#urls.set(n, batch));
    }
    return (await this.#urls.get(number)).get(number);
  }

  /** XMLHttpRequest, because fetch cannot report upload progress. */
  #put(number, url) {
    return new Promise((resolve, reject) => {
      if (this.#stopped) return reject(new Error('Paused'));
      const request = new XMLHttpRequest();
      this.#requests.add(request);
      request.open('PUT', url);
      request.upload.onprogress = event => {
        this.#inFlight.set(number, event.loaded);
        this.#report();
      };
      request.onload = () => {
        const etag = request.getResponseHeader('ETag');
        if (request.status === 200 && etag) resolve(etag);
        else reject(new Error(`Storage refused part ${number} (${request.status})`));
      };
      request.onerror = () => reject(new Error('The connection to storage was lost'));
      request.onabort = () => reject(new Error('Paused'));
      request.onloadend = () => {
        this.#requests.delete(request);
        this.#inFlight.delete(number);
      };
      request.send(this.#blob(number));
    });
  }

  #blob(number) {
    const { partSize } = this.#session;
    return this.#file.slice((number - 1) * partSize, number * partSize);
  }

  #report() {
    let sent = 0;
    for (const number of this.#etags.keys()) sent += this.#blob(number).size;
    for (const bytes of this.#inFlight.values()) sent += bytes;
    this.#onProgress({ sent: Math.min(sent, this.#file.size), total: this.#file.size });
  }
}
