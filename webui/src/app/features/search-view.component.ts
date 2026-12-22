import { Component, ElementRef, afterNextRender, computed, effect, inject, signal, untracked, viewChild } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router } from '@angular/router';
import { TPipe } from '../core/i18n/t.pipe';
import { AlbumItem, ArtistItem } from '../core/models/lms.models';
import { LibraryStore } from '../core/store/library.store';
import { SEARCH_MIN_LENGTH, SearchKind, SearchStore } from '../core/store/search.store';
import { UiStore } from '../core/store/ui.store';
import { CoverStylePipe, DurationPipe } from '../core/ui/format.pipes';
import { IconComponent } from '../core/ui/icon.component';
import { ListStateComponent } from '../core/ui/list-state.component';
import { PlaceholderPipe } from '../core/ui/placeholder';
import { ScrollMemory } from '../core/ui/scroll-memory.service';

const KINDS: readonly SearchKind[] = ['artists', 'albums', 'tracks'];

/**
 * The search page (/search?q=…&type=…): artists, albums and tracks, each with its count and its first hits, "show
 * all" for all hits of one kind (type). It searches when the button is pressed (or enter), not while typing. The
 * term is in the URL: back, reload and the scroll position work.
 */
@Component({
  selector: 'app-search-view',
  imports: [TPipe, IconComponent, ListStateComponent, CoverStylePipe, DurationPipe, PlaceholderPipe],
  host: { style: 'display: contents' },
  styleUrl: './search-view.component.scss',
  template: `
    <div class="view-page">
      <div class="view-toolbar sticky-head">
        <div class="toolbar-title-group">
          @if (search.kind(); as kind) {
            <div class="breadcrumbs">
              <button class="crumb-btn" (click)="showKind(null)"><app-icon name="back" class="with-text" />{{ 'search.all-hits' | t }}</button>
            </div>
          } @else {
            <h1>{{ 'search.title' | t }}</h1>
          }
        </div>
        <form class="search-form" role="search" (submit)="$event.preventDefault(); submit()">
          <div class="search-field">
            <app-icon name="search" class="search-icon" />
            <input
              #field
              type="search"
              enterkeyhint="search"
              autocomplete="off"
              [attr.aria-label]="'search.title' | t"
              [placeholder]="'search.placeholder' | t"
              [value]="text()"
              (input)="text.set($any($event.target).value)" />
            @if (text()) {
              <button type="button" class="clear-search" [title]="'search.clear' | t" [attr.aria-label]="'search.clear' | t" (click)="text.set(''); field.focus()"><app-icon name="close" /></button>
            }
          </div>
          <button type="submit" class="btn-primary search-submit">{{ 'search.submit' | t }}</button>
        </form>
      </div>

      <div class="view-scroll-body" #scrollBody (scroll)="keepPosition()">
        @if (search.term().length < minLength) {
          <div class="list-state search-hint">
            <app-icon name="search" />
            <span>{{ 'search.hint' | t }}</span>
          </div>
        } @else if (search.status() !== 'ready') {
          <app-list-state [status]="search.status()" [count]="0" (retry)="search.retry()" />
        } @else if (nothing()) {
          <div class="list-state">
            <span>{{ 'search.none' | t: { p0: search.term() } }}</span>
          </div>
        } @else {
          @if (shows('artists') && search.artists().count > 0) {
            <section class="search-section">
              <div class="section-head">
                <h2>{{ 'search.artists' | t }} <span class="section-count">{{ search.artists().count }}</span></h2>
                @if (more('artists')) {
                  <button class="btn-secondary-sm" (click)="showKind('artists')">{{ 'search.show-all' | t: { p0: search.artists().count } }}</button>
                }
              </div>
              <div class="compact-list">
                @for (ar of search.artists().items; track ar.id) {
                  <div class="list-row" (click)="openArtist(ar)">
                    <div class="list-avatar" [style.background]="ar.id | placeholder">{{ ar.name.slice(0, 2).toUpperCase() }}</div>
                    <div class="list-primary">
                      <div class="list-title">{{ ar.name }}</div>
                    </div>
                    <div class="list-actions" (click)="$event.stopPropagation()">
                      <button class="row-btn" (click)="lib.playArtist(ar, 'load', 'all')" [title]="'artists.alle-alben-abspielen' | t" [attr.aria-label]="'artists.alle-alben-abspielen' | t"><app-icon name="play" /></button>
                      <button class="row-btn" (click)="lib.playArtist(ar, 'insert', 'all')" [title]="'artists.als-nachstes' | t" [attr.aria-label]="'artists.als-nachstes' | t"><app-icon name="play-next" /></button>
                      <button class="row-btn" (click)="lib.playArtist(ar, 'add', 'all')" [title]="'artists.zur-queue-hinzufugen' | t" [attr.aria-label]="'artists.zur-queue-hinzufugen' | t"><app-icon name="add" /></button>
                    </div>
                  </div>
                }
              </div>
              @if (capped('artists')) {
                <p class="search-capped">{{ 'search.capped' | t: { p0: search.artists().items.length, p1: search.artists().count } }}</p>
              }
            </section>
          }

          @if (shows('albums') && search.albums().count > 0) {
            <section class="search-section">
              <div class="section-head">
                <h2>{{ 'search.albums' | t }} <span class="section-count">{{ search.albums().count }}</span></h2>
                @if (more('albums')) {
                  <button class="btn-secondary-sm" (click)="showKind('albums')">{{ 'search.show-all' | t: { p0: search.albums().count } }}</button>
                }
              </div>
              <div class="compact-list">
                @for (album of search.albums().items; track album.id) {
                  <div class="list-row" (click)="openAlbum(album)">
                    <div class="list-cover" [style.background]="(album | coverStyle)"></div>
                    <div class="list-primary">
                      <div class="list-title">{{ album.title }}</div>
                      <div class="list-sub">{{ album.artist }}</div>
                    </div>
                    <span class="list-meta">{{ album.year || '' }}</span>
                    <div class="list-actions" (click)="$event.stopPropagation()">
                      <button class="row-btn" (click)="lib.playAlbum(album, 'load')" [title]="'artists.abspielen' | t" [attr.aria-label]="'artists.abspielen' | t"><app-icon name="play" /></button>
                      <button class="row-btn" (click)="lib.playAlbum(album, 'insert')" [title]="'artists.als-nachstes' | t" [attr.aria-label]="'artists.als-nachstes' | t"><app-icon name="play-next" /></button>
                      <button class="row-btn" (click)="lib.playAlbum(album, 'add')" [title]="'artists.zur-queue-hinzufugen' | t" [attr.aria-label]="'artists.zur-queue-hinzufugen' | t"><app-icon name="add" /></button>
                    </div>
                  </div>
                }
              </div>
              @if (capped('albums')) {
                <p class="search-capped">{{ 'search.capped' | t: { p0: search.albums().items.length, p1: search.albums().count } }}</p>
              }
            </section>
          }

          @if (shows('tracks') && search.tracks().count > 0) {
            <section class="search-section">
              <div class="section-head">
                <h2>{{ 'search.tracks' | t }} <span class="section-count">{{ search.tracks().count }}</span></h2>
                @if (more('tracks')) {
                  <button class="btn-secondary-sm" (click)="showKind('tracks')">{{ 'search.show-all' | t: { p0: search.tracks().count } }}</button>
                }
              </div>
              <div class="compact-list">
                @for (t of search.tracks().items; track t.id) {
                  <div class="list-row" (click)="lib.playTrack(t, 'load')" [title]="'search.play-track' | t">
                    <div class="list-cover" [style.background]="(t | coverStyle)"></div>
                    <div class="list-primary">
                      <div class="list-title">{{ t.title }}</div>
                      <div class="list-sub">{{ t.artist }}@if (t.album) { — {{ t.album }} }</div>
                    </div>
                    <span class="list-meta">{{ (t.duration | duration) }}</span>
                    <div class="list-actions" (click)="$event.stopPropagation()">
                      <button class="row-btn" (click)="lib.playTrack(t, 'load')" [title]="'artists.abspielen' | t" [attr.aria-label]="'artists.abspielen' | t"><app-icon name="play" /></button>
                      <button class="row-btn" (click)="lib.playTrack(t, 'insert')" [title]="'artists.als-nachstes' | t" [attr.aria-label]="'artists.als-nachstes' | t"><app-icon name="play-next" /></button>
                      <button class="row-btn" (click)="lib.playTrack(t, 'add')" [title]="'artists.zur-queue-hinzufugen' | t" [attr.aria-label]="'artists.zur-queue-hinzufugen' | t"><app-icon name="add" /></button>
                      <button class="row-btn" (click)="ui.openTrackDetails(t)" [title]="'playlists.details' | t" [attr.aria-label]="'playlists.details' | t"><app-icon name="info" /></button>
                    </div>
                  </div>
                }
              </div>
              @if (capped('tracks')) {
                <p class="search-capped">{{ 'search.capped' | t: { p0: search.tracks().items.length, p1: search.tracks().count } }}</p>
              }
            </section>
          }
        }
      </div>
    </div>
  `
})
export class SearchViewComponent {
  readonly search = inject(SearchStore);
  readonly lib = inject(LibraryStore);
  readonly ui = inject(UiStore);
  private router = inject(Router);
  private route = inject(ActivatedRoute);
  private memory = inject(ScrollMemory);

