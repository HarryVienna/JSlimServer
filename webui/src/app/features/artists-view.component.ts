import { Component, DestroyRef, inject, signal } from '@angular/core';
import { ListStateComponent } from '../core/ui/list-state.component';
import { PlaceholderPipe } from '../core/ui/placeholder';
import { combineLatest } from 'rxjs';
import { I18nService } from '../core/i18n/i18n.service';
import { TPipe } from '../core/i18n/t.pipe';
import { IconComponent } from '../core/ui/icon.component';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router } from '@angular/router';
import { UiStore } from '../core/store/ui.store';
import { ArtistRoleMode, LibraryStore, artistRoleOf, routeId } from '../core/store/library.store';
import { CoverStylePipe } from '../core/ui/format.pipes';
import { VirtualBrowseComponent } from '../core/ui/virtual-browse.component';
import { ArtistItem } from '../core/models/lms.models';
import { ScrollMemory } from '../core/ui/scroll-memory.service';
import { IndexBarComponent } from '../core/ui/index-bar.component';
import { FavoriteButtonComponent } from '../core/ui/favorite-button.component';
import { libraryFavoriteUrl } from '../core/api/lms-mappers';

@Component({
  selector: 'app-artists-view',
  styleUrl: './artists-view.component.scss',
  imports: [ListStateComponent, PlaceholderPipe, VirtualBrowseComponent, TPipe, IconComponent, CoverStylePipe, IndexBarComponent, FavoriteButtonComponent],
  host: { style: 'display: contents' },
  template: `
    @if (detail()) {
     @if (lib.shownArtist(); as artist) {
      <div class="view-page">
        <div class="view-toolbar sticky-head">
          <div class="toolbar-title-group">
            <div class="breadcrumbs">
              <button class="crumb-btn" (click)="ui.back('artists')"><app-icon name="back" class="with-text" />{{ 'artists.alle-interpreten' | t }}</button>
            </div>
          </div>
          <div class="toolbar-controls">
            <div class="view-mode-toggle">
              <button [class.active]="ui.viewMode() === 'list'" (click)="ui.viewMode.set('list')" [title]="'artists.listen-ansicht' | t">
                <app-icon name="list" class="with-text" />{{ 'artists.liste' | t }}
              </button>
              <button [class.active]="ui.viewMode() === 'grid'" (click)="ui.viewMode.set('grid')" [title]="'artists.kachel-ansicht' | t">
                <app-icon name="grid" class="with-text" />{{ 'artists.kacheln' | t }}
              </button>
            </div>
          </div>
        </div>
        <div class="view-scroll-body">
          <div class="artist-hero">
            <div class="artist-avatar-lg" [style.background]="artist.id | placeholder">
              {{ artist.name.slice(0, 2).toUpperCase() }}
            </div>
            <div>
              <span class="eyebrow">
                {{ roleLabel(lib.shownArtistRole()) }}
              </span>
              <h1>{{ artist.name }}</h1>
              <div class="hero-buttons">
                <button class="btn-primary" (click)="lib.playArtist(artist, 'load', lib.shownArtistRole())"><app-icon name="play" class="with-text" />{{ 'artists.alle-abspielen' | t }}</button>
                <button class="btn-secondary" (click)="lib.playArtist(artist, 'insert', lib.shownArtistRole())"><app-icon name="play-next" class="with-text" />{{ 'artists.als-nachstes' | t }}</button>
                <button class="btn-secondary" (click)="lib.playArtist(artist, 'add', lib.shownArtistRole())"><app-icon name="add" class="with-text" />{{ 'artists.zur-queue' | t }}</button>
                <app-favorite-button [url]="artistUrl(artist)" [title]="artist.name" />
              </div>
            </div>
          </div>
          @if (lib.artistStatus() === 'ready') {
            <h2 style="margin-bottom: 1rem;">{{ 'artists.alben-von' | t: { p0: artist.name, p1: lib.artistAlbums().length } }}</h2>
          }
          <!-- the head is known from the list at once; the albums: on their way, failed or none -->
          <app-list-state [status]="lib.artistStatus()" [count]="lib.artistAlbums().length" (retry)="lib.artist.reload()" />

          @if (ui.viewMode() === 'grid') {
            <div class="album-grid">
              @for (album of lib.artistAlbums(); track album.id) {
                <div class="album-card" (click)="lib.openAlbum(album)">
                  <div
                    class="album-art"
                    [style.background]="(album | coverStyle)">
                    <div class="card-action-bar" (click)="$event.stopPropagation()">
                      <button class="card-act-btn primary" (click)="$event.stopPropagation(); lib.playAlbum(album, 'load')" [title]="'artists.sofort-abspielen' | t" [attr.aria-label]="'artists.sofort-abspielen' | t"><app-icon name="play" /></button>
                      <button class="card-act-btn" (click)="$event.stopPropagation(); lib.playAlbum(album, 'insert')" [title]="'artists.als-nachstes' | t" [attr.aria-label]="'artists.als-nachstes' | t"><app-icon name="play-next" /></button>
                      <button class="card-act-btn" (click)="$event.stopPropagation(); lib.playAlbum(album, 'add')" [title]="'artists.ans-ende-der-queue' | t" [attr.aria-label]="'artists.ans-ende-der-queue' | t"><app-icon name="add" /></button>
                    </div>
                  </div>
                  <div class="album-title">{{ album.title }}</div>
                  <div class="album-sub">{{ album.year || '' }}</div>
                </div>
              }
            </div>
          } @else {
            <div class="compact-list">
              @for (album of lib.artistAlbums(); track album.id) {
                <div class="list-row" (click)="lib.openAlbum(album)">
                  <div
                    class="list-cover"
                    [style.background]="(album | coverStyle)"></div>
                  <div class="list-primary">
                    <div class="list-title">{{ album.title }}</div>
                    <div class="list-sub">{{ album.artist }}</div>
                  </div>
                  <span class="list-meta">{{ album.year || '' }}</span>
                  <div class="list-actions" (click)="$event.stopPropagation()">
                    <button class="row-btn" (click)="$event.stopPropagation(); lib.playAlbum(album, 'load')" [title]="'artists.abspielen' | t" [attr.aria-label]="'artists.abspielen' | t"><app-icon name="play" /></button>
                    <button class="row-btn" (click)="$event.stopPropagation(); lib.playAlbum(album, 'insert')" [title]="'artists.als-nachstes' | t" [attr.aria-label]="'artists.als-nachstes' | t"><app-icon name="play-next" /></button>
                    <button class="row-btn" (click)="$event.stopPropagation(); lib.playAlbum(album, 'add')" [title]="'artists.zur-queue-hinzufugen' | t" [attr.aria-label]="'artists.zur-queue-hinzufugen' | t"><app-icon name="add" /></button>
                  </div>
                </div>
              }
            </div>
          }
        </div>
      </div>
     } @else {
      <div class="view-page">
        <app-list-state [status]="lib.artistStatus()" [count]="0" emptyText="list-state.artist-missing" (retry)="lib.artist.reload()" />
      </div>
     }
    } @else {
      <div class="view-page">
        <div class="view-toolbar sticky-head">
          <div class="toolbar-title-group">
            <h1>{{ 'artists.interpreten' | t: { p0: lib.artists().length } }}</h1>
          </div>
          <div class="toolbar-controls">
            <div class="view-mode-toggle">
              <button [class.active]="ui.viewMode() === 'list'" (click)="ui.viewMode.set('list')" [title]="'artists.listen-ansicht' | t"><app-icon name="list" class="with-text" />{{ 'artists.liste' | t }}</button>
              <button [class.active]="ui.viewMode() === 'grid'" (click)="ui.viewMode.set('grid')" [title]="'artists.kachel-ansicht' | t"><app-icon name="grid" class="with-text" />{{ 'artists.kacheln' | t }}</button>
            </div>
          </div>
          <div class="head-filters">
            <div class="sort-pills">
              <button
                [class.active]="lib.artistRole() === 'albumartist'"
                (click)="showRole('albumartist')"
                [title]="'artists.nur-album-interpreten-hauptkunstler' | t">
                {{ 'artists.album-interpreten' | t }}
              </button>
              <button
                [class.active]="lib.artistRole() === 'all'"
                (click)="showRole('all')"
                [title]="'artists.alle-interpreten-inkl-track-interpreten' | t">
                {{ 'artists.alle-interpreten' | t }}
              </button>
              <button
                [class.active]="lib.artistRole() === 'composer'"
                (click)="showRole('composer')"
                [title]="'artists.komponisten-role-id-composer' | t">
                {{ 'artists.komponisten' | t }}
              </button>
              <button
                [class.active]="lib.artistRole() === 'conductor'"
                (click)="showRole('conductor')"
                [title]="'artists.dirigenten-role-id-conductor' | t">
                {{ 'artists.dirigenten' | t }}
              </button>
              <button
                [class.active]="lib.artistRole() === 'band'"
                (click)="showRole('band')"
                [title]="'artists.orchester-ensembles-amp-bands-role' | t">
                {{ 'artists.orchester-bands' | t }}
              </button>
            </div>
          </div>
        </div>

        <div class="browse-split-body">
          <app-list-state [status]="lib.artistsStatus()" [count]="lib.artists().length" emptyText="list-state.no-artists" (retry)="lib.reloadList('artists')" />
          <app-virtual-browse #vb [memoryKey]="listKey()" [items]="lib.artists()" [mode]="ui.viewMode()" [keyOf]="artistKey" [tileMin]="165">
            <ng-template let-ar>
              @if (ui.viewMode() === 'grid') {
                  <div class="artist-card" (click)="lib.openArtist(ar)">
                    <div class="artist-avatar" [style.background]="ar.id | placeholder">
                      {{ ar.name.slice(0, 2).toUpperCase() }}
                    </div>
                    <div class="artist-name">{{ ar.name }}</div>
                    <div class="artist-card-actions" (click)="$event.stopPropagation()">
                      <button class="card-act-btn primary" (click)="$event.stopPropagation(); lib.playArtist(ar, 'load')" [title]="'artists.alle-alben-abspielen' | t" [attr.aria-label]="'artists.alle-alben-abspielen' | t"><app-icon name="play" /></button>
                      <button class="card-act-btn" (click)="$event.stopPropagation(); lib.playArtist(ar, 'insert')" [title]="'artists.als-nachstes' | t" [attr.aria-label]="'artists.als-nachstes' | t"><app-icon name="play-next" /></button>
                      <button class="card-act-btn" (click)="$event.stopPropagation(); lib.playArtist(ar, 'add')" [title]="'artists.zur-queue-hinzufugen' | t" [attr.aria-label]="'artists.zur-queue-hinzufugen' | t"><app-icon name="add" /></button>
                    </div>
                  </div>
              } @else {
                  <div class="list-row" (click)="lib.openArtist(ar)">
                    <div class="list-avatar" [style.background]="ar.id | placeholder">
                      {{ ar.name.slice(0, 2).toUpperCase() }}
                    </div>
                    <div class="list-primary">
                      <div class="list-title">{{ ar.name }}</div>
                    </div>
                    <div class="list-actions" (click)="$event.stopPropagation()">
                      <button class="row-btn" (click)="$event.stopPropagation(); lib.playArtist(ar, 'load')" [title]="'artists.alle-alben-abspielen' | t" [attr.aria-label]="'artists.alle-alben-abspielen' | t"><app-icon name="play" /></button>
                      <button class="row-btn" (click)="$event.stopPropagation(); lib.playArtist(ar, 'insert')" [title]="'artists.als-nachstes' | t" [attr.aria-label]="'artists.als-nachstes' | t"><app-icon name="play-next" /></button>
                      <button class="row-btn" (click)="$event.stopPropagation(); lib.playArtist(ar, 'add')" [title]="'artists.zur-queue-hinzufugen' | t" [attr.aria-label]="'artists.zur-queue-hinzufugen' | t"><app-icon name="add" /></button>
                    </div>
                  </div>
              }
            </ng-template>
          </app-virtual-browse>

          <!-- the jump bar of the letters -->
          @if (lib.artistIndexKeys().length > 1) {
            <app-index-bar [keys]="lib.artistIndexKeys()" [active]="vb.activeKey()" (jump)="vb.jump($event)" />
          }
        </div>
      </div>
    }
  `
})
export class ArtistsViewComponent {
  private i18n = inject(I18nService);
  readonly lib = inject(LibraryStore);
  readonly artistKey = (artist: ArtistItem) => this.lib.artistKey(artist);
  readonly ui = inject(UiStore);

