// What each page last loaded, so coming back to a page shows it at once and
// then catches up with the server, instead of "Loading…" every time. Any
// change sent to the server empties it (api.ts), so nothing stale outlives
// the change that made it stale while the app is open. Each answer is also
// kept on this device (kept.ts), and the next launch starts from those: the
// page then catches up the same way.
import { useEffect, useState } from 'react';
import { kept } from './kept';

const store = new Map<string, unknown>(Object.entries(kept.answers()));

function remember(key: string, value: unknown) {
  store.set(key, value);
  kept.setAnswer(key, value);
}

/** Forgets everything open: after any change, and when someone signs out. The kept copy goes on signing out (kept.ts). */
export function clearCache() {
  store.clear();
}

/** Remembers a value under key, e.g. under a canonical key once a default route resolves. */
export function setCache(key: string, value: unknown) {
  remember(key, value);
}

/**
 * What load answers for key: the last answer straight away if there is one,
 * then the fresh one. set replaces it, e.g. with the answer to a change.
 */
export function useCached<T>(key: string, load: () => Promise<T>, errorText: (err: unknown) => string) {
  const [state, setState] = useState<{ key: string; data: T | null; error: string }>(() => ({
    key,
    data: (store.get(key) as T | undefined) ?? null,
    error: '',
  }));

  useEffect(() => {
    let alive = true;
    setState({ key, data: (store.get(key) as T | undefined) ?? null, error: '' });
    load().then(
      (data) => {
        remember(key, data);
        if (alive) setState({ key, data, error: '' });
      },
      (err) => {
        if (alive) setState((s) => ({ ...s, error: errorText(err) }));
      },
    );
    return () => {
      alive = false;
    };
  }, [key]); // eslint-disable-line react-hooks/exhaustive-deps

  // Between a key changing and the effect above running, state is the old key's.
  const current = state.key === key ? state : { data: (store.get(key) as T | undefined) ?? null, error: '' };
  return {
    data: current.data,
    error: current.error,
    set: (data: T) => {
      remember(key, data);
      setState({ key, data, error: '' });
    },
  };
}
