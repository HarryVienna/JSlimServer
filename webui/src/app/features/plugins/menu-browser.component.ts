import { Component, ElementRef, computed, effect, inject, resource, signal, viewChild } from '@angular/core';
import { ScrollMemory } from '../../core/ui/scroll-memory.service';
import { TPipe } from '../../core/i18n/t.pipe';
import { I18nService } from '../../core/i18n/i18n.service';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router } from '@angular/router';
import { combineLatest } from 'rxjs';
import { FavoritesStore } from '../../core/store/favorites.store';
import { MenuLevel, PluginsStore } from '../../core/store/plugins.store';
import { MenuEntry } from '../../core/models/lms.models';
import { UiStore } from '../../core/store/ui.store';
import { MenuIconComponent } from './menu-icon.component';
import { IconComponent } from '../../core/ui/icon.component';
import { ListStateComponent } from '../../core/ui/list-state.component';
import { LoadStatus } from '../../core/models/load-status';

type SortMode = 'service' | 'name' | 'bitrate';

/** the level of the URL: the menu, the entry opened in it, the words of a search (the order is not part of it) */
interface LevelQuery {
  tag: string;
  item: string | null;
  search: string | null;
}

function sameLevel(a: LevelQuery | undefined, b: LevelQuery | undefined): boolean {
  return a?.tag === b?.tag && a?.item === b?.item && a?.search === b?.search;
}

/**
 * The menu of a plugin, e.g. the radio directory, knowing no plugin: the
 * levels of `<tag> items` with folders, a search and streams; sorting and a quick filter of a level; the page of an
 * opened stream with its details (LMS: the attributes of an audio item). The level is in the URL
 * (/menu/:tag?item=…&search=…): back button and links work.
 */
