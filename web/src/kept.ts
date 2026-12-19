// What the app showed last time, kept on this device until signing out: who
// was signed in, and the last answer each page loaded (cache.ts), the
// space's names among them. Opening the app again starts on them at once
// while it asks the server, instead of waiting for the round trip. Not kept
// for demos, which are deleted within a day.
import type { Me } from './api';

const meKey = 'samfran:me';
const answersKey = 'samfran:answers';
/** Pages' answers kept at most, the latest seen. */
const keptAnswers = 40;

function read<T>(key: string): T | null {
  try {
    return JSON.parse(localStorage.getItem(key) ?? 'null') as T | null;
  } catch {
    return null; // storage blocked, or not ours to read
  }
}

export const kept = {
  /** Who was signed in when the app last ran here. */
  me: () => read<Me>(meKey),
  /** Remembers who is signed in; null (or a demo) forgets them and what they saw. */
  setMe(me: Me | null) {
    try {
      if (me && !me.demo) {
        localStorage.setItem(meKey, JSON.stringify(me));
      } else {
        localStorage.removeItem(meKey);
        localStorage.removeItem(answersKey);
      }
    } catch {
      // storage blocked: every launch waits for the server, as before
    }
  },
  /** Every kept answer, by the page's key; none unless someone is kept as signed in. */
  answers(): Record<string, unknown> {
    if (!kept.me()) return {};
    return read<Record<string, unknown>>(answersKey) ?? {};
  },
  setAnswer(key: string, data: unknown) {
    try {
      // Only while someone is signed in: an answer arriving after signing out
      // (a request already on its way) mustn't be kept for the next person.
      if (!kept.me()) return;
      const answers = kept.answers();
      delete answers[key]; // to the end, as the latest seen
      answers[key] = data;
      const keys = Object.keys(answers);
      for (const old of keys.slice(0, -keptAnswers)) delete answers[old];
      localStorage.setItem(answersKey, JSON.stringify(answers));
    } catch {
      // storage full or blocked: the next launch just waits for the network
    }
  },
};
