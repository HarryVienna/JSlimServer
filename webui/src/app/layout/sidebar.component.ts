import { Component, OnInit, inject } from '@angular/core';
import { TPipe } from '../core/i18n/t.pipe';
import { IconComponent, IconName, iconOfFile } from '../core/ui/icon.component';
import { Router } from '@angular/router';
import { PluginsStore } from '../core/store/plugins.store';
import { UiStore } from '../core/store/ui.store';
import { PlayerStore } from '../core/store/player.store';
import { LibraryStore } from '../core/store/library.store';

@Component({
  imports: [TPipe, IconComponent],
  selector: 'app-sidebar',
  host: { style: 'display: contents' },
  template: `
    <aside class="sidebar">
      <!-- Top-Left Player Switcher -->
      <div class="sidebar-header">
        <div class="player-switcher-wrap sidebar-player-switcher">
          <button class="player-pill sidebar-player-pill" (click)="ui.playerPopoverOpen.set(!ui.playerPopoverOpen())" [title]="'sidebar.player-wechseln-oder-lautstarke-anpassen' | t">
            <span class="power-dot" [class.on]="player.activePlayer().power === 1" [class.playing]="player.activePlayer().mode === 'play'"></span>
            <div class="player-pill-info">
              <span class="p-name">{{ player.activePlayer().name }}</span>
              <span class="p-model">{{ player.activePlayer().modelname }} • {{ player.activePlayer().volume }}%</span>
            </div>
            <app-icon name="chevron-down" class="chevron" />
          </button>
        </div>
      </div>

      <div class="sidebar-nav-scroll">
        <div class="nav-group">
        <div class="nav-label">{{ 'sidebar.bibliothek' | t }}</div>
        @if (player.scanning()) {
          <div class="scan-hint" role="status"><app-icon name="rescan" class="spin" />{{ 'sidebar.scanning' | t }}</div>
        }
        <button class="nav-item" [class.active]="ui.activeNav() === 'discover'" (click)="ui.navigate('discover')">
          <app-icon name="home" />
          <span>{{ 'sidebar.startseite' | t }}</span>
        </button>
        <button class="nav-item" [class.active]="ui.activeNav() === 'search'" (click)="ui.navigate('search')">
          <app-icon name="search" />
          <span>{{ 'sidebar.suche' | t }}</span>
        </button>
        <button class="nav-item" [class.active]="ui.activeNav() === 'albums'" (click)="ui.navigate('albums')">
          <app-icon name="album" />
          <span>{{ 'sidebar.alben' | t }}</span>
          @if (lib.albumCount() !== null) {
            <span class="count">{{ lib.albumCount() }}</span>
          }
        </button>
        <button class="nav-item" [class.active]="ui.activeNav() === 'artists'" (click)="ui.navigate('artists')">
          <app-icon name="artists" />
          <span>{{ 'sidebar.interpreten' | t }}</span>
          @if (lib.artistCount() !== null) {
            <span class="count">{{ lib.artistCount() }}</span>
          }
        </button>
        <button class="nav-item" [class.active]="ui.activeNav() === 'playlists'" (click)="ui.navigate('playlists')">
          <app-icon name="playlist" />
          <span>{{ 'sidebar.playlists' | t }}</span>
          @if (lib.playlistCount() !== null) {
            <span class="count">{{ lib.playlistCount() }}</span>
          }
        </button>
        <button class="nav-item" [class.active]="ui.activeNav() === 'favorites'" (click)="ui.navigate('favorites')">
          <app-icon name="favorite" />
          <span>{{ 'sidebar.favoriten' | t }}</span>
        </button>
        <button class="nav-item" [class.active]="ui.activeNav() === 'randommix'" (click)="ui.navigate('randommix')">
          <app-icon name="shuffle" />
          <span>{{ 'sidebar.random-mix' | t }}</span>
        </button>
        <button class="nav-item" [class.active]="ui.activeNav() === 'folders'" (click)="ui.navigate('folders')">
          <app-icon name="folder" />
          <span>{{ 'sidebar.musikordner' | t }}</span>
        </button>
      </div>

      <div class="nav-group">
        <div class="nav-label">{{ 'sidebar.funktionen-amp-plugins' | t }}</div>
        <button class="nav-item" [class.active]="ui.activeNav() === 'alarms'" (click)="ui.navigate('alarms')">
          <app-icon name="alarm" />
          <span>{{ 'sidebar.wecker-amp-sleep' | t }}</span>
        </button>
        @for (menu of plugins.menus(); track menu.tag) {
          <button class="nav-item" [class.active]="ui.activePluginMenu() === menu.tag" (click)="openMenu(menu.tag)">
            <app-icon [name]="menuIcon(menu)" />
            <span>{{ menu.title }}</span>
          </button>
        }
      </div>

        <div class="nav-group sidebar-footer">
          <div class="nav-label">{{ 'sidebar.system' | t }}</div>
          @if (plugins.isActive('monitor')) {
            <button class="nav-item" [class.active]="ui.activeNav() === 'monitor'" (click)="ui.navigate('monitor')">
              <app-icon name="activity" />
              <span>{{ 'sidebar.auslastung' | t }}</span>
            </button>
          }
          <div class="nav-row">
            <button class="nav-item" [class.active]="ui.activeNav() === 'settings'" (click)="ui.navigate('settings')">
              <app-icon name="settings" />
              <span>{{ 'sidebar.einstellungen' | t }}</span>
            </button>
            <button class="nav-icon-btn" (click)="ui.toggleTheme()" [title]="'sidebar.theme' | t" [attr.aria-label]="'sidebar.theme' | t">
              <app-icon [name]="ui.theme() === 'dark' ? 'theme-light' : 'theme-dark'" />
            </button>
          </div>
        </div>
      </div>
    </aside>
  `
})
export class SidebarComponent implements OnInit {
  /** the icon of a plugin menu: the one of the set its icon file names (radio.png → radio), else the plugin icon */
  menuIcon(menu: { icon?: string }): IconName {
    return iconOfFile(menu.icon) ?? 'plugin';
  }

  readonly plugins = inject(PluginsStore);
  private router = inject(Router);

  ngOnInit(): void {
    this.lib.ensureCounts();
  }

  /** like every entry of the side bar: the drawer closes (phone) */
  openMenu(tag: string): void {
    this.ui.closeDrawers();
    this.router.navigate(['/menu', tag]);
  }

  readonly player = inject(PlayerStore);
  readonly lib = inject(LibraryStore);
  readonly ui = inject(UiStore);
}
