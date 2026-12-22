import { Component, effect, inject, input, signal, untracked } from '@angular/core';
import { TPipe } from '../i18n/t.pipe';
import { FavoriteType, FavoritesStore } from '../store/favorites.store';
import { IconComponent } from './icon.component';

/**
 * The heart of an album, artist, playlist or track: empty — not a favorite, filled — one; a click saves it (at the end
 * of the top level) or removes it. Whether it is one, the server says (favorites exists), so a favorite saved by
 * another client shows filled too.
 */
@Component({
  selector: 'app-favorite-button',
  imports: [TPipe, IconComponent],
  template: `
    @if (url()) {
      <button
        type="button"
        class="fav-toggle"
        [class.btn-secondary]="!small()"
        [class.row-btn]="small()"
        [class.saved]="saved()"
        [disabled]="busy()"
        [attr.aria-pressed]="saved()"
        [title]="(saved() ? 'favorites.remove-favorite' : 'favorites.save-favorite') | t"
        [attr.aria-label]="(saved() ? 'favorites.remove-favorite' : 'favorites.save-favorite') | t"
        (click)="$event.stopPropagation(); toggle()">
        <app-icon name="favorite" />
      </button>
    }
  `
})
export class FavoriteButtonComponent {
  private favs = inject(FavoritesStore);

  /** what it saves: db:album.title=…, db:contributor.name=…, a file or playlist URL; none: no heart */
  readonly url = input<string | undefined>();
  readonly title = input.required<string>();
  readonly type = input<FavoriteType>('playlist');
  /** a row button instead of a button of the head */
  readonly small = input<boolean>(false);

  readonly saved = signal(false);
  readonly busy = signal(false);

  constructor() {
    // another album, artist …: ask the server
    effect(() => {
      const url = this.url();
      untracked(() => {
        this.saved.set(false);
        if (url) void this.favs.isFavorite(url).then(saved => { if (url === this.url()) this.saved.set(saved); });
      });
    });
  }

  async toggle(): Promise<void> {
    const url = this.url();
    if (!url || this.busy()) return;
    this.busy.set(true);
    this.saved.set(await this.favs.toggleFavorite(url, this.title(), this.type(), this.saved()));
    this.busy.set(false);
  }
}
