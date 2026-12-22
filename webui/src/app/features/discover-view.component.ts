import { Component, OnInit, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { PlaceholderPipe } from '../core/ui/placeholder';
import { TPipe } from '../core/i18n/t.pipe';
import { IconComponent } from '../core/ui/icon.component';
import { UiStore } from '../core/store/ui.store';
import { LibraryStore } from '../core/store/library.store';
import { FavoritesStore } from '../core/store/favorites.store';
import { CoverStylePipe } from '../core/ui/format.pipes';

@Component({
  selector: 'app-discover-view',
  styleUrl: './discover-view.component.scss',
  imports: [PlaceholderPipe, TPipe, IconComponent, CoverStylePipe],
  host: { style: 'display: contents' },
  template: `
    <div class="view-page">
      <div class="view-scroll-body">
        <div class="section-header">
          <h2>{{ 'discover.zufallige-alben-entdecken' | t }}</h2>
          <button class="link-btn" (click)="lib.reloadList('discover')"><app-icon name="random" class="with-text" />{{ 'discover.neu-wurfeln' | t }}</button>
        </div>
        <div class="album-grid">
          @for (album of lib.randomAlbums().slice(0, 8); track album.id) {
            <div class="album-card" (click)="lib.openAlbum(album)">
              <div
                class="album-art"
                [style.background]="(album | coverStyle)">
                <div class="card-action-bar" (click)="$event.stopPropagation()">
                  <button class="card-act-btn primary" (click)="$event.stopPropagation(); lib.playAlbum(album, 'load')" [title]="'discover.sofort-abspielen' | t" [attr.aria-label]="'discover.sofort-abspielen' | t"><app-icon name="play" /></button>
                  <button class="card-act-btn" (click)="$event.stopPropagation(); lib.playAlbum(album, 'insert')" [title]="'discover.als-nachstes' | t" [attr.aria-label]="'discover.als-nachstes' | t"><app-icon name="play-next" /></button>
                  <button class="card-act-btn" (click)="$event.stopPropagation(); lib.playAlbum(album, 'add')" [title]="'discover.ans-ende-der-queue' | t" [attr.aria-label]="'discover.ans-ende-der-queue' | t"><app-icon name="add" /></button>
                </div>
              </div>
              <div class="album-title">{{ album.title }}</div>
              <div class="album-sub">{{ album.artist }}{{ album.year ? ' • ' + album.year : '' }}</div>
            </div>
          }
        </div>

        <div class="section-header" style="margin-top: 2.25rem;">
          <h2>{{ 'discover.neu-hinzugefugte-alben' | t }}</h2>
          <button class="link-btn" (click)="ui.navigate('albums')">{{ 'discover.alle-alben-anzeigen' | t }}<app-icon name="chevron-right" class="after-text" /></button>
        </div>
        <div class="album-grid">
          @for (album of lib.recentAlbums().slice(0, 8); track album.id) {
            <div class="album-card" (click)="lib.openAlbum(album)">
              <div
                class="album-art"
                [style.background]="(album | coverStyle)">
                <div class="card-action-bar" (click)="$event.stopPropagation()">
                  <button class="card-act-btn primary" (click)="$event.stopPropagation(); lib.playAlbum(album, 'load')" [title]="'discover.sofort-abspielen' | t" [attr.aria-label]="'discover.sofort-abspielen' | t"><app-icon name="play" /></button>
                  <button class="card-act-btn" (click)="$event.stopPropagation(); lib.playAlbum(album, 'insert')" [title]="'discover.als-nachstes' | t" [attr.aria-label]="'discover.als-nachstes' | t"><app-icon name="play-next" /></button>
                  <button class="card-act-btn" (click)="$event.stopPropagation(); lib.playAlbum(album, 'add')" [title]="'discover.ans-ende-der-queue' | t" [attr.aria-label]="'discover.ans-ende-der-queue' | t"><app-icon name="add" /></button>
                </div>
              </div>
              <div class="album-title">{{ album.title }}</div>
              <div class="album-sub">{{ album.artist }}{{ album.year ? ' • ' + album.year : '' }}</div>
            </div>
          }
        </div>

        <div class="section-header" style="margin-top: 2.25rem;">
          <h2>{{ 'discover.favoriten' | t }}</h2>
          <button class="link-btn" (click)="ui.navigate('favorites')">{{ 'discover.alle-favoriten' | t }}<app-icon name="chevron-right" class="after-text" /></button>
        </div>
        <div class="favorites-strip">
          @for (fav of favs.favorites(); track fav.id) {
            <div class="fav-card" (click)="fav.type === 'folder' ? openFolder(fav.id) : favs.playFavorite(fav)">
              <!-- the logo of the station as on the favorites page; none, or it does not load: the symbol of its kind -->
              <div class="fav-icon" [style.background]="fav.id | placeholder">
                @if (fav.iconUrl && !brokenIcons().has(fav.iconUrl)) {
                  <img class="fav-logo" [src]="fav.iconUrl" alt="" (error)="iconFailed(fav.iconUrl)" />
                } @else {
                  <app-icon [name]="fav.type === 'radio' ? 'radio' : fav.type === 'folder' ? 'folder' : 'music'" />
                }
              </div>
              <div class="fav-info">
                <div class="fav-title">{{ fav.title }}</div>
                <div class="fav-sub">{{ fav.subtitle }}</div>
              </div>
              <span class="fav-play"><app-icon [name]="fav.type === 'folder' ? 'chevron-right' : 'play'" /></span>
            </div>
          }
        </div>
      </div>
    </div>
  `
})
export class DiscoverViewComponent implements OnInit {
  readonly lib = inject(LibraryStore);
  readonly ui = inject(UiStore);
  readonly favs = inject(FavoritesStore);
  private router = inject(Router);
  /** the logos (by address) that could not be loaded: their cards show the symbol — the id of a card is its place */
  readonly brokenIcons = signal<Set<string>>(new Set());

  iconFailed(url: string): void {
    this.brokenIcons.update(set => new Set(set).add(url));
  }

  ngOnInit(): void {
    this.lib.ensureDiscover();
    this.favs.showFolder('');
  }

  /** a folder of the favorites opens on the favorites page */
  openFolder(id: string): void {
    this.router.navigate(['/favorites'], { queryParams: { folder: id } });
  }
}