  private router = inject(Router);
  private route = inject(ActivatedRoute);
  /** the place of this list: its URL with the role */
  readonly listKey = signal('');
  /** the URL names one artist (/artists/:id): their page, not the list — also when the server does not know them */
  readonly detail = signal(false);

  constructor() {
    // the URL names the list (/artists?role=…) or one artist (/artists/:id, ?role=… from the search: its albums of
    // that role, else of the role of the list)
    combineLatest([this.route.paramMap, this.route.queryParamMap])
      .pipe(takeUntilDestroyed())
      .subscribe(([params, query]) => {
        const id = routeId(params.get('id'));
        const role = artistRoleOf(query.get('role'));
        this.listKey.set(ScrollMemory.key('artists', { role: role ?? 'albumartist' }));
        this.detail.set(id !== null);
        if (id === null) this.lib.showArtistList(role ?? 'albumartist');
        this.lib.showArtist(id, role);
      });
    // the artist is gone when the page goes (it is not read again after a scan then)
    inject(DestroyRef).onDestroy(() => this.lib.showArtist(null));
  }

  /** another role: a new URL (the list follows it); the default is left out */
  showRole(role: ArtistRoleMode): void {
    this.router.navigate([], {
      relativeTo: this.route,
      queryParams: { role: role === 'albumartist' ? null : role },
      replaceUrl: true
    });
  }

  /** the artist as a favorite: its URL as the LMS makes it */
  artistUrl(artist: ArtistItem): string | undefined {
    return artist.name ? libraryFavoriteUrl('artist', artist.name) : undefined;
  }

  roleLabel(role: string): string {
    switch (role) {
      case 'composer': return this.i18n.t('artists.role-composer');
      case 'conductor': return this.i18n.t('artists.role-conductor');
      case 'band': return this.i18n.t('artists.role-band');
      case 'albumartist': return this.i18n.t('artists.role-albumartist');
      default: return this.i18n.t('artists.role-artist');
    }
  }
}