  readonly minLength = SEARCH_MIN_LENGTH;
  /** what is in the field (the URL follows it when the search is started) */
  readonly text = signal('');
  private readonly field = viewChild<ElementRef<HTMLInputElement>>('field');
  private readonly scrollBody = viewChild<ElementRef<HTMLElement>>('scrollBody');
  /** the URL shown: the key of its scroll position */
  private readonly key = signal('');
  /** the term of the overview "show all" came from (the step back to it) */
  private overviewOf: string | null = null;

  readonly nothing = computed(() => KINDS.every(k => !this.shows(k) || this.hitsOf(k).count === 0));

  constructor() {
    this.route.queryParamMap.pipe(takeUntilDestroyed()).subscribe(query => {
      const q = query.get('q') ?? '';
      const type = query.get('type');
      const kind = (KINDS as readonly string[]).includes(type ?? '') ? (type as SearchKind) : null;
      // back or a link put the term of the URL in the field
      if (q !== this.text().trim()) this.text.set(q);
      this.key.set(ScrollMemory.key('search', { q: q.trim(), type: kind }));
      this.search.show(q, kind);
    });

    // the hits are drawn: their kept position (coming back), else the top
    effect(() => {
      const key = this.key();
      if (this.search.status() !== 'ready') return;
      untracked(() =>
        setTimeout(() => {
          const body = this.scrollBody()?.nativeElement;
          if (body && key === this.key()) body.scrollTop = this.memory.get(key);
        })
      );
    });

    // a new search: the cursor in the field; coming back to hits: no keyboard over them on a phone
    afterNextRender(() => {
      if (!this.text()) this.field()?.nativeElement.focus();
    });
  }

