import { ScrollMemory } from './scroll-memory.service';

describe('ScrollMemory', () => {
  it('the key of a view from its parameters: sorted, without empty ones', () => {
    expect(ScrollMemory.key('albums', { type: null, sort: 'yearalbum', genre: '12' })).toBe('albums?genre=12&sort=yearalbum');
    expect(ScrollMemory.key('albums', { sort: null })).toBe('albums?');
  });

  it('keeps a position, forgets the top', () => {
    const memory = new ScrollMemory();
    memory.save('albums?', 4000);
    expect(memory.get('albums?')).toBe(4000);
    memory.save('albums?', 0);
    expect(memory.get('albums?')).toBe(0);
    expect(memory.get('artists?')).toBe(0);
  });
});
