import { decadeKey, keysInOrder, letterKey } from './index-keys';

describe('jump keys of the lists', () => {
  it('a letter without accents, digits and signs as #', () => {
    expect(letterKey('Abba')).toBe('A');
    expect(letterKey('Ásgeir')).toBe('A');
    expect(letterKey('Ötzi')).toBe('O');
    expect(letterKey('  beatles')).toBe('B');
    expect(letterKey('30 Seconds To Mars')).toBe('#');
    expect(letterKey('( )')).toBe('#');
    expect(letterKey('')).toBe('#');
    expect(letterKey(null)).toBe('#');
  });

  it('the decade of a year, ? without one', () => {
    const german = (decade: string) => `${decade}er`;
    expect(decadeKey(1967, german)).toBe('60er');
    expect(decadeKey('1999', german)).toBe('90er');
    expect(decadeKey(2003, german)).toBe('2000er');
    expect(decadeKey(2026, german)).toBe('2020er');
    expect(decadeKey(1994, decade => `${decade}s`)).toBe('90s');
    expect(decadeKey(0, german)).toBe('?');
    expect(decadeKey(undefined, german)).toBe('?');
  });

  it('the keys in the order of the list, each once', () => {
    expect(keysInOrder(['#', 'A', 'A', 'B', '#'])).toEqual(['#', 'A', 'B']);
  });
});
