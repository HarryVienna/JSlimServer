import { Component, DestroyRef, computed, inject } from '@angular/core';
import { ListStateComponent } from '../core/ui/list-state.component';
import { AlbumItem, ContributorRef } from '../core/models/lms.models';
import { TPipe } from '../core/i18n/t.pipe';
import { IconComponent } from '../core/ui/icon.component';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute } from '@angular/router';
import { UiStore } from '../core/store/ui.store';
import { LibraryStore, routeId } from '../core/store/library.store';
import { CoverStylePipe, DurationPipe } from '../core/ui/format.pipes';
import { FavoriteButtonComponent } from '../core/ui/favorite-button.component';
import { libraryFavoriteUrl } from '../core/api/lms-mappers';

@Component({
  selector: 'app-album-detail-view',
  styleUrl: './album-detail-view.component.scss',
  imports: [ListStateComponent, TPipe, IconComponent, CoverStylePipe, DurationPipe, FavoriteButtonComponent],
  host: { style: 'display: contents' },
  template: `
    @if (lib.shownAlbum(); as album) {
      <div class="view-page">
        <div class="view-toolbar sticky-head">
          <div class="toolbar-title-group">
            <div class="breadcrumbs">
              <button class="crumb-btn" (click)="ui.back('albums')"><app-icon name="back" class="with-text" />{{ 'album-detail.alle-alben' | t }}</button>
            </div>
          </div>
        </div>

        <div class="view-scroll-body">
          <div class="album-hero">
            <div
              class="album-hero-cover"
              [style.background]="(album | coverStyle)">
              @if (album.compilation) {
                <span class="format-pill">{{ 'album-detail.compilation' | t }}</span>
              }
            </div>
            <div class="album-hero-meta">
              <span class="eyebrow">
                {{ 'album-detail.album' | t: { p0: album.year || '—', p1: album.genre || ('album-detail.genre-music' | t) } }}
              </span>
              <h1>{{ album.title }}</h1>
              <p class="artist-link">
                @if (albumArtists().length) {
                  @for (ar of albumArtists(); track ar.id; let last = $last) {
                    <button type="button" class="inline-artist-link" (click)="lib.openArtist(ar, 'all')">{{ ar.name }}</button>@if (!last) {, }
                  }
                } @else {
                  {{ album.artist }}
                }
              </p>

              <!-- Classical Contributors summary if present on the album tracks -->
              @if (albumComposer(); as comp) {
                <div class="classical-meta-line">
                  <span class="badge-lbl">{{ 'album-detail.komponist' | t }}</span>
                  @if (comp.refs.length) {
                    @for (c of comp.refs; track c.id; let last = $last) {
                      <strong><button type="button" class="inline-artist-link" (click)="lib.openArtist(c, 'composer')">{{ c.name }}</button></strong>@if (!last) {, }
                    }
                  } @else {
                    <strong>{{ comp.text }}</strong>
                  }
                </div>
              }
              @if (albumConductor(); as cond) {
                <div class="classical-meta-line">
                  <span class="badge-lbl">{{ 'album-detail.dirigent' | t }}</span>
                  @if (cond.refs.length) {
                    @for (c of cond.refs; track c.id; let last = $last) {
                      <strong><button type="button" class="inline-artist-link" (click)="lib.openArtist(c, 'conductor')">{{ c.name }}</button></strong>@if (!last) {, }
                    }
                  } @else {
                    <strong>{{ cond.text }}</strong>
                  }
                </div>
              }
              @if (albumBand(); as band) {
                <div class="classical-meta-line">
                  <span class="badge-lbl">{{ 'album-detail.orchester-ensemble' | t }}</span>
                  @if (band.refs.length) {
                    @for (c of band.refs; track c.id; let last = $last) {
                      <strong><button type="button" class="inline-artist-link" (click)="lib.openArtist(c, 'band')">{{ c.name }}</button></strong>@if (!last) {, }
                    }
                  } @else {
                    <strong>{{ band.text }}</strong>
                  }
                </div>
              }

              @if (lib.albumStatus() === 'ready') {
                <div class="hero-stats">
                  <span>{{ 'album-detail.titel' | t: { p0: lib.albumTracks().length } }}</span>
                </div>
              }
              <div class="hero-buttons">
                <button class="btn-primary" (click)="lib.playAlbum(album, 'load')">
                  <app-icon name="play" class="with-text" />{{ 'album-detail.abspielen' | t }}
                </button>
                <button class="btn-secondary" (click)="lib.playAlbum(album, 'insert')">
                  <app-icon name="play-next" class="with-text" />{{ 'album-detail.als-nachstes' | t }}
                </button>
                <button class="btn-secondary" (click)="lib.playAlbum(album, 'add')">
                  <app-icon name="add" class="with-text" />{{ 'album-detail.zur-queue' | t }}
                </button>
                <app-favorite-button [url]="albumUrl(album)" [title]="album.title" />
              </div>
            </div>
          </div>

          <div class="track-table">
            @for (t of lib.albumTracks(); track t.id; let idx = $index) {
              <div class="track-row" (click)="$event.stopPropagation(); lib.playTrack(t, 'load', idx)">
                <span class="t-num">{{ t.tracknum ?? idx + 1 }}</span>
                <div class="t-main">
                  <div class="t-title">{{ t.title }}</div>
                  <div class="t-artist">
                    @if (t.artists?.length) {
                      @for (ar of t.artists!; track ar.id; let last = $last) {
                        <button type="button" class="inline-artist-link" (click)="$event.stopPropagation(); lib.openArtist(ar, 'all')">{{ ar.name }}</button>@if (!last) {, }
                      }
                    } @else {
                      {{ t.artist }}
                    }
                    @if (t.composer && t.composer !== t.artist) {
                      <span class="t-classical-sub">{{ 'album-detail.komponist-2' | t: { p0: t.composer } }}</span>
                    }
                    @if (t.conductor) {
                      <span class="t-classical-sub">{{ 'album-detail.dir' | t: { p0: t.conductor } }}</span>
                    }
                  </div>
                </div>
                @if (t.contentType) {
                  <span class="t-tech-pill">{{ t.contentType }}</span>
                }
                <span class="t-dur">{{ (t.duration | duration) }}</span>
                <div class="t-actions" (click)="$event.stopPropagation()">
                  <button class="row-btn" (click)="$event.stopPropagation(); ui.openTrackDetails(t)" [title]="'album-detail.technische-details-amp-tags-anzeigen' | t" [attr.aria-label]="'album-detail.technische-details-amp-tags-anzeigen' | t"><app-icon name="info" /></button>
                  <button class="row-btn" (click)="lib.playTrack(t, 'insert')" [title]="'album-detail.als-nachstes-abspielen' | t" [attr.aria-label]="'album-detail.als-nachstes-abspielen' | t"><app-icon name="play-next" /></button>
                  <button class="row-btn" (click)="lib.playTrack(t, 'add')" [title]="'album-detail.ans-ende-der-queue-hangen' | t" [attr.aria-label]="'album-detail.ans-ende-der-queue-hangen' | t"><app-icon name="add" /></button>
                </div>
              </div>
            }
          </div>
          <!-- the head is known from a list at once; the tracks: on their way, failed or none -->
          <app-list-state [status]="lib.albumStatus()" [count]="lib.albumTracks().length" (retry)="lib.album.reload()" />
        </div>
      </div>
    } @else {
      <div class="view-page">
        <app-list-state [status]="lib.albumStatus()" [count]="0" emptyText="list-state.album-missing" (retry)="lib.album.reload()" />
      </div>
    }
  `
})
export class AlbumDetailViewComponent {
  /** the album as a favorite: its URL as the LMS makes it */
  albumUrl(album: AlbumItem): string | undefined {
    return album.title ? libraryFavoriteUrl('album', album.title) : undefined;
  }

