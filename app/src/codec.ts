// Text <-> ring pattern. Mirrors SignalDecoder.kt so the sender can preview
// exactly what the receiver will read.

export type Codebook = Record<string, string>;

export const DEFAULT_CODEBOOK: Codebook = {
  '..-': 'Стигнав',
  '.-.-': 'Сè е во ред',
  '..--': 'Јави ми се',
  '..|-': 'Дојди по мене',
  '----': 'ИТНО!',
};

export const MORSE: Record<string, string> = {
  A: '.-', B: '-...', C: '-.-.', D: '-..', E: '.', F: '..-.', G: '--.', H: '....',
  I: '..', J: '.---', K: '-.-', L: '.-..', M: '--', N: '-.', O: '---', P: '.--.',
  Q: '--.-', R: '.-.', S: '...', T: '-', U: '..-', V: '...-', W: '.--', X: '-..-',
  Y: '-.--', Z: '--..', '0': '-----', '1': '.----', '2': '..---', '3': '...--',
  '4': '....-', '5': '.....', '6': '-....', '7': '--...', '8': '---..', '9': '----.',
};
const FROM_MORSE = Object.fromEntries(Object.entries(MORSE).map(([k, v]) => [v, k]));

// Macedonian Cyrillic -> Latin, so Cyrillic text can be sent as Morse.
const TRANSLIT: Record<string, string> = {
  А: 'A', Б: 'B', В: 'V', Г: 'G', Д: 'D', Ѓ: 'GJ', Е: 'E', Ж: 'ZH', З: 'Z', Ѕ: 'DZ',
  И: 'I', Ј: 'J', К: 'K', Л: 'L', Љ: 'LJ', М: 'M', Н: 'N', Њ: 'NJ', О: 'O', П: 'P',
  Р: 'R', С: 'S', Т: 'T', Ќ: 'KJ', У: 'U', Ф: 'F', Х: 'H', Ц: 'C', Ч: 'CH', Џ: 'DJ', Ш: 'SH',
};

export function toLatin(text: string): string {
  return [...text.toUpperCase()].map((c) => TRANSLIT[c] ?? c).join('');
}

/** Free text -> Morse pattern, one group per letter ("SOS" -> "...|---|..."). */
export function textToPattern(text: string): string {
  return [...toLatin(text)]
    .map((c) => MORSE[c])
    .filter(Boolean)
    .join('|');
}

/** What the receiver will show for this pattern (same rules as SignalDecoder.kt). */
export function decodePattern(pattern: string, codebook: Codebook): string {
  const groups = pattern.split('|').filter(Boolean);
  if (!groups.length) return '';
  return (
    codebook[groups.join('|')] ??
    groups.map((g) => codebook[g] ?? FROM_MORSE[g] ?? '?').join(' ')
  );
}

/** "pattern = message" lines <-> codebook object (for the settings editor). */
export function codebookToText(cb: Codebook): string {
  return Object.entries(cb)
    .map(([k, v]) => `${k} = ${v}`)
    .join('\n');
}

export function textToCodebook(text: string): Codebook {
  const out: Codebook = {};
  for (const line of text.split('\n')) {
    const i = line.indexOf('=');
    if (i < 0) continue;
    const key = line.slice(0, i).replace(/[^.\-|]/g, '');
    const val = line.slice(i + 1).trim();
    if (key && val) out[key] = val;
  }
  return out;
}

export function formatDuration(ms: number): string {
  const s = Math.round(ms / 1000);
  return s < 60 ? `${s} с` : `${Math.floor(s / 60)} мин ${s % 60} с`;
}