@Component({
  selector: 'app-menu-browser',
  styleUrl: './menu-browser.component.scss',
  imports: [ListStateComponent, TPipe, IconComponent, MenuIconComponent],
  host: { style: 'display: contents' },
  template: `
    <div class="view-page">
      <div class="view-toolbar sticky-head">
        <div class="toolbar-title-group">
          <h1>{{ detail()?.name ?? (itemId() ? (level()?.title || menuTitle()) : menuTitle()) }}</h1>
          @if (level(); as l) {
            @if (!detail()) {
              <p class="view-subtitle">
                {{ (shown().length !== l.entries.length ? 'menu-browser.count-of' : l.entries.length === 1 ? 'menu-browser.count-one' : 'menu-browser.count') | t: { p0: shown().length, p1: l.entries.length } }}
              </p>
            }
          }
          @if (itemId()) {
            <div class="breadcrumbs">
              <button class="crumb-btn" (click)="openTop()">{{ menuTitle() }}</button>
              <span class="crumb-sep">/</span>
              <button class="crumb-btn" (click)="ui.back('discover')"><app-icon name="back" class="with-text" />{{ 'menu-browser.zuruck' | t }}</button>
            </div>
          }
        </div>
        @if (!detail()) {
          <div class="toolbar-controls">
            <div class="view-mode-toggle">
              <button [class.active]="ui.viewMode() === 'list'" (click)="ui.viewMode.set('list')" [title]="'menu-browser.listen-ansicht' | t"><app-icon name="list" class="with-text" />{{ 'menu-browser.liste' | t }}</button>
              <button [class.active]="ui.viewMode() === 'grid'" (click)="ui.viewMode.set('grid')" [title]="'menu-browser.kachel-ansicht' | t"><app-icon name="grid" class="with-text" />{{ 'menu-browser.kacheln' | t }}</button>
            </div>
          </div>
        }
        @if (isList()) {
          <div class="head-filters">
            <div class="head-search">
              <input type="text" [placeholder]="'menu-browser.filtern' | t" [value]="filter()" (input)="filter.set($any($event.target).value)" />
              @if (filter()) {
                <button (click)="filter.set('')" [title]="'menu-browser.filter-loschen' | t" [attr.aria-label]="'menu-browser.filter-loschen' | t"><app-icon name="close" /></button>
              }
            </div>
            <span class="head-spacer"></span>
            <div class="sort-select-wrap">
              <label class="sort-label" for="menu-sort">{{ 'menu-browser.sortierung' | t }}</label>
              <select id="menu-sort" class="toolbar-select" (change)="setSort($any($event.target).value)">
                <option value="name" [selected]="sort() === 'name'">{{ 'menu-browser.name-az' | t }}</option>
                <option value="service" [selected]="sort() === 'service'">{{ 'menu-browser.relevanz' | t }}</option>
                @if (hasBitrate()) {
                  <option value="bitrate" [selected]="sort() === 'bitrate'">{{ 'menu-browser.bitrate-hochste-zuerst' | t }}</option>
                }
              </select>
            </div>
          </div>
        }
      </div>

      <div class="view-scroll-body" #scrollBody (scroll)="keepPosition()">
        @if (detail(); as d) {
          <!-- an opened stream: its page with the details (LMS: the attributes of an audio item) -->
          <div class="stream-detail">
            <div class="stream-detail-art">
              @if (d.image && !brokenImages().has(d.id)) {
                <img [src]="d.image" alt="" (error)="imageFailed(d)" />
              } @else {
                <span><app-icon name="radio" /></span>
              }
            </div>
            <div class="stream-detail-body">
              @if (d.description) {
                <p class="stream-detail-desc">{{ d.description }}</p>
              }
              <dl class="stream-detail-facts">
                @if (d.bitrate) {
                  <dt>{{ 'menu-browser.bitrate' | t }}</dt><dd>{{ 'menu-browser.kbps' | t: { p0: d.bitrate } }}</dd>
                }
                @if (d.genre) {
                  <dt>{{ 'menu-browser.genre' | t }}</dt>
                  <dd class="genre-chips">
                    @for (g of genres(d.genre).slice(0, allGenres() ? undefined : 12); track g) {
                      <span class="genre-chip">{{ g }}</span>
                    }
                    @if (!allGenres() && genres(d.genre).length > 12) {
                      <button class="genre-chip genre-more" (click)="allGenres.set(true)">{{ 'menu-browser.weitere' | t: { p0: genres(d.genre).length - 12 } }}</button>
                    }
                  </dd>
                }
                @if (d.homepage) {
                  <dt>{{ 'menu-browser.homepage' | t }}</dt><dd><a [href]="d.homepage" target="_blank" rel="noopener">{{ d.homepage }}</a></dd>
                }
                @if (d.url) {
                  <dt>{{ 'menu-browser.adresse' | t }}</dt><dd class="stream-detail-url">{{ d.url }}</dd>
                }
              </dl>
              <div class="stream-detail-actions">
                <button class="btn-primary" (click)="plugins.play(tag(), d, 'play')"><app-icon name="play" class="with-text" />{{ 'menu-browser.abspielen' | t }}</button>
                <button class="btn-secondary" (click)="plugins.play(tag(), d, 'insert')"><app-icon name="play-next" class="with-text" />{{ 'menu-browser.als-nachstes' | t }}</button>
                <button class="btn-secondary" (click)="plugins.play(tag(), d, 'add')"><app-icon name="add" class="with-text" />{{ 'menu-browser.zur-queue' | t }}</button>
                <button class="btn-secondary" (click)="toFavorites(d)"><app-icon name="favorite" class="with-text" />{{ 'menu-browser.zu-favoriten' | t }}</button>
              </div>
            </div>
          </div>
        } @else if (ui.viewMode() === 'grid') {
          <div class="plugin-node-grid">
            @for (entry of shown(); track entry.id) {
              @if (entry.type === 'search') {
                <div class="plugin-node-card plugin-search-card">
                  <div class="pn-icon"><app-menu-icon [entry]="entry" /></div>
                  <div class="plugin-search-box" style="flex: 1;">
                    <input type="text" [placeholder]="entry.name" #words (keydown.enter)="search(entry, words.value)" />
                    <button [title]="'menu-browser.suchen' | t" [attr.aria-label]="'menu-browser.suchen' | t" (click)="search(entry, words.value)"><app-icon name="chevron-right" /></button>
                  </div>
                </div>
              } @else {
                <div class="plugin-node-card" (click)="open(entry)">
                  <div class="pn-icon"><app-menu-icon [entry]="entry" /></div>
                  <div class="pn-body">
                    <div class="pn-title">{{ entry.name }}</div>
                    @if (entry.line2) {
                      <div class="pn-sub">{{ entry.line2 }}</div>
                    }
                  </div>
                  @if (entry.isaudio) {
                    <div class="pn-actions">
                      <button class="row-btn" (click)="$event.stopPropagation(); toFavorites(entry)" [title]="'menu-browser.zu-favoriten-speichern' | t" [attr.aria-label]="'menu-browser.zu-favoriten-speichern' | t"><app-icon name="favorite" /></button>
                      <button class="play-circle-btn" (click)="$event.stopPropagation(); plugins.play(tag(), entry, 'play')" [title]="'menu-browser.abspielen' | t" [attr.aria-label]="'menu-browser.abspielen' | t"><app-icon name="play" /></button>
                    </div>
                  } @else if (entry.hasitems) {
                    <span class="pn-chevron"><app-icon name="chevron-right" /></span>
                  }
                </div>
              }
            }
          </div>
        } @else {
          <div class="compact-list">
            @for (entry of shown(); track entry.id) {
              @if (entry.type === 'search') {
                <div class="list-row plugin-search-row">
                  <span class="f-icon"><app-menu-icon [entry]="entry" /></span>
                  <div class="plugin-search-box" style="flex: 1;">
                    <input type="text" [placeholder]="entry.name" #words (keydown.enter)="search(entry, words.value)" />
                    <button [title]="'menu-browser.suchen' | t" [attr.aria-label]="'menu-browser.suchen' | t" (click)="search(entry, words.value)"><app-icon name="chevron-right" /></button>
                  </div>
                </div>
              } @else {
                <div class="list-row" (click)="open(entry)">
                  <span class="f-icon"><app-menu-icon [entry]="entry" /></span>
                  <div class="list-primary">
                    <div class="list-title">{{ entry.name }}</div>
                    @if (entry.line2) {
                      <div class="list-sub">{{ entry.line2 }}</div>
                    }
                  </div>
                  @if (entry.isaudio) {
                    <div class="list-actions">
                      <button class="row-btn" (click)="$event.stopPropagation(); toFavorites(entry)" [title]="'menu-browser.zu-favoriten' | t" [attr.aria-label]="'menu-browser.zu-favoriten' | t"><app-icon name="favorite" /></button>
                      <button class="row-btn" (click)="$event.stopPropagation(); plugins.play(tag(), entry, 'insert')" [title]="'menu-browser.als-nachstes' | t" [attr.aria-label]="'menu-browser.als-nachstes' | t"><app-icon name="play-next" /></button>
                      <button class="row-btn" (click)="$event.stopPropagation(); plugins.play(tag(), entry, 'add')" [title]="'menu-browser.zur-queue' | t" [attr.aria-label]="'menu-browser.zur-queue' | t"><app-icon name="add" /></button>
                      <button class="row-btn" (click)="$event.stopPropagation(); plugins.play(tag(), entry, 'play')" [title]="'menu-browser.abspielen' | t" [attr.aria-label]="'menu-browser.abspielen' | t"><app-icon name="play" /></button>
                    </div>
                  } @else if (entry.hasitems) {
                    <span class="list-meta">{{ 'menu-browser.offnen' | t }}<app-icon name="chevron-right" class="after-text" /></span>
                  }
                </div>
              }
            }
          </div>
        }
        <!-- the level: on its way, failed, empty, or nothing left by the filter -->
        <app-list-state [status]="status()" [count]="shown().length"
          [emptyText]="level()?.entries?.length ? 'menu-browser.no-match' : 'list-state.empty'" (retry)="reload()" />
      </div>
    </div>
  `
})
export class MenuBrowserComponent {
  readonly ui = inject(UiStore);
  readonly plugins = inject(PluginsStore);
  private favs = inject(FavoritesStore);
  private i18n = inject(I18nService);
  private router = inject(Router);
  private route = inject(ActivatedRoute);

