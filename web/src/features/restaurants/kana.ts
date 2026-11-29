// Searching the list by kana or romaji, as the form's place search does:
// "まつや", "マツヤ", "matsuya" and "matuya" all find 松屋 (by its English
// name, "Matsuya", from Google: internal/restaurant/english.go), and "ramen"
// finds ラーメン. Text is turned
// into a loose romaji key: kana become romaji, the ways of spelling romaji
// (shi/si, tsu/tu, chi/ti, fu/hu, ō/ou/oo) become one, and long vowels,
// doubled letters, spaces and punctuation are dropped. Kanji stay as they
// are. The Android app does the same (core/model/…/Kana.kt); keep them alike.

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

/** Whether what was typed is in any of the texts, as written or as read. */
export function kanaMatch(query: string, texts: string[]): boolean {
  const q = query.trim().toLowerCase();
  if (!q) return true;
  if (texts.some((t) => t.toLowerCase().includes(q))) return true;
  const k = queryKey(q);
  return k !== '' && texts.some((t) => t !== '' && searchKey(t).includes(k));
}
