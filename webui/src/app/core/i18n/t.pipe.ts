import { Pipe, PipeTransform, inject } from '@angular/core';
import { I18nService } from './i18n.service';

/**
 * A text of the WebUI in the current language: {{ 'albums.title' | t }}, with parameters {{ 'x.y' | t: { p0: n } }}.
 * Not pure: it reads the language signal, so a change of the language shows at once.
 */
@Pipe({ name: 't', pure: false })
export class TPipe implements PipeTransform {
  private i18n = inject(I18nService);

  transform(key: string, params?: Record<string, unknown>): string {
    return this.i18n.t(key, params);
  }
}
