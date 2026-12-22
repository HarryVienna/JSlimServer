import { Injectable, effect, inject, signal, untracked } from '@angular/core';
import { RandomMixActiveAnswer, RandomMixGenresAnswer } from '../api/lms-raw';
import { num } from '../api/lms-mappers';
import { LmsApiService } from '../api/lms-api.service';
import { I18nService } from '../i18n/i18n.service';
import { ToastService } from '../toast.service';
import { PlayerStore } from './player.store';
import { Latest } from './latest';

/** The kinds of Random Mix, as randomplayisactive names them */
export type MixType = 'track' | 'album' | 'contributor' | 'year';

/** A genre of the library and whether the mixes take it */
export interface MixGenre {
  name: string;
  included: boolean;
}

/** The mode of the command randomplay for each kind (Perl: %mixTypeMap) */
const MODES: Record<MixType, string> = { track: 'tracks', album: 'albums', contributor: 'contributors', year: 'year' };

/**
 * Random Mix of the active player (randomplay, randomplayisactive) and the genres of all mixes (randomplaygenrelist,
 * randomplaychoosegenre, randomplaygenreselectall) — the same LMS commands as the Radio's menu.
 */
@Injectable({ providedIn: 'root' })
export class RandomMixStore {
  private api = inject(LmsApiService);
  private player = inject(PlayerStore);
  private i18n = inject(I18nService);
  private toast = inject(ToastService);

  /** the kind of the mix that goes on, null without one */
  readonly active = signal<MixType | null>(null);
  readonly genres = signal<MixGenre[]>([]);
  /** loaded once the view showed it: from then on it follows the active player and its queue */
  private shown = false;
  /** the newest question of each kind; starting and stopping a mix ask anew which one goes on */
  private readonly latest = new Latest<'active' | 'genres'>();

  constructor() {
    // the genre list needs a player (Perl: randomplaygenrelist requires a client): both come with the active player,
    // which may be known only after the view opened
    effect(() => {
      const pid = this.player.activePlayerKey();
      untracked(() => {
        if (!this.shown) return;
        this.loadActive(pid);
        this.loadGenres();
      });
    });
    // a mix starts and ends with a new queue (start, playlist clear, load)
    effect(() => {
      this.player.activeQueue();
      untracked(() => {
        if (this.shown) this.loadActive(this.player.activePlayerKey());
      });
    });
  }

  show(): void {
    this.shown = true;
    this.loadActive(this.player.activePlayerKey());
    this.loadGenres();
  }

  start(type: MixType): void {
    const pid = this.player.activePlayerKey();
    if (!pid) return;
    this.latest.ask('active', this.api.request(pid, ['randomplay', MODES[type]])).subscribe(() => {
      this.active.set(type);
      this.toast.show(this.i18n.t('randommix.started', { p0: this.i18n.t(`randommix.${type}`) }));
    });
  }

  stop(): void {
    const pid = this.player.activePlayerKey();
    if (!pid) return;
    this.latest.ask('active', this.api.request(pid, ['randomplay', 'disable'])).subscribe(() => {
      this.active.set(null);
      this.toast.show(this.i18n.t('randommix.stopped'));
    });
  }

  /** a genre in or out of every mix; the server keeps it (exclude_genres) */
  setGenre(genre: MixGenre, included: boolean): void {
    if (genre.included === included) return;
    this.genres.update(list => list.map(g => (g.name === genre.name ? { ...g, included } : g)));
    this.api.request(this.player.activePlayerKey(), ['randomplaychoosegenre', genre.name, included ? 1 : 0])
      .subscribe({ next: () => this.loadGenres(), error: () => this.loadGenres() });
  }

  setAllGenres(included: boolean): void {
    this.genres.update(list => list.map(g => ({ ...g, included })));
    this.api.request(this.player.activePlayerKey(), ['randomplaygenreselectall', included ? 1 : 0])
      .subscribe({ next: () => this.loadGenres(), error: () => this.loadGenres() });
  }

  private loadActive(playerId: string): void {
    if (!playerId) {
      this.latest.drop('active');
      this.active.set(null);
      return;
    }
    this.latest.ask('active', this.api.request<RandomMixActiveAnswer>(playerId, ['randomplayisactive'])).subscribe({
      next: res => this.active.set((res?._randomplayisactive || null) as MixType | null),
      error: () => {}
    });
  }

  /** the genres are the server's, the same for every player; the command needs one */
  private loadGenres(): void {
    const pid = this.player.activePlayerKey();
    if (!pid) return;
    this.latest.ask('genres', this.api.request<RandomMixGenresAnswer>(pid, ['randomplaygenrelist', 0, 9999])).subscribe({
      // select all and select none have no checkbox
      next: res => this.genres.set((res?.item_loop ?? []).filter(item => item.checkbox !== undefined)
        .map(item => ({ name: item.text ?? '', included: num(item.checkbox, 0) === 1 }))),
      error: () => {}
    });
  }
}
