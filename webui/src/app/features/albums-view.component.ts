import { Component, inject, signal } from '@angular/core';
import { ListStateComponent } from '../core/ui/list-state.component';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router } from '@angular/router';
import { TPipe } from '../core/i18n/t.pipe';
import { IconComponent } from '../core/ui/icon.component';
import { UiStore } from '../core/store/ui.store';
import { LibraryStore, albumListOf } from '../core/store/library.store';
import { CoverStylePipe } from '../core/ui/format.pipes';
import { AlbumItem } from '../core/models/lms.models';
import { ScrollMemory } from '../core/ui/scroll-memory.service';
import { VirtualBrowseComponent } from '../core/ui/virtual-browse.component';
import { IndexBarComponent } from '../core/ui/index-bar.component';

@Component({
  selector: 'app-albums-view',
  imports: [ListStateComponent, TPipe, IconComponent, CoverStylePipe, IndexBarComponent, VirtualBrowseComponent],
  host: { style: 'display: contents' },
  template: `
    <div class="view-page">
      <!-- Fixed Header: Top Toolbar -->
      <div class="view-toolbar sticky-head">
        <div class="toolbar-title-group">
          <h1>{{ 'albums.alben' | t: { p0: lib.albums().length } }}</h1>
        </div>

        <div class="toolbar-controls">
            <div class="view-mode-toggle">
              <button [class.active]="ui.viewMode() === 'list'" (click)="ui.viewMode.set('list')" [title]="'albums.listen-ansicht' | t"><app-icon name="list" class="with-text" />{{ 'albums.liste' | t }}</button>
              <button [class.active]="ui.viewMode() === 'grid'" (click)="ui.viewMode.set('grid')" [title]="'albums.kachel-ansicht' | t"><app-icon name="grid" class="with-text" />{{ 'albums.kacheln' | t }}</button>
            </div>
        </div>

        <div class="head-filters" [class.filters-open]="filtersOpen()">
          <div class="faceted-filter-bar">
            <!-- Genre Filter -->
            <div class="filter-dropdown-wrap">
              <label for="filter-genre-select" class="dropdown-label">{{ 'albums.genre' | t }}</label>
              <select
                id="filter-genre-select"
                class="filter-select"
                [value]="lib.activeGenreFilter()?.id ?? ''"
                (change)="onGenreChange($any($event.target).value)">
                <option value="">{{ 'albums.alle-genres' | t }}</option>
                <!-- chosen at the option too: the list may come after the filter (a link, a reload) -->
                @for (g of lib.genres(); track g.id) {
                  <option [value]="g.id" [selected]="g.id === lib.activeGenreFilter()?.id">{{ g.name }}</option>
                }
              </select>
            </div>

            <!-- Year Filter -->
            <div class="filter-dropdown-wrap">
              <label for="filter-year-select" class="dropdown-label">{{ 'albums.jahr' | t }}</label>
              <select
                id="filter-year-select"
                class="filter-select"
                [value]="lib.activeYearFilter() ?? ''"
                (change)="onYearChange($any($event.target).value)">
                <option value="">{{ 'albums.alle-jahre' | t }}</option>
                @for (y of lib.years(); track y) {
                  <option [value]="y" [selected]="y === lib.activeYearFilter()">{{ y }}</option>
                }
              </select>
            </div>

            <!-- Compilation / Album Type Filter -->
            <div class="filter-dropdown-wrap">
              <label for="filter-type-select" class="dropdown-label">{{ 'albums.typ' | t }}</label>
              <select
                id="filter-type-select"
                class="filter-select"
                [value]="lib.albumFilter()"
                (change)="onTypeChange($any($event.target).value)">
                <option value="all">{{ 'albums.alle-typen' | t }}</option>
                <option value="regular">{{ 'albums.nur-alben-ohne-sampler' | t }}</option>
                <option value="compilation">{{ 'albums.nur-compilations-sampler' | t }}</option>
              </select>
            </div>

            <!-- Reset All Filters Button (visible if any filter is active) -->
            @if (hasActiveFilter()) {
              <button class="reset-filters-btn" (click)="resetAllFilters()" [title]="'albums.alle-filter-zurucksetzen' | t">
                {{ 'albums.filter-zurucksetzen' | t }}<app-icon name="close" class="after-text" />
              </button>
            }
          </div>
          <span class="head-spacer"></span>
          <!-- on a phone the filters fold behind a button (with the count of active ones) -->
          <button class="filters-toggle" [class.active]="filtersOpen()" (click)="filtersOpen.set(!filtersOpen())" [attr.aria-expanded]="filtersOpen()">
            <app-icon name="filter" class="with-text" />{{ 'albums.filters' | t }}
            @if (activeFilterCount() > 0) {
              <span class="filters-badge">{{ activeFilterCount() }}</span>
            }
          </button>
          <div class="sort-select-wrap">
            <label for="album-sort-select" class="sort-label">{{ 'albums.sortierung' | t }}</label>
            <select
              id="album-sort-select"
              class="toolbar-select"
              [value]="lib.albumSort()"
              (change)="onSortChange($any($event.target).value)">
              <option value="album">{{ 'albums.alphabetisch-az' | t }}</option>
              <option value="artistalbum">{{ 'albums.nach-interpret' | t }}</option>
              <option value="yearalbum">{{ 'albums.nach-erscheinungsjahr' | t }}</option>
              <option value="new">{{ 'albums.zuletzt-hinzugefugt-neu' | t }}</option>
              <option value="changed">{{ 'albums.zuletzt-bearbeitet' | t }}</option>
              <option value="random">{{ 'albums.zufallig-gemischt' | t }}</option>
            </select>
          </div>
        </div>
      </div>

      <!-- Body: Scrollable area on the left + fixed-height index bar on the right -->
      <div class="browse-split-body">
        <app-list-state [status]="lib.albumsStatus()" [count]="lib.albums().length" [emptyText]="hasActiveFilter() ? 'list-state.no-match' : 'list-state.no-albums'" (retry)="lib.reloadList('albums')" />
        <app-virtual-browse #vb [memoryKey]="listKey()" [items]="lib.albums()" [mode]="ui.viewMode()" [keyOf]="albumKey" [tileMin]="175">
          <ng-template let-album>
            @if (ui.viewMode() === 'grid') {
                <div class="album-card" (click)="lib.openAlbum(album)">
                  <div
                    class="album-art"
                    [style.background]="(album | coverStyle)">
                    @if (album.compilation) {
                      <span class="format-tag">{{ 'albums.sampler' | t }}</span>
                    }
                    <div class="card-action-bar" (click)="$event.stopPropagation()">
                      <button class="card-act-btn primary" (click)="$event.stopPropagation(); lib.playAlbum(album, 'load')" [title]="'albums.sofort-abspielen' | t" [attr.aria-label]="'albums.sofort-abspielen' | t"><app-icon name="play" /></button>
                      <button class="card-act-btn" (click)="$event.stopPropagation(); lib.playAlbum(album, 'insert')" [title]="'albums.als-nachstes' | t" [attr.aria-label]="'albums.als-nachstes' | t"><app-icon name="play-next" /></button>
                      <button class="card-act-btn" (click)="$event.stopPropagation(); lib.playAlbum(album, 'add')" [title]="'albums.ans-ende-der-queue' | t" [attr.aria-label]="'albums.ans-ende-der-queue' | t"><app-icon name="add" /></button>
                    </div>
                  </div>
                  <div class="album-title" [title]="album.title">{{ album.title }}</div>
                  <div class="album-sub">{{ album.artist }}{{ album.year ? ' • ' + album.year : '' }}</div>
                </div>
            } @else {
                <div class="list-row" (click)="lib.openAlbum(album)">
                  <div
                    class="list-cover"
                    [style.background]="(album | coverStyle)"></div>
                  <div class="list-primary">
                    <div class="list-title" [title]="album.title">{{ album.title }}</div>
                    <div class="list-sub">{{ album.artist }}</div>
                  </div>
                  @if (album.compilation) {
                    <span class="t-tech-pill">{{ 'albums.sampler' | t }}</span>
                  }
                  <span class="list-meta">{{ album.year || '' }}</span>
                  <div class="list-actions" (click)="$event.stopPropagation()">
                    <button class="row-btn" (click)="$event.stopPropagation(); lib.playAlbum(album, 'load')" [title]="'albums.abspielen' | t" [attr.aria-label]="'albums.abspielen' | t"><app-icon name="play" /></button>
                    <button class="row-btn" (click)="$event.stopPropagation(); lib.playAlbum(album, 'insert')" [title]="'albums.als-nachstes' | t" [attr.aria-label]="'albums.als-nachstes' | t"><app-icon name="play-next" /></button>
                    <button class="row-btn" (click)="$event.stopPropagation(); lib.playAlbum(album, 'add')" [title]="'albums.zur-queue-hinzufugen' | t" [attr.aria-label]="'albums.zur-queue-hinzufugen' | t"><app-icon name="add" /></button>
                  </div>
                </div>
            }
          </ng-template>
        </app-virtual-browse>

        <!-- the jump bar of the sort: letters, decades, none for date added, date edited and random -->

        @if (lib.albumIndexKeys().length > 1) {

          <app-index-bar [keys]="lib.albumIndexKeys()" [active]="vb.activeKey()" (jump)="vb.jump($event)" />

        }
      </div>
    </div>
  `
})
export class AlbumsViewComponent {
  readonly lib = inject(LibraryStore);
  readonly ui = inject(UiStore);
  private router = inject(Router);
  private route = inject(ActivatedRoute);
  /** the jump key of an album for the chosen sort */
  readonly albumKey = (album: AlbumItem) => this.lib.albumKey(album);
  /** the place of this list: its URL with sort and filters */
  readonly listKey = signal('');