  /**
   * The button (or enter): the term into the URL, a step of the history (back shows the search before), with all
   * kinds. The same term again: searched again only after a failure.
   */
  submit(): void {
    const q = this.text().trim();
    const query = this.route.snapshot.queryParamMap;
    if (q === (query.get('q') ?? '') && !query.get('type')) {
      if (this.search.status() === 'error') this.search.retry();
      return;
    }
    this.overviewOf = null;
    this.router.navigate([], { relativeTo: this.route, queryParams: { q: q || null, type: null } });
  }

  /**
   * All hits of one kind (a step of the history), or back to the overview: the step back when it is the overview of
   * the same term, else the overview as a new step (opened by a link, or the term changed since)
   */
  showKind(kind: SearchKind | null): void {
    if (kind === null && this.overviewOf === this.search.term()) {
      this.overviewOf = null;
      history.back();
      return;
    }
    this.overviewOf = kind === null ? null : this.search.term();
    this.router.navigate([], { relativeTo: this.route, queryParams: { type: kind }, queryParamsHandling: 'merge' });
  }

  shows(kind: SearchKind): boolean {
    const shown = this.search.kind();
    return shown === null || shown === kind;
  }

  /** the overview shows only the first hits of a kind */
  more(kind: SearchKind): boolean {
    return this.search.kind() === null && this.hitsOf(kind).count > this.hitsOf(kind).items.length;
  }

  /** all hits of a kind, but more than one page holds */
  capped(kind: SearchKind): boolean {
    return this.search.kind() === kind && this.hitsOf(kind).count > this.hitsOf(kind).items.length;
  }

  openArtist(artist: ArtistItem): void {
    this.lib.openArtist(artist, 'all');
  }

  openAlbum(album: AlbumItem): void {
    this.lib.openAlbum(album);
  }

  /** the position, kept while it scrolls (the element is gone when the page is left) */
  keepPosition(): void {
    const body = this.scrollBody()?.nativeElement;
    if (body && this.search.status() === 'ready') this.memory.save(this.key(), body.scrollTop);
  }

  private hitsOf(kind: SearchKind) {
    return kind === 'artists' ? this.search.artists() : kind === 'albums' ? this.search.albums() : this.search.tracks();
  }
}