  readonly lib = inject(LibraryStore);
  readonly ui = inject(UiStore);

  constructor() {
    // the album of the URL; gone when the page goes (it is not read again after a scan then)
    inject(ActivatedRoute).paramMap.pipe(takeUntilDestroyed())
      .subscribe(params => this.lib.showAlbum(routeId(params.get('id'))));
    inject(DestroyRef).onDestroy(() => this.lib.showAlbum(null));
  }

  /** the album artists as clickable links when the server supplied their IDs */
  readonly albumArtists = computed<ContributorRef[]>(() => {
    const a = this.lib.shownAlbum();
    if (!a) return [];
    if (a.artists?.length) return a.artists;
    return a.artistId ? [{ id: a.artistId, name: a.artist }] : [];
  });

  /** the classical contributors of the album, as its tracks name them */
  readonly albumComposer = computed(() => {
    const t = this.lib.albumTracks().find(x => !!x.composer);
    return t?.composer ? { text: t.composer, refs: t.composers ?? [] } : null;
  });
  readonly albumConductor = computed(() => {
    const t = this.lib.albumTracks().find(x => !!x.conductor);
    return t?.conductor ? { text: t.conductor, refs: t.conductors ?? [] } : null;
  });
  readonly albumBand = computed(() => {
    const t = this.lib.albumTracks().find(x => !!x.band);
    return t?.band ? { text: t.band, refs: t.bands ?? [] } : null;
  });
}
