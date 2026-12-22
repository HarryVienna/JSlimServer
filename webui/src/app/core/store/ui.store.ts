import { Injectable, inject, signal } from '@angular/core';
import { I18nService } from '../i18n/i18n.service';
import { toSignal } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router } from '@angular/router';
import { filter, map } from 'rxjs';
import { LmsApiService } from '../api/lms-api.service';
import { TrackItem } from '../models/lms.models';
import { ToastService } from '../toast.service';
import { LibraryStore } from './library.store';
import { PlayerStore } from './player.store';
import { NavSection, sectionOf, urlSegments } from './route-section';

export type { NavSection } from './route-section';

const THEME_STORAGE_KEY = 'jslimserver_theme';

/**
 * The state of the shell, nothing of the music: theme, the section of the route, what is open (queue, now playing,
 * popovers, the dialogs of the queue and the track details) and the list or grid view. The music lives in its stores
 * (PlayerStore, LibraryStore, FavoritesStore, AlarmsStore, SettingsStore, PluginsStore).
 */
@Injectable({ providedIn: 'root' })
export class UiStore {
  private i18n = inject(I18nService);
  private api = inject(LmsApiService);
  private router = inject(Router);
  private player = inject(PlayerStore);
  private library = inject(LibraryStore);
  private toast = inject(ToastService);

  readonly theme = signal<'dark' | 'light'>(readStoredTheme());
  readonly viewMode = signal<'grid' | 'list'>('list');

  /** the breakpoint of the layout (as in the styles): below it the queue lies over the view */
  static readonly WIDE = 1200;

  /** the queue: open by default only where it has a column of its own */
  readonly queueOpen = signal<boolean>(typeof window === 'undefined' || window.innerWidth >= UiStore.WIDE);
  /** the side bar as a drawer (phone: "More") */
  readonly sidebarOpen = signal<boolean>(false);

  /** closes what lies over the view (the backdrop, a navigation) */
  closeDrawers(): void {
    this.sidebarOpen.set(false);
    if (typeof window !== 'undefined' && window.innerWidth < UiStore.WIDE) this.queueOpen.set(false);
  }
  readonly nowPlayingExpanded = signal<boolean>(false);
  readonly playerPopoverOpen = signal<boolean>(false);
  readonly sleepPopoverOpen = signal<boolean>(false);
  readonly savePlaylistModalOpen = signal<boolean>(false);
  readonly savePlaylistName = signal<string>('');
  readonly inspectedTrack = signal<TrackItem | null>(null);

  /** the section of the current route, for the navigation */
  readonly activeNav = toSignal(
    this.router.events.pipe(
      filter((e): e is NavigationEnd => e instanceof NavigationEnd),
      map(e => sectionOf(e.urlAfterRedirects))
    ),
    { initialValue: sectionOf(this.router.url) }
  );

  /** the tag of the plugin menu of the route (/menu/<tag>), else null */
  readonly activePluginMenu = toSignal(
    this.router.events.pipe(
      filter((e): e is NavigationEnd => e instanceof NavigationEnd),
      map(e => pluginMenuOf(e.urlAfterRedirects))
    ),
    { initialValue: pluginMenuOf(this.router.url) }
  );

  /** the theme; App puts it on the page (data-theme of <html>) */
  toggleTheme(): void {
    const next = this.theme() === 'dark' ? 'light' : 'dark';
    this.theme.set(next);
    try {
      localStorage.setItem(THEME_STORAGE_KEY, next);
    } catch {
      // the theme lasts for this visit
    }
  }

  navigate(section: NavSection): void {
    this.closeDrawers();
    this.router.navigate(['/', section]);
  }

  /** back where the user came from; opened by a link, to the section */
  back(fallback: NavSection): void {
    const navigationId = (history.state as { navigationId?: number } | null)?.navigationId ?? 1;
    if (navigationId > 1) history.back();
    else this.navigate(fallback);
  }

  selectPlayer(playerId: string): void {
    this.player.selectPlayer(playerId);
    this.playerPopoverOpen.set(false);
  }

  setSleepTimer(minutes: number): void {
    this.player.setSleepTimer(minutes);
    this.sleepPopoverOpen.set(false);
  }

  openTrackDetails(track: TrackItem | null): void {
    if (!track) return;
    this.inspectedTrack.set(track);
    if (track.id > 0 && !track.bitrate) {
      this.api.getTrackDetails(track.id).subscribe({
        next: detailed => {
          if (detailed && this.inspectedTrack()?.id === track.id) this.inspectedTrack.set(detailed);
        },
        error: () => {}
      });
    }
  }

  openCurrentAlbum(): void {
    const cur = this.player.currentTrack();
    if (!cur || cur.albumId <= 0) return;
    this.nowPlayingExpanded.set(false);
    this.library.openAlbum({ id: cur.albumId });
  }

  openSaveQueueModal(): void {
    this.savePlaylistName.set(this.i18n.t('msg.mix-of', { p0: new Date().toLocaleDateString(this.i18n.t('common.locale')) }));
    this.savePlaylistModalOpen.set(true);
  }

  confirmSaveQueue(): void {
    const title = this.savePlaylistName().trim();
    if (!title) return;
    this.player.saveQueueAsPlaylist(title, () => {
      this.savePlaylistModalOpen.set(false);
      this.library.playlistsChanged();
      this.toast.show(this.i18n.t('msg.queue-saved', { p0: title }));
    });
  }
}

function pluginMenuOf(url: string): string | null {
  const parts = urlSegments(url);
  return parts[0] === 'menu' && parts[1] ? decodeURIComponent(parts[1]) : null;
}

function readStoredTheme(): 'dark' | 'light' {
  try {
    return localStorage.getItem(THEME_STORAGE_KEY) === 'light' ? 'light' : 'dark';
  } catch {
    return 'dark';
  }
}