  constructor() {
    // the URL names the list: sort and filters (back, reload and links show the same list)
    this.route.queryParamMap.pipe(takeUntilDestroyed()).subscribe(q => {
      // the key of the list as it is shown: a filter that is none is the same list as no filter
      const list = albumListOf(q);
      this.listKey.set(ScrollMemory.key('albums', { sort: list.sort, genre: list.genre?.toString() ?? null,
        year: list.year?.toString() ?? null, type: list.type }));
      this.lib.showAlbumList(list);
    });
  }

  /** the filters on a phone: folded away until asked for */
  readonly filtersOpen = signal(false);

  activeFilterCount(): number {
    return (this.lib.activeGenreFilter() ? 1 : 0) + (this.lib.activeYearFilter() !== null ? 1 : 0)
      + (this.lib.albumFilter() !== 'all' ? 1 : 0);
  }

  hasActiveFilter(): boolean {
    return (
      this.lib.activeGenreFilter() !== null ||
      this.lib.activeYearFilter() !== null ||
      this.lib.albumFilter() !== 'all'
    );
  }

  /** a change of sort or filter: a new URL (the list follows it); the defaults are left out */
  private show(change: Record<string, string | number | null>): void {
    const current = this.route.snapshot.queryParamMap;
    const params: Record<string, string | number | null> = {
      sort: current.get('sort'), genre: current.get('genre'), year: current.get('year'), type: current.get('type'),
      ...change
    };
    if (params['sort'] === 'album') params['sort'] = null;
    if (params['type'] === 'all') params['type'] = null;
    this.router.navigate([], { relativeTo: this.route, queryParams: params, replaceUrl: true });
  }

  onGenreChange(rawVal: string): void {
    this.show({ genre: rawVal ? Number(rawVal) : null });
  }

  onYearChange(rawVal: string): void {
    this.show({ year: rawVal ? Number(rawVal) : null });
  }

  onTypeChange(val: string): void {
    this.show({ type: val });
  }

  onSortChange(val: string): void {
    this.show({ sort: val });
  }

  resetAllFilters(): void {
    this.show({ genre: null, year: null, type: null });
  }
}