  /** the level of the URL; only a change of it reads the level again (not one of the order) */
  private readonly query = signal<LevelQuery | undefined>(undefined, { equal: sameLevel });
  readonly tag = computed(() => this.query()?.tag ?? '');
  readonly itemId = computed(() => this.query()?.item ?? null);

  /**
   * The level of the URL from the plugin (`<tag> items`): a resource of the level, so an answer for a level that is no
   * longer shown — a search answered late — never replaces the one shown now (as the details of LibraryStore).
   */
  private readonly levelResource = resource<MenuLevel, LevelQuery | undefined>({
    params: () => this.query(),
    loader: ({ params: { tag, item, search } }) => this.plugins.browse(tag, item, search)
  });
  /** the level shown; null while it is read or if it could not be */
  readonly level = computed(() => (this.levelResource.hasValue() ? this.levelResource.value() : null));
  readonly loading = computed(() => this.levelResource.isLoading());
  readonly status = computed<LoadStatus>(() =>
    this.levelResource.status() === 'error' ? 'error' : this.loading() ? 'loading' : 'ready'
  );
  readonly brokenImages = signal<Set<string>>(new Set());
  readonly filter = signal<string>('');
  /** the order of the level, from the URL (?sort=service|bitrate, none: A–Z) so that "back" keeps it */
  readonly sort = signal<SortMode>('name');
  readonly allGenres = signal<boolean>(false);

  readonly menuTitle = computed(() => this.plugins.menus().find(m => m.tag === this.tag())?.title ?? this.tag());

  /** an opened stream: the level is its one entry (LMS: items of an audio item) */
  readonly detail = computed<MenuEntry | null>(() => {
    const l = this.level();
    const id = this.itemId();
    return l && id && l.entries.length === 1 && l.entries[0].isaudio && l.entries[0].id === id ? l.entries[0] : null;
  });

