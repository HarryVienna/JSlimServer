import { TestBed } from '@angular/core/testing';
import { I18nService } from './i18n.service';

describe('I18nService', () => {
  afterEach(() => vi.unstubAllGlobals());

  it('a catalogue that could not be loaded is loaded again at the next switch, not kept empty', async () => {
    const fetch = vi.fn()
      .mockRejectedValueOnce(new Error('offline'))
      .mockResolvedValueOnce({ json: () => Promise.resolve({ albums: { title: 'Albums' } }) });
    vi.stubGlobal('fetch', fetch);
    const i18n = TestBed.inject(I18nService);

    await i18n.use('en');
    expect(i18n.t('albums.title')).toBe('albums.title');

    await i18n.use('en');
    expect(fetch).toHaveBeenCalledTimes(2);
    expect(i18n.t('albums.title')).toBe('Albums');
  });
});
