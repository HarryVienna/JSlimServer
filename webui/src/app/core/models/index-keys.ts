/** The jump keys of the long lists (letters, decades) — the store makes them, the jump bar shows them */

/**
 * The jump key of a text: its first letter without accents (Á → A, Ö → O), anything else (digits, signs) '#'
 */
export function letterKey(text: string | undefined | null): string {
  const first = (text ?? '').trim().charAt(0).normalize('NFD').replace(/[̀-ͯ]/g, '').toUpperCase();
  return /^[A-Z]$/.test(first) ? first : '#';
}

/** The jump key of a year: its decade as the language names it ("70er", "70s"); without a year '?' */
export function decadeKey(year: number | string | undefined | null, name: (decade: string) => string): string {
  const y = Number(year);
  if (!y || y < 1000) return '?';
  const decade = Math.floor(y / 10) * 10;
  return name(decade < 2000 ? String(decade).slice(2) : String(decade));
}

/** the keys of a list in the order of its items, each once */
export function keysInOrder(keys: string[]): string[] {
  return Array.from(new Set(keys));
}