  /** a list to filter and sort: not the page of a stream, not a menu with a search (the top of a service) */
  readonly isList = computed(() => {
    const entries = this.level()?.entries ?? [];
    return !this.detail() && entries.length > 1 && !entries.some(e => e.type === 'search');
  });

  readonly hasBitrate = computed(() => (this.level()?.entries ?? []).some(e => !!e.bitrate));

  /** the entries of the level, filtered by name and second line, in the chosen order */
  readonly shown = computed<MenuEntry[]>(() => {
    const words = this.filter().trim().toLowerCase().split(/\s+/).filter(Boolean);
    let entries = (this.level()?.entries ?? []).filter(e =>
      words.every(w => `${e.name} ${e.line2 ?? ''}`.toLowerCase().includes(w))
    );
    if (this.sort() === 'name') {
      const locale = this.i18n.language();
      entries = [...entries].sort((a, b) => a.name.localeCompare(b.name, locale, { sensitivity: 'base' }));
    } else if (this.sort() === 'bitrate') {
      entries = [...entries].sort((a, b) => (b.bitrate ?? 0) - (a.bitrate ?? 0));
    }
    return entries;
  });

  private readonly memory = inject(ScrollMemory);
  private readonly scrollBody = viewChild<ElementRef<HTMLElement>>('scrollBody');
  /** the URL of the level shown: the key of its scroll position */
  private levelKey = '';

  constructor() {
    const route = this.route;
    combineLatest([route.paramMap, route.queryParamMap])
      .pipe(takeUntilDestroyed())
      .subscribe(([params, query]) => {
        const sort = MenuBrowserComponent.sortOf(query.get('sort'));
        const levelKey = ScrollMemory.key('plugins/' + (params.get('tag') ?? ''), {
          item: query.get('item'), search: query.get('search'), sort: sort === 'name' ? null : sort
        });
        const next: LevelQuery = { tag: params.get('tag') ?? '', item: query.get('item'), search: query.get('search') };
        this.levelKey = levelKey;
        this.sort.set(sort);
        if (sameLevel(next, this.query())) {
          // only the order changed: the same entries from the top, not read again
          this.restorePosition();
          return;
        }
        this.query.set(next);
        this.filter.set('');
        this.allGenres.set(false);
        this.brokenImages.set(new Set());
      });
    // a level that has come is drawn: its kept position (coming back), else the top
    effect(() => {
      if (this.level()) this.restorePosition();
    });
  }

  /** after the next drawing, the kept position of the level shown */
  private restorePosition(): void {
    const key = this.levelKey;
    setTimeout(() => {
      const body = this.scrollBody()?.nativeElement;
      if (body && key === this.levelKey) body.scrollTop = this.memory.get(key);
    });
  }

  private static sortOf(value: string | null): SortMode {
    return value === 'service' || value === 'bitrate' ? value : 'name';
  }

  /** a new order: in the URL of this level, replacing it (no step of its own for "back") */
  setSort(value: string): void {
    const sort = MenuBrowserComponent.sortOf(value);
    this.router.navigate([], {
      relativeTo: this.route,
      queryParams: { sort: sort === 'name' ? null : sort },
      queryParamsHandling: 'merge',
      replaceUrl: true
    });
  }

  /** the position of the level, kept while it scrolls (the element is gone when the view is left) */
  keepPosition(): void {
    const body = this.scrollBody()?.nativeElement;
    if (this.levelKey && body && !this.loading()) this.memory.save(this.levelKey, body.scrollTop);
  }

  /** the level once more, after it failed */
  reload(): void {
    this.levelResource.reload();
  }

  openTop(): void {
    this.router.navigate(['/menu', this.tag()]);
  }

  /** a folder opens its level, a stream its page with the details (playing: the ▶ button) */
  open(entry: MenuEntry): void {
    if (entry.isaudio || entry.hasitems) {
      this.router.navigate(['/menu', this.tag()], { queryParams: { item: entry.id } });
    }
  }

  /** the words go with the search entry; the ids of what it finds carry them on (as the LMS makes them) */
  search(entry: MenuEntry, words: string): void {
    const trimmed = words.trim();
    if (trimmed) this.router.navigate(['/menu', this.tag()], { queryParams: { item: entry.id, search: trimmed } });
  }

  toFavorites(entry: MenuEntry): void {
    if (entry.url) this.favs.add(entry.name, entry.url, entry.image);
  }

  imageFailed(entry: MenuEntry): void {
    this.brokenImages.update(set => new Set(set).add(entry.id));
  }

  genres(genre: string): string[] {
    return genre.split(',').map(g => g.trim()).filter(Boolean);
  }
}
