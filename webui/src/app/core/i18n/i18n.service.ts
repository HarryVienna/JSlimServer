import { Injectable, Injector, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { LmsApiService } from '../api/lms-api.service';

export type Language = 'de' | 'en';

/** the texts of one language: by area (component), then by key */
type Catalog = Record<string, Record<string, string>>;

/**
 * The texts of the WebUI in the language of the server (pref language — as the controllers have it: DE is German,
 * every other language English for now). The catalogues are public/i18n/<lang>.json; a key without a text in the
 * language falls back to German, then to the key itself.
 *
 *   {{ 'albums.title' | t }}            {{ 'albums.count' | t: { p0: n } }}       i18n.t('albums.title')
 */
@Injectable({ providedIn: 'root' })
export class I18nService {
  // the API only at the start: it uses the texts itself (fallback names), so it cannot be a field here
  private injector = inject(Injector);

  readonly language = signal<Language>('de');
  private readonly catalogs = signal<Partial<Record<Language, Catalog>>>({});

  /** at the start: German as the fallback, then the language of the server */
  async init(): Promise<void> {
    await this.load('de');
    try {
      const res = await firstValueFrom(this.injector.get(LmsApiService).request<{ _p2?: string }>('', ['pref', 'language', '?']));
      await this.use(String(res?._p2 ?? '').toUpperCase() === 'DE' ? 'de' : 'en');
    } catch {
      // the server cannot be reached yet: German
    }
  }

  /** the language of the texts; App puts it on the page (lang of <html>) */
  async use(language: Language): Promise<void> {
    await this.load(language);
    this.language.set(language);
  }

  /** the text of a key ("area.key"), {name} replaced by the parameters */
  t(key: string, params?: Record<string, unknown>): string {
    const text = this.lookup(this.language(), key) ?? this.lookup('de', key) ?? key;
    return params ? text.replace(/\{(\w+)\}/g, (all, name) => (name in params ? String(params[name] ?? '') : all)) : text;
  }

  private lookup(language: Language, key: string): string | undefined {
    const dot = key.indexOf('.');
    return this.catalogs()[language]?.[key.slice(0, dot)]?.[key.slice(dot + 1)];
  }

  /** a catalogue that could not be loaded is not kept: the next switch tries again (the texts fall back meanwhile) */
  private async load(language: Language): Promise<void> {
    if (this.catalogs()[language]) return;
    try {
      const res = await fetch(`i18n/${language}.json`);
      const catalog = (await res.json()) as Catalog;
      this.catalogs.update(all => ({ ...all, [language]: catalog }));
    } catch {
      // not loaded: German, then the key
    }
  }
}
