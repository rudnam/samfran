// The Places list's search. What's typed, in kanji, kana or romaji, is looked
// for in each place's texts: its name and area, each also in English (from
// Google, internal/restaurant/english.go), its kind and notes. "まつや",
// "マツヤ", "matsuya" and "matuya" all find 松屋, "hamamatsu" finds 浜松市,
// "ramen" ラーメン, and "starbucks" スターバックス (by "Starbucks").
//
// Text is turned into a loose romaji key: kana become romaji, the ways of
// spelling romaji (shi/si, tsu/tu, chi/ti, fu/hu, ō/ou/oo) become one, and
// long vowels, doubled letters, spaces and punctuation are dropped. Kanji are
// read by each one's readings (kanji/kanji-readings.txt, from KANJIDIC2: on,
// kun and name readings), so 松屋 is まつ or しょう, then や or おく; any way of
// reading it matches. The Android app does the same (core/model/…/Kana.kt);
// keep them alike.

import readingsUrl from './kanji/kanji-readings.txt?url';

const rows: Record<string, string> = {
  あ: 'a', い: 'i', う: 'u', え: 'e', お: 'o',
  か: 'ka', き: 'ki', く: 'ku', け: 'ke', こ: 'ko',
  が: 'ga', ぎ: 'gi', ぐ: 'gu', げ: 'ge', ご: 'go',
  さ: 'sa', し: 'si', す: 'su', せ: 'se', そ: 'so',
  ざ: 'za', じ: 'zi', ず: 'zu', ぜ: 'ze', ぞ: 'zo',
  た: 'ta', ち: 'ti', つ: 'tu', て: 'te', と: 'to',
  だ: 'da', ぢ: 'zi', づ: 'zu', で: 'de', ど: 'do',
  な: 'na', に: 'ni', ぬ: 'nu', ね: 'ne', の: 'no',
  は: 'ha', ひ: 'hi', ふ: 'hu', へ: 'he', ほ: 'ho',
  ば: 'ba', び: 'bi', ぶ: 'bu', べ: 'be', ぼ: 'bo',
  ぱ: 'pa', ぴ: 'pi', ぷ: 'pu', ぺ: 'pe', ぽ: 'po',
  ま: 'ma', み: 'mi', む: 'mu', め: 'me', も: 'mo',
  や: 'ya', ゆ: 'yu', よ: 'yo',
  ら: 'ra', り: 'ri', る: 'ru', れ: 're', ろ: 'ro',
  わ: 'wa', ゐ: 'i', ゑ: 'e', を: 'o', ん: 'n', ゔ: 'bu',
  ゎ: 'wa', ゕ: 'ka', ゖ: 'ke',
};
/** Small kana that change the one before: きゃ kya, ふぁ fa, てぃ ti. */
const smallVowels: Record<string, string> = { ぁ: 'a', ぃ: 'i', ぅ: 'u', ぇ: 'e', ぉ: 'o' };
const smallY: Record<string, string> = { ゃ: 'a', ゅ: 'u', ょ: 'o' };

function romanize(s: string): string {
  const out: string[] = [];
  for (const ch of s) {
    const prev = out.length ? out[out.length - 1] : '';
    const v = smallY[ch] ?? smallVowels[ch];
    if (v !== undefined) {
      const y = ch in smallY;
      if (prev.length > 1 && prev.endsWith('i') && (y || /^(s|t|z)i$/.test(prev))) out[out.length - 1] = prev.slice(0, -1) + 'y' + v;
      else if (!y && prev === 'u') out[out.length - 1] = 'w' + v;
      else if (!y && prev.length > 1) out[out.length - 1] = prev.slice(0, -1) + v;
      else out.push(y ? 'y' + v : v);
      continue;
    }
    // っ and ー only lengthen; doubled letters are dropped below anyway.
    if (ch === 'っ' || ch === 'ー') continue;
    out.push(rows[ch] ?? ch);
  }
  return out.join('');
}

/** The loose key: equal for the ways of writing the same sounds. */
export function searchKey(text: string): string {
  let s = text
    .normalize('NFKC')
    .toLowerCase()
    .normalize('NFD')
    .replace(/[̀-ͯ]/g, '') // ō → o
    .normalize('NFC')
    // katakana → hiragana
    .replace(/[ァ-ヶ]/g, (c) => String.fromCharCode(c.charCodeAt(0) - 0x60));
  s = romanize(s).replace(/[\s\p{P}\p{S}]/gu, '');
  s = s
    .replace(/tch/g, 'tty')
    .replace(/sh/g, 'sy')
    .replace(/ch/g, 'ty')
    .replace(/ts/g, 't')
    .replace(/dz/g, 'z')
    .replace(/j/g, 'zy')
    .replace(/oh(?![aeiouy])/g, 'o') // ohsho: おうしょう
    .replace(/(sy|ty|zy)i/g, (m) => m[0] + 'i')
    .replace(/m(?=[bpm])/g, 'n')
    .replace(/f/g, 'h')
    .replace(/v/g, 'b')
    .replace(/l/g, 'r')
    .replace(/c/g, 'k')
    .replace(/wo/g, 'o')
    .replace(/([a-z])\1+/g, '$1')
    .replace(/ou/g, 'o')
    .replace(/ei/g, 'e')
    .replace(/([a-z])\1+/g, '$1');
  return s;
}

