import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { I18nService } from '../i18n/i18n.service';
import { DayLabelPipe, FileSizePipe } from './format.pipes';

@Component({ imports: [DayLabelPipe, FileSizePipe], template: '{{ 3 | dayLabel }} {{ 1048576 | fileSize }}' })
class Page {}

/** the pipes with texts of the language: a change of the language shows at once, as with the texts themselves */
describe('the format pipes', () => {
  afterEach(() => vi.unstubAllGlobals());

  it('the day and the size follow a change of the language', async () => {
    const catalogs: Record<string, unknown> = {
      'i18n/de.json': { common: { 'day-3': 'Mi', locale: 'de-DE' } },
      'i18n/en.json': { common: { 'day-3': 'We', locale: 'en-US' } }
    };
    vi.stubGlobal('fetch', (url: string) => Promise.resolve({ json: () => Promise.resolve(catalogs[url]) }));
    const i18n = TestBed.inject(I18nService);
    await i18n.use('de');
    const fixture = TestBed.createComponent(Page);
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toBe('Mi 1.00 MB (1.048.576 Bytes)');

    await i18n.use('en');
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toBe('We 1.00 MB (1,048,576 Bytes)');
  });
});
