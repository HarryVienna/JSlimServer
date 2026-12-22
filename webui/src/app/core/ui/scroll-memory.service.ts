import { Injectable } from '@angular/core';

/**
 * Where a list was scrolled, by the URL of the view (with its sort and filters): leaving a list keeps its
 * position, coming back to the same URL — the browser's back, a breadcrumb — shows the same place. Another sort or
 * filter is another URL and starts at the top. Only for this session of the app.
 */
@Injectable({ providedIn: 'root' })
export class ScrollMemory {
  /**
   * the key of a view from its own route — not router.url, which still names the page left while a view is built
   * on the way back
   */
  static key(view: string, params: Record<string, string | null>): string {
    return view + '?' + Object.keys(params).sort().filter(k => params[k] !== null && params[k] !== '')
      .map(k => `${k}=${params[k]}`).join('&');
  }

  private readonly positions = new Map<string, number>();

  save(key: string, offset: number): void {
    if (offset > 0) this.positions.set(key, offset);
    else this.positions.delete(key);
  }

  /** the position of a view, 0 for one not seen */
  get(key: string): number {
    return this.positions.get(key) ?? 0;
  }
}
