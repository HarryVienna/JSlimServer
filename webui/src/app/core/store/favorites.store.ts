import { Injectable, computed, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { mapFavorite } from '../api/lms-mappers';
import { FeedAnswer } from '../api/lms-raw';
import { I18nService } from '../i18n/i18n.service';
import { LmsApiService } from '../api/lms-api.service';
import { FavoriteStation } from '../models/lms.models';
import { ToastService } from '../toast.service';
import { PlayerStore } from './player.store';
import { Latest } from './latest';

/** a folder of the favorites: its path ('' the top level, '2', '2.0' …) and its title */
export interface FavoriteFolder {
  id: string;
  title: string;
  /** how deep it lies: 0 the top level */
  depth: number;
}

/** what a favorite of the library plays as (LMS favorites add type:): a track or stream, or a list of tracks */
export type FavoriteType = 'audio' | 'playlist';

/**
 * An index past the end of any folder: the server puts a favorite there at the end (Favorites.slot — an index not in
 * the folder is "after the last one")
 */
const END = 9999;

/** the path of a place in a folder: '' + 3 → '3', '2' + 3 → '2.3' */
function inFolder(folder: string, index: number): string {
  return folder ? `${folder}.${index}` : String(index);
}

/**
 * Where a card ends up when it is put before the entry at `insertAt` (counted with the card still in the list; the
 * length of the list = at the end): its index after it is taken out and put in again, as favorites move to_id: counts
 */
export function dropIndex(from: number, insertAt: number): number {
  return insertAt > from ? insertAt - 1 : insertAt;
}

/** the folder a favorite lies in: '2.0.1' → '2.0', '3' → '' */
export function parentOf(id: string): string {
  const dot = id.lastIndexOf('.');
  return dot < 0 ? '' : id.slice(0, dot);
}

/**
 * The favorites (favorites items|add|addlevel|rename|delete|move|exists|playlist play): the folder that is open, its
 * entries, the dialog to add or edit one, the heart of an album, artist, playlist or track. Favorites can lie in
 * folders (the LMS's outlines); the id of a favorite is its path ('2.0' — the first entry of the third).
 */
@Injectable({ providedIn: 'root' })
export class FavoritesStore {
  private i18n = inject(I18nService);
  private api = inject(LmsApiService);
  private player = inject(PlayerStore);
  private toast = inject(ToastService);

  /** the entries of the open folder */
  readonly favorites = signal<FavoriteStation[]>([]);
  /** the open folder: '' the top level */
  readonly folder = signal<string>('');
  /** the titles of the folders seen so far, by path (the breadcrumbs) */
  private readonly titles = signal<Record<string, string>>({});

  /** the way from the top level to the open folder, for the breadcrumbs */
  readonly trail = computed<FavoriteFolder[]>(() => {
    const folder = this.folder();
    if (!folder) return [];
    const parts = folder.split('.');
    return parts.map((_, i) => {
      const id = parts.slice(0, i + 1).join('.');
      return { id, title: this.titles()[id] ?? '…', depth: i + 1 };
    });
  });

  // the dialog to add or edit a favorite or a folder
  readonly addFavoriteModalOpen = signal<boolean>(false);
  readonly editingFavorite = signal<FavoriteStation | null>(null);
  readonly newFavoriteTitle = signal<string>('');
  readonly newFavoriteUrl = signal<string>('');
  /** the folder the favorite of the dialog goes to (or stays in) */
  readonly newFavoriteFolder = signal<string>('');
  /** the dialog makes a folder (title only) */
  readonly newIsFolder = signal<boolean>(false);
  /** all folders, for the field "folder" of the dialog */
  readonly allFolders = signal<FavoriteFolder[]>([]);
  /** a folder to delete, waiting for yes or no */
  readonly confirmDelete = signal<FavoriteStation | null>(null);
  /** the newest read of the open folder: that of a folder left, or an older one of the same, is dropped */
  private readonly latest = new Latest<'folder'>();

  /** the favorites of a folder ('' the top level), as its URL names it */
  showFolder(folder: string): void {
    if (folder !== this.folder()) this.favorites.set([]);
    this.folder.set(folder);
    this.load();
    this.learnTitles(folder);
  }

  /** the entries of the open folder, read again */
  load(): void {
    const folder = this.folder();
    const cmd = ['favorites', 'items', 0, 500, 'want_url:1'];
    if (folder) cmd.push(`item_id:${folder}`);
    this.latest.ask('folder', this.api.request<FeedAnswer>('', cmd)).subscribe({
      next: res => {
        const entries = this.entries(res);
        this.favorites.set(entries);
        this.remember(entries);
        if (folder && res?.title) this.titles.update(t => ({ ...t, [folder]: String(res.title) }));
      },
      error: () => {}
    });
  }

  private entries(res: FeedAnswer | null | undefined): FavoriteStation[] {
    return (res?.loop_loop ?? []).map((item, i) => mapFavorite(item, i, (k, p) => this.i18n.t(k, p)));
  }

  /** the titles of the folders among these entries */
  private remember(entries: FavoriteStation[]): void {
    const found = Object.fromEntries(entries.filter(e => e.type === 'folder').map(e => [e.id, e.title]));
    if (Object.keys(found).length) this.titles.update(t => ({ ...t, ...found }));
  }

  /** opened by a link: the levels above the folder are read for the titles of the breadcrumbs */
  private learnTitles(folder: string): void {
    if (!folder) return;
    const parts = folder.split('.');
    for (let i = 1; i <= parts.length; i++) {
      const id = parts.slice(0, i).join('.');
      if (this.titles()[id]) continue;
      const parent = parentOf(id);
      const cmd = ['favorites', 'items', 0, 500];
      if (parent) cmd.push(`item_id:${parent}`);
      this.api.request<FeedAnswer>('', cmd).subscribe({ next: res => this.remember(this.entries(res)), error: () => {} });
    }
  }

  /**
   * A favorite to another place of the open folder (drag and drop): the list is in its new order at once, the
   * server takes it out and puts it in at the new place (LMS favorites move from_id: to_id:, paths). Then the list is
   * read again: the ids of the favorites are their places. Failed: the old order.
   */
  move(from: number, to: number): void {
    const before = this.favorites();
    if (from === to || !before[from] || to < 0 || to >= before.length) return;
    // as the CDK's moveItemInArray (not imported here: the store is in the bundle of the start, drag and drop not)
    const after = [...before];
    after.splice(to, 0, ...after.splice(from, 1));
    this.favorites.set(after);
    this.send(['favorites', 'move', `from_id:${before[from].id}`, `to_id:${inFolder(this.folder(), to)}`], before);
  }

  /** a favorite or folder into a folder, at its end ('' the top level) — dropped on a folder or a breadcrumb, or
   *  chosen in the dialog */
  moveTo(fav: FavoriteStation, folder: string): void {
    if (parentOf(fav.id) === folder || folder === fav.id || folder.startsWith(fav.id + '.')) return;
    const before = this.favorites();
    if (parentOf(fav.id) === this.folder()) this.favorites.set(before.filter(f => f.id !== fav.id));
    this.send(['favorites', 'move', `from_id:${fav.id}`, `to_id:${inFolder(folder, END)}`], before,
      this.i18n.t('msg.favorite-moved', { p0: fav.title, p1: this.folderTitle(folder) }));
  }

  /** a command that changes the favorites; then the open folder anew, or back to before with a message */
  private send(cmd: (string | number)[], before: FavoriteStation[], done?: string): void {
    this.api.request('', cmd).subscribe({
      next: () => {
        this.load();
        if (done) this.toast.show(done);
      },
      error: () => {
        this.favorites.set(before);
        this.toast.show(this.i18n.t('msg.favorite-not-moved'));
      }
    });
  }

  private folderTitle(folder: string): string {
    return folder ? (this.titles()[folder] ?? folder) : this.i18n.t('favorites.top-level');
  }

  /** all folders, the top level first, each followed by its own (for the field "folder" of the dialog) */
  async loadFolders(): Promise<void> {
    const found: FavoriteFolder[] = [{ id: '', title: this.i18n.t('favorites.top-level'), depth: 0 }];
    const walk = async (folder: string, depth: number): Promise<void> => {
      const cmd = ['favorites', 'items', 0, 500];
      if (folder) cmd.push(`item_id:${folder}`);
      const res = await firstValueFrom(this.api.request<FeedAnswer>('', cmd));
      const entries = this.entries(res);
      this.remember(entries);
      for (const e of entries.filter(e => e.type === 'folder')) {
        found.push({ id: e.id, title: e.title, depth });
        await walk(e.id, depth + 1);
      }
    };
    try {
      await walk('', 1);
    } catch {
      // the folders known so far
    }
    this.allFolders.set(found);
  }

  playFavorite(fav: FavoriteStation): void {
    const pid = this.player.activePlayer().playerid;
    if (!pid) {
      this.toast.show(this.i18n.t('msg.no-active-player'));
      return;
    }
    // the server plays every kind of favorite (radio, Radio Browser, db: album/artist, track, saved playlist,
    // folder); no playing of the URL instead, which would differ from the favorite
    this.api.request(pid, ['favorites', 'playlist', 'play', `item_id:${fav.id}`]).subscribe({
      next: () => this.toast.show(this.i18n.t('msg.playing', { p0: fav.title })),
      error: () => this.toast.show(this.i18n.t('msg.not-played'))
    });
  }

  /** a station of a radio directory as a favorite, with its icon (LMS: favorites add … icon:) — at the top level */
  add(title: string, url: string, icon?: string): void {
    const cmd = ['favorites', 'add', `title:${title}`, `url:${url}`];
    if (icon) cmd.push(`icon:${icon}`);
    this.api.request('', cmd).subscribe({
      next: () => {
        this.load();
        this.toast.show(this.i18n.t('msg.favorite-added', { p0: title }));
      },
      error: () => this.toast.show(this.i18n.t('msg.favorite-not-saved'))
    });
  }

  // ===========================================================================
  // The heart: an album, artist, playlist or track as a favorite
  // ===========================================================================

  /** whether a URL is a favorite (favorites exists <url>) */
  async isFavorite(url: string): Promise<boolean> {
    try {
      const res = await firstValueFrom(this.api.request<{ exists?: number | string }>('', ['favorites', 'exists', url]));
      return Number(res?.exists ?? 0) === 1;
    } catch {
      return false;
    }
  }

  /**
   * The heart pressed: a favorite at the end of the top level (as the LMS saves one), or no longer one
   * (favorites delete url:). Returns whether it is a favorite now.
   */
  async toggleFavorite(url: string, title: string, type: FavoriteType, saved: boolean): Promise<boolean> {
    try {
      if (saved) {
        const res = await firstValueFrom(this.api.request<{ title?: string }>('', ['favorites', 'delete', `url:${url}`]));
        this.toast.show(this.i18n.t('msg.favorite-deleted', { p0: res?.title || title }));
      } else {
        const res = await firstValueFrom(this.api.request<{ title?: string }>('', ['favorites', 'add', `url:${url}`, `title:${title}`, `type:${type}`]));
        this.toast.show(this.i18n.t('msg.favorite-added', { p0: res?.title || title }));
      }
      this.load();
      return !saved;
    } catch {
      this.toast.show(this.i18n.t(saved ? 'msg.favorite-not-deleted' : 'msg.favorite-not-saved'));
      return saved;
    }
  }

  // ===========================================================================
  // The dialog
  // ===========================================================================

  openAddFavoriteModal(): void {
    this.editingFavorite.set(null);
    this.newIsFolder.set(false);
    this.newFavoriteTitle.set('');
    this.newFavoriteUrl.set('https://');
    this.newFavoriteFolder.set(this.folder());
    this.addFavoriteModalOpen.set(true);
    void this.loadFolders();
  }

  openAddFolderModal(): void {
    this.editingFavorite.set(null);
    this.newIsFolder.set(true);
    this.newFavoriteTitle.set('');
    this.newFavoriteUrl.set('');
    this.newFavoriteFolder.set(this.folder());
    this.addFavoriteModalOpen.set(true);
    void this.loadFolders();
  }

  openEditFavoriteModal(fav: FavoriteStation): void {
    this.editingFavorite.set(fav);
    this.newIsFolder.set(fav.type === 'folder');
    this.newFavoriteTitle.set(fav.title);
    this.newFavoriteUrl.set(fav.url);
    this.newFavoriteFolder.set(parentOf(fav.id));
    this.addFavoriteModalOpen.set(true);
    void this.loadFolders();
  }

  /** the folders the dialog offers: a folder cannot go into itself or one of its own */
  readonly foldersForDialog = computed<FavoriteFolder[]>(() => {
    const editing = this.editingFavorite();
    return this.allFolders().filter(f => !editing || (f.id !== editing.id && !f.id.startsWith(editing.id + '.')));
  });

  confirmAddFavorite(): void {
    const title = this.newFavoriteTitle().trim();
    const url = this.newFavoriteUrl().trim();
    const folder = this.newFavoriteFolder();
    const isFolder = this.newIsFolder();
    if (!title || (!isFolder && !url)) return;

    const existing = this.editingFavorite();
    const done = (message: string) => {
      this.addFavoriteModalOpen.set(false);
      this.editingFavorite.set(null);
      this.load();
      this.toast.show(message);
    };
    const failed = (key: string) => this.toast.show(this.i18n.t(key));
    const at = folder ? [`item_id:${inFolder(folder, END)}`] : [];

    if (!existing) {
      const cmd = isFolder
        ? ['favorites', 'addlevel', `title:${title}`, ...at]
        : ['favorites', 'add', `title:${title}`, `url:${url}`, ...at];
      this.api.request('', cmd).subscribe({
        next: () => done(this.i18n.t(isFolder ? 'msg.folder-created' : 'msg.favorite-stored', { p0: title })),
        error: () => failed('msg.favorite-not-saved')
      });
      return;
    }

    // then into another folder, if one was chosen (the id stays the same until it moves)
    const thenMove = (message: string) => {
      if (folder === parentOf(existing.id)) {
        done(message);
        return;
      }
      this.api.request('', ['favorites', 'move', `from_id:${existing.id}`, `to_id:${inFolder(folder, END)}`]).subscribe({
        next: () => done(message),
        error: () => failed('msg.favorite-not-moved')
      });
    };
    const message = this.i18n.t('msg.favorite-updated', { p0: title });

    if (isFolder || url === existing.url) {
      if (title === existing.title) {
        thenMove(message);
        return;
      }
      this.api.request('', ['favorites', 'rename', `item_id:${existing.id}`, `title:${title}`]).subscribe({
        next: () => thenMove(message),
        error: () => failed('msg.favorite-not-renamed')
      });
    } else {
      // a new URL: the favorite is replaced at its place
      this.api.request('', ['favorites', 'delete', `item_id:${existing.id}`]).subscribe({
        next: () =>
          this.api
            .request('', ['favorites', 'add', `item_id:${existing.id}`, `title:${title}`, `url:${url}`])
            .subscribe({ next: () => thenMove(message), error: () => failed('msg.favorite-not-updated') }),
        error: () => failed('msg.favorite-not-updated')
      });
    }
  }

  /** delete: a folder only after yes (its favorites go with it) */
  deleteFavorite(fav: FavoriteStation): void {
    if (fav.type === 'folder') {
      this.confirmDelete.set(fav);
      return;
    }
    this.remove(fav);
  }

  confirmDeleteFolder(): void {
    const fav = this.confirmDelete();
    this.confirmDelete.set(null);
    if (fav) this.remove(fav);
  }

  private remove(fav: FavoriteStation): void {
    const params = ['favorites', 'delete', `item_id:${fav.id}`];
    if (fav.url) params.push(`url:${fav.url}`);
    this.api.request('', params).subscribe({
      next: () => {
        this.load();
        this.toast.show(this.i18n.t('msg.favorite-deleted', { p0: fav.title }));
      },
      error: () => this.toast.show(this.i18n.t('msg.favorite-not-deleted'))
    });
  }
}