/** The key of what's being typed: a half-typed "sush" still finds すし. */
function queryKey(query: string): string {
  return searchKey(query).replace(/(sy|ty|zy)$/, (m) => m[0]);
}

/** Each kanji's readings, as keys; null until loaded (loadKanji). */
let kanji: Map<string, string[]> | null = null;
/** Words read as a whole (餃子 ぎょうざ), with their readings in kana. */
let words: [string, string[]][] = [];
let loading: Promise<void> | null = null;

/** Loads the kanji's readings, once; the search reads kanji from then on. */
export function loadKanji(): Promise<void> {
  loading ??= fetch(readingsUrl)
    .then((r) => (r.ok ? r.text() : Promise.reject(new Error(r.statusText))))
    .then((text) => {
      setKanji(text);
    })
    .catch(() => {
      loading = null; // try again next time
    });
  return loading;
}

/** Reads kanji-readings.txt: a kanji and its readings on each line, or a word and its. */
export function setKanji(text: string) {
  const m = new Map<string, string[]>();
  const w: [string, string[]][] = [];
  for (const line of text.split('\n')) {
    if (line === '' || line.startsWith('#')) continue;
    const [k, ...rs] = line.split(' ');
    if ([...k].length > 1) w.push([k, rs]);
    else m.set(k, [...new Set(rs.map(searchKey).filter((r) => r !== ''))]);
  }
  kanji = m;
  words = w;
  cache.clear();
}

/** The text, and the text with each word in it read as a whole: 石松餃子, 石松ぎょうざ. */
function asWritten(text: string): string[] {
  const out = [text];
  for (const [w, rs] of words) {
    if (!text.includes(w)) continue;
    for (const t of [...out]) for (const r of rs) out.push(t.split(w).join(r));
  }
  return out;
}

const han = /\p{Script=Han}/u;

const cache = new Map<string, string[][]>();

/** The text as a row of parts, each a list of ways to read it: a kanji's readings, or the text between kanji. */
function parts(text: string, readings: Map<string, string[]>): string[][] {
  let got = cache.get(text);
  if (!got) {
    if (cache.size > 5000) cache.clear();
    got = split(text, readings);
    cache.set(text, got);
  }
  return got;
}

function split(text: string, readings: Map<string, string[]>): string[][] {
  const out: string[][] = [];
  let plain = '';
  const flush = () => {
    const k = searchKey(plain);
    if (k !== '') out.push([k]);
    plain = '';
  };
  let last: string[] | undefined;
  for (const ch of text.normalize('NFKC')) {
    const r = ch === '々' ? last : han.test(ch) ? readings.get(ch) : undefined;
    if (r && r.length) {
      flush();
      out.push(r);
      last = r;
    } else {
      plain += ch;
      last = undefined;
    }
  }
  flush();
  return out;
}

/** Whether q is in some way of reading the parts, one after another. */
function readAs(q: string, ps: string[][]): boolean {
  let at = new Set<number>(); // how much of q the parts so far end with
  for (const ways of ps) {
    const next = new Set<number>();
    for (const w of ways) {
      for (const p of at) {
        // A letter both sides of the join is one letter in q (doubles are dropped).
        for (const b of q[p - 1] === w[0] ? [w, w.slice(1)] : [w]) {
          const rest = q.slice(p);
          if (b.startsWith(rest)) return true;
          if (rest.startsWith(b)) next.add(p + b.length);
        }
      }
      for (let j = 0; j < w.length; j++) {
        const b = w.slice(j);
        if (b.startsWith(q)) return true;
        if (q.startsWith(b)) next.add(b.length);
      }
    }
    at = next;
  }
  return false;
}

/** Whether what was typed is in any of the texts, as written or as read. */
export function kanaMatch(query: string, texts: string[]): boolean {
  const q = query.trim().toLowerCase();
  if (!q) return true;
  if (texts.some((t) => t.toLowerCase().includes(q))) return true;
  const k = queryKey(q);
  if (k === '') return false;
  if (texts.some((t) => t !== '' && searchKey(t).includes(k))) return true;
  const readings = kanji;
  // From three letters: "ka" could be read in nearly any kanji.
  return readings !== null && k.length >= 3 && texts.some((t) => han.test(t) && asWritten(t).some((v) => readAs(k, parts(v, readings))));
}
