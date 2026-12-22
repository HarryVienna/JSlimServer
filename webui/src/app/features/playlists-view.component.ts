import { Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { ListStateComponent } from '../core/ui/list-state.component';
import { TPipe } from '../core/i18n/t.pipe';
import { IconComponent } from '../core/ui/icon.component';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute } from '@angular/router';
import { UiStore } from '../core/store/ui.store';
import { LibraryStore, routeId } from '../core/store/library.store';
import { DurationPipe } from '../core/ui/format.pipes';
import { FavoriteButtonComponent } from '../core/ui/favorite-button.component';

@Component({
  selector: 'app-playlists-view',
  imports: [ListStateComponent, TPipe, IconComponent, DurationPipe, FavoriteButtonComponent],
  host: { style: 'display: contents' },
  template: `
    @if (detail()) {
     @if (lib.shownPlaylist(); as pl) {
      <div class="view-page">
        <div class="view-toolbar sticky-head">
          <div class="toolbar-title-group">
            <div class="breadcrumbs">
              <button class="crumb-btn" (click)="ui.back('playlists')"><app-icon name="back" class="with-text" />{{ 'playlists.alle-playlists' | t }}</button>
            </div>
          </div>
        </div>
        <div class="view-scroll-body">
          <div class="album-hero">
            <div class="album-hero-cover" style="background: linear-gradient(135deg, #10b981, #047857); display: flex; align-items: center; justify-content: center; font-size: 3rem; color: #fff;">
              <app-icon name="playlist" />
            </div>
            <div class="album-hero-meta">
              <span class="eyebrow">{{ 'playlists.wiedergabeliste' | t }}</span>
              <h1>{{ pl.title }}</h1>
              @if (lib.playlistStatus() === 'ready') {
                <div class="hero-stats">
                  <span>{{ 'playlists.titel' | t: { p0: lib.playlistTracks().length } }}</span>
                </div>
              }
              <div class="hero-buttons">
                <button class="btn-primary" (click)="lib.playPlaylist(pl, 'load')"><app-icon name="play" class="with-text" />{{ 'playlists.abspielen' | t }}</button>
                <button class="btn-secondary" (click)="lib.playPlaylist(pl, 'insert')"><app-icon name="play-next" class="with-text" />{{ 'playlists.als-nachstes' | t }}</button>
                <button class="btn-secondary" (click)="lib.playPlaylist(pl, 'add')"><app-icon name="add" class="with-text" />{{ 'playlists.zur-queue' | t }}</button>
                <app-favorite-button [url]="pl.url" [title]="pl.title" />
              </div>
            </div>
          </div>

          <div class="track-table">
            @for (t of lib.playlistTracks(); track $index; let idx = $index) {
              <div class="track-row" (click)="$event.stopPropagation(); lib.playPlaylist(pl, 'load', idx)">
                <span class="t-num">{{ idx + 1 }}</span>
                <div class="t-main">
                  <div class="t-title">{{ t.title }}</div>
                  <div class="t-artist">{{ t.artist }} — {{ t.album }}</div>
                </div>
                @if (t.contentType) {
                  <span class="t-tech-pill">{{ t.contentType }}</span>
                }
                <span class="t-dur">{{ (t.duration | duration) }}</span>
                <div class="t-actions" (click)="$event.stopPropagation()">
                  <button class="row-btn" (click)="$event.stopPropagation(); ui.openTrackDetails(t)" [title]="'playlists.details' | t" [attr.aria-label]="'playlists.details' | t"><app-icon name="info" /></button>
                  <button class="row-btn" (click)="lib.playTrack(t, 'insert')" [title]="'playlists.als-nachstes' | t" [attr.aria-label]="'playlists.als-nachstes' | t"><app-icon name="play-next" /></button>
                  <button class="row-btn" (click)="lib.playTrack(t, 'add')" [title]="'playlists.zur-queue' | t" [attr.aria-label]="'playlists.zur-queue' | t"><app-icon name="add" /></button>
                </div>
              </div>
            }
          </div>
          <!-- the tracks: on their way, failed or none -->
          <app-list-state [status]="lib.playlistStatus()" [count]="lib.playlistTracks().length" (retry)="lib.playlist.reload()" />
        </div>
      </div>
     } @else {
      <div class="view-page">
        <app-list-state [status]="lib.playlistStatus()" [count]="0" emptyText="list-state.playlist-missing" (retry)="lib.playlist.reload()" />
      </div>
     }
    } @else {
      <div class="view-page">
        <div class="view-toolbar sticky-head">
          <div>
            <h1>{{ 'playlists.playlists' | t: { p0: lib.playlists().length } }}</h1>
            <p class="view-subtitle">{{ 'playlists.gespeicherte-wiedergabelisten-m3u-aus-de' | t }}</p>
          </div>
        </div>

        <div class="view-scroll-body">
          <div class="compact-list">
            @for (pl of lib.playlists(); track pl.id) {
              <div class="list-row" (click)="lib.openPlaylist(pl)">
                <div class="list-avatar" style="background: linear-gradient(135deg, #10b981, #047857);"><app-icon name="playlist" /></div>
                <div class="list-primary">
                  <div class="list-title">{{ pl.title }}</div>
                  <div class="list-sub">{{ pl.url || ('playlists.local-playlist' | t) }}</div>
                </div>
                <div class="list-actions" (click)="$event.stopPropagation()">
                  <button class="row-btn" (click)="$event.stopPropagation(); lib.playPlaylist(pl, 'load')" [title]="'playlists.playlist-abspielen' | t" [attr.aria-label]="'playlists.playlist-abspielen' | t"><app-icon name="play" /></button>
                  <button class="row-btn" (click)="$event.stopPropagation(); lib.playPlaylist(pl, 'add')" [title]="'playlists.zur-queue-hinzufugen' | t" [attr.aria-label]="'playlists.zur-queue-hinzufugen' | t"><app-icon name="add" /></button>
                  <button class="row-btn" (click)="$event.stopPropagation(); lib.deletePlaylist(pl)" [title]="'playlists.playlist-loschen' | t" style="color: var(--danger);" [attr.aria-label]="'playlists.playlist-loschen' | t"><app-icon name="delete" /></button>
                </div>
              </div>
            }
          </div>
          <!-- the list: on its way, failed or none saved -->
          <app-list-state [status]="lib.playlistsStatus()" [count]="lib.playlists().length" emptyText="list-state.no-playlists" (retry)="lib.reloadList('playlists')" />
        </div>
      </div>
    }
  `
})
export class PlaylistsViewComponent implements OnInit {
  readonly lib = inject(LibraryStore);
  readonly ui = inject(UiStore);
  /** the URL names one playlist (/playlists/:id): its page, not the list — also when the server does not know it */
  readonly detail = signal(false);

  constructor() {
    inject(ActivatedRoute)
      .paramMap.pipe(takeUntilDestroyed())
      .subscribe(params => {
        const id = routeId(params.get('id'));
        this.detail.set(id !== null);
        this.lib.showPlaylist(id);
      });
    // the playlist is gone when the page goes (it is not read again after a scan then)
    inject(DestroyRef).onDestroy(() => this.lib.showPlaylist(null));
  }

  ngOnInit(): void {
    this.lib.showPlaylistList();
  }
}
