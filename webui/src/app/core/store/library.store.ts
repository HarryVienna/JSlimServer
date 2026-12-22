import { Injectable, ResourceRef, computed, effect, inject, resource, signal, untracked } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { AlbumsAnswer, ArtistsAnswer, FolderAnswer, GenresAnswer, PlaylistTracksAnswer, PlaylistsAnswer, RawFolderEntry, TitlesAnswer } from '../api/lms-raw';
import { mapFolderEntry } from '../api/lms-mappers';
import { ServerHealth } from '../api/server-health.service';
import { I18nService } from '../i18n/i18n.service';
import { ParamMap, Router } from '@angular/router';
import { LmsApiService } from '../api/lms-api.service';
import { AlbumItem, ArtistItem, FolderEntry, GenreItem, PlaylistItem, TrackItem } from '../models/lms.models';
import { ToastService } from '../toast.service';
import { decadeKey, keysInOrder, letterKey } from '../models/index-keys';
import { DetailStatus, LoadStatus } from '../models/load-status';
import { PlayerStore } from './player.store';
import { urlSegments } from './route-section';
import { Latest } from './latest';

export interface FolderBreadcrumb {
  id: string; // '' for root, or numeric folder_id
  name: string;
}

/** the count of a query for a whole list (the server answers what there is) */
const ALL = 1_000_000;

const ALBUM_SORTS = ['album', 'artistalbum', 'yearalbum', 'new', 'changed', 'random'] as const;
const ALBUM_FILTERS = ['all', 'regular', 'compilation'] as const;
const ARTIST_ROLES = ['albumartist', 'all', 'composer', 'conductor', 'band'] as const;
export type AlbumSortMode = (typeof ALBUM_SORTS)[number];
export type AlbumFilterMode = (typeof ALBUM_FILTERS)[number];
export type ArtistRoleMode = (typeof ARTIST_ROLES)[number];

/** the album list as its URL names it: sort, genre, year, type */
export interface AlbumListQuery {
  sort: AlbumSortMode;
  genre: number | null;
  year: number | null;
  type: AlbumFilterMode;
}
export type PlayMode = 'load' | 'insert' | 'add';

export const ARTIST_ROLE_PARAM: Record<ArtistRoleMode, string> = {
  albumartist: 'role_id:ALBUMARTIST',
  all: 'role_id:ALBUMARTIST,ARTIST,BAND,COMPOSER,CONDUCTOR,TRACKARTIST',
  composer: 'role_id:COMPOSER',
  conductor: 'role_id:CONDUCTOR',
  band: 'role_id:BAND'
};

const ALBUM_TAGS = 'tags:ajlywqS';
const ALBUM_DETAIL_TAGS = 'tags:aajlywqSS';
const TRACK_TAGS = 'tags:aAcdefgHijIkKlnopqrsStTuwyYX';

/** the lists of the library; each is read over one way (ensure), again only when it is stale */
type ListKey = 'discover' | 'albums' | 'genres' | 'years' | 'artists' | 'playlists' | 'folders';

/** the artist of a URL: their id and the role their albums are read with */
export interface ArtistQuery {
  id: number;
  role: ArtistRoleMode;
}

/** the artist page: the artist and their albums of the role */
export interface ArtistDetail {
  artist: ArtistItem;
  role: ArtistRoleMode;
  albums: AlbumItem[];
}

/** the playlist page: its name (as the server answers it with the tracks) and its tracks */
export interface PlaylistDetail {
  title: string;
  tracks: TrackItem[];
}

/** the id of a URL (/albums/:id …): a number, anything else names nothing (NaN) */
export function routeId(param: string | null): number | null {
  if (param === null) return null;
  return /^\d+$/.test(param) ? Number(param) : Number.NaN;
}

/**
 * The album list of a URL (/albums?sort=…&genre=…&year=…&type=…): what is no sort, type or whole number counts as not
 * given — a link typed by hand never sends genre_id:NaN
 */
export function albumListOf(query: ParamMap): AlbumListQuery {
  return {
    sort: oneOf(query.get('sort'), ALBUM_SORTS) ?? 'album',
    genre: wholeNumber(query.get('genre')),
    year: wholeNumber(query.get('year')),
    type: oneOf(query.get('type'), ALBUM_FILTERS) ?? 'all'
  };
}

/** the role of the artist list of a URL (/artists?role=…); one the server does not know is none */
export function artistRoleOf(param: string | null): ArtistRoleMode | null {
  return oneOf(param, ARTIST_ROLES);
}

function oneOf<T extends string>(param: string | null, allowed: readonly T[]): T | null {
  return allowed.find(value => value === param) ?? null;
}

function wholeNumber(param: string | null): number | null {
  return param !== null && /^\d+$/.test(param) ? Number(param) : null;
}

/** an id the server can know: a positive whole number */
function validId(id: number): boolean {
  return Number.isInteger(id) && id > 0;
}

/**
 * The state of a detail resource: failed; loaded (null: the server does not know the id); else on its way.
 * While it is read again (after a scan) the old value stays and counts as shown.
 */
function detailStatus<T>(res: ResourceRef<T | null | undefined>): DetailStatus {
  if (res.status() === 'error') return 'error';
  if (!res.hasValue()) return 'loading';
  return res.value() === null ? 'notFound' : 'ready';
}

/** the value of a detail resource, undefined while it has none (on its way, failed, nothing open) */
function detailValue<T>(res: ResourceRef<T | null | undefined>): T | null | undefined {
  return res.hasValue() ? res.value() : undefined;
}

/**
 * The music library: lists, the filters and the sort order of the albums, the role of the artists, the
 * album, artist and playlist that are open (their ids come from the route), the folders — and playing from it.
 * Lists are loaded when a view needs them (ensure…), not all at the start. The album, artist and playlist of a URL are
 * resources of their id: an older answer never replaces the one of the id shown now.
 */
@Injectable({ providedIn: 'root' })
export class LibraryStore {
  private i18n = inject(I18nService);
  private api = inject(LmsApiService);
  private player = inject(PlayerStore);
  private health = inject(ServerHealth);
  private toast = inject(ToastService);
  private router = inject(Router);

  /** the state of the lists of the views: loading, ready or failed */
  readonly albumsStatus = signal<LoadStatus>('loading');
  readonly artistsStatus = signal<LoadStatus>('loading');
  readonly playlistsStatus = signal<LoadStatus>('loading');
  readonly foldersStatus = signal<LoadStatus>('loading');

  readonly albums = signal<AlbumItem[]>([]);
  readonly recentAlbums = signal<AlbumItem[]>([]);
  readonly randomAlbums = signal<AlbumItem[]>([]);
  readonly artists = signal<ArtistItem[]>([]);
  readonly genres = signal<GenreItem[]>([]);
  readonly years = signal<number[]>([]);
  readonly playlists = signal<PlaylistItem[]>([]);

  // how the albums and artists are shown (set from the URL of the list)
  readonly albumSort = signal<AlbumSortMode>('album');
  readonly albumFilter = signal<AlbumFilterMode>('all');
  readonly artistRole = signal<ArtistRoleMode>('albumartist');
  readonly activeGenreFilter = signal<GenreItem | null>(null);
  readonly activeYearFilter = signal<number | null>(null);

  /** the folders opened below the top level of the music folder */
  private readonly folderTrail = signal<FolderBreadcrumb[]>([]);
  /** the top level first, named in the language of the WebUI (also before the texts are loaded and after a change) */
  readonly folderBreadcrumbs = computed<FolderBreadcrumb[]>(() => [
    { id: '', name: this.i18n.t('msg.music-folder') },
    ...this.folderTrail()
  ]);
  readonly folderEntries = signal<FolderEntry[]>([]);

  // ===========================================================================
  // Album, artist, playlist of the URL — a resource of its id each
  // ===========================================================================

  /**
   * The ids of the album, artist and playlist pages, set by their views from the route and cleared when the view goes:
   * null means no such page is open (the resource is idle and is not read again after a scan).
   */
  private readonly albumId = signal<number | null>(null);
  private readonly artistQuery = signal<ArtistQuery | null>(null, {
    equal: (a, b) => a?.id === b?.id && a?.role === b?.role
  });
  private readonly playlistId = signal<number | null>(null);

  /*
   * The loaders do not cancel a request that is no longer needed (they ignore abortSignal): the resource drops its
   * late answer, and the WebUI never aborts a request (the server lets a read of the database run to its end).
   */

  /** the album of the URL with its tracks; null: the server has no album with this id */
  readonly album = resource<AlbumItem | null, number | undefined>({
    params: () => this.albumId() ?? undefined,
    loader: async ({ params: id }) => {
      if (!validId(id)) return null;
      const [head, titles] = await Promise.all([
        firstValueFrom(this.api.request<AlbumsAnswer>('', ['albums', 0, 1, `album_id:${id}`, ALBUM_DETAIL_TAGS])),
        firstValueFrom(this.api.request<TitlesAnswer>('', ['titles', 0, 500, `album_id:${id}`, 'sort:albumtrack', TRACK_TAGS]))
      ]);
      const raw = head?.albums_loop?.[0];
      if (!raw) return null;
      const album = this.api.mapRawAlbum(raw, 0);
      const tracks = (titles?.titles_loop ?? []).map((t, i) => this.api.mapRawTrack(t, i));
      return { ...album, tracks, year: album.year || tracks[0]?.year || 0, genre: album.genre || tracks[0]?.genre || '' };
    }
  });

  /** the artist of the URL and their albums of the role; null: the server has no artist with this id */
  readonly artist = resource<ArtistDetail | null, ArtistQuery | undefined>({
    params: () => this.artistQuery() ?? undefined,
    loader: async ({ params: { id, role } }) => {
      if (!validId(id)) return null;
      const [head, albums] = await Promise.all([
        firstValueFrom(this.api.request<ArtistsAnswer>('', ['artists', 0, 1, `artist_id:${id}`, 'tags:s'])),
        firstValueFrom(this.api.request<AlbumsAnswer>('', [
          'albums', 0, 500, `artist_id:${id}`, ARTIST_ROLE_PARAM[role], 'sort:yearalbum', ALBUM_TAGS
        ]))
      ]);
      const raw = head?.artists_loop?.[0];
      if (!raw) return null;
      return {
        artist: this.api.mapRawArtist(raw, 0),
        role,
        albums: (albums?.albums_loop ?? []).map((a, i) => this.api.mapRawAlbum(a, i))
      };
    }
  });

  /**
   * The playlist of the URL and its tracks; null: the server has no playlist with this id. The name comes with the
   * tracks (__playlistTitle, Perl: Queries playlistsTracksQuery; `playlists` itself ignores playlist_id in LMS 8.3).
   */
  readonly playlist = resource<PlaylistDetail | null, number | undefined>({
    params: () => this.playlistId() ?? undefined,
    loader: async ({ params: id }) => {
      if (!validId(id)) return null;
      const res = await firstValueFrom(this.api.request<PlaylistTracksAnswer>('', [
        'playlists', 'tracks', 0, 500, `playlist_id:${id}`, TRACK_TAGS
      ]));
      if (!res?.__playlistTitle) return null;
      return {
        title: String(res.__playlistTitle),
        tracks: (res.playlisttracks_loop ?? []).map((t, i) => this.api.mapRawTrack(t, i))
      };
    }
  });

  readonly albumStatus = computed<DetailStatus>(() => detailStatus(this.album));
  readonly artistStatus = computed<DetailStatus>(() => detailStatus(this.artist));
  readonly playlistStatus = computed<DetailStatus>(() => detailStatus(this.playlist));

  /**
   * What the album page shows: the loaded album; while it is on its way (or failed) the album as a list knows it, so
   * its head is there at once; null: nothing to show (not known yet, or not on the server).
   */
  readonly shownAlbum = computed<AlbumItem | null>(() => {
    const loaded = detailValue(this.album);
    if (loaded !== undefined) return loaded;
    const id = this.albumId();
    if (id === null) return null;
    const lists = [this.albums(), this.recentAlbums(), this.randomAlbums(), detailValue(this.artist)?.albums ?? []];
    for (const list of lists) {
      const found = list.find(a => a.id === id);
      if (found) return found;
    }
    return null;
  });

  /** the tracks of the open album, once they are loaded */
  readonly albumTracks = computed<TrackItem[]>(() => detailValue(this.album)?.tracks ?? []);

  /** What the artist page shows: the loaded artist, while on its way the one of the artist list; null: nothing */
  readonly shownArtist = computed<ArtistItem | null>(() => {
    const loaded = detailValue(this.artist);
    if (loaded !== undefined) return loaded?.artist ?? null;
    const query = this.artistQuery();
    return query === null ? null : (this.artists().find(a => a.id === query.id) ?? null);
  });

  /** the role the open artist's albums are read with: the role of its URL (?role=…), else the one of the list */
  readonly shownArtistRole = computed<ArtistRoleMode>(() => this.artistQuery()?.role ?? this.artistRole());

  /** the albums of the open artist, once they are loaded */
  readonly artistAlbums = computed<AlbumItem[]>(() => detailValue(this.artist)?.albums ?? []);

  /**
   * What the playlist page shows: the playlist of the list (with its file for the favorites), else, once loaded, its
   * name from the server; null: nothing to show.
   */
  readonly shownPlaylist = computed<PlaylistItem | null>(() => {
    const id = this.playlistId();
    if (id === null) return null;
    const loaded = detailValue(this.playlist);
    if (loaded === null) return null;
    const listed = this.playlists().find(p => p.id === id);
    if (listed) return listed;
    return loaded ? { id, title: loaded.title, textkey: '' } : null;
  });

  /** the tracks of the open playlist, once they are loaded */
  readonly playlistTracks = computed<TrackItem[]>(() => detailValue(this.playlist)?.tracks ?? []);

  /** the album of the route (its id, null when the page is left) */
  showAlbum(id: number | null): void {
    this.albumId.set(id);
  }

  /** the artist of the route and the role of its URL (null: the role of the list); id null: the page is left */
  showArtist(id: number | null, role: ArtistRoleMode | null = null): void {
    this.artistQuery.set(id === null ? null : { id, role: role ?? this.artistRole() });
  }

  /** the playlist of the route (its id, null when the page is left) */
  showPlaylist(id: number | null): void {
    this.playlistId.set(id);
  }

  openAlbum(album: { id: number }): void {
    this.router.navigate(['/albums', album.id]);
  }

  /** role: the albums of this role on the artist's page (the search: all), else the role of the list */
  openArtist(artist: { id: number }, role?: ArtistRoleMode): void {
    this.router.navigate(['/artists', artist.id], role ? { queryParams: { role } } : {});
  }

  openPlaylist(pl: { id: number }): void {
    this.router.navigate(['/playlists', pl.id]);
  }

  // ===========================================================================
  // Counts of the navigation: the whole library, never the length of a filtered list
  // ===========================================================================

  /** the albums of the library, as serverstatus pushes them (also after a scan) */
  readonly albumCount = computed<number | null>(() => {
    const total = this.player.serverStatus()?.['info total albums'];
    return total === undefined || total === null ? null : Number(total);
  });

  /** asked for by the navigation; the album artists and playlists are not in serverstatus */
  private readonly countsWanted = signal(false);

  /** album artists (as the artist list shows them by default) and playlists: a query with one entry answers the count */
  private readonly counts = resource<{ artists: number; playlists: number }, true | undefined>({
    params: () => (this.countsWanted() ? true : undefined),
    loader: async () => {
      const [artists, playlists] = await Promise.all([
        firstValueFrom(this.api.request<{ count?: number }>('', ['artists', 0, 1, ARTIST_ROLE_PARAM.albumartist])),
        firstValueFrom(this.api.request<{ count?: number }>('', ['playlists', 0, 1]))
      ]);
      return { artists: Number(artists?.count ?? 0), playlists: Number(playlists?.count ?? 0) };
    }
  });

  readonly artistCount = computed<number | null>(() => (this.counts.hasValue() ? this.counts.value().artists : null));
  readonly playlistCount = computed<number | null>(() => (this.counts.hasValue() ? this.counts.value().playlists : null));

  /** the counts of album artists and playlists for the navigation, without loading the lists */
  ensureCounts(): void {
    this.countsWanted.set(true);
  }

  // ===========================================================================
  // Reading again: after a scan and after the server was gone
  // ===========================================================================

  /**
   * After a scan the lists change: they are read again when the server reports the end of a scan — the flag rescan
   * of serverstatus goes away (any scan, whoever started it) or the end time lastscan changes (pushed over Cometd).
   * The first values are the state at the start, not a scan; two signals of one scan reload once.
   */
  private readonly reloadAfterScan = (() => {
    let wasScanning = false;
    let seenScan: string | number | null | undefined;
    let lastReload = 0;
    const reload = () => {
      if (Date.now() - lastReload < 5000) return;
      lastReload = Date.now();
      this.reloadAll();
    };
    return effect(() => {
      const scanning = this.player.scanning();
      const last = this.player.lastScan();
      untracked(() => {
        if (wasScanning && !scanning) reload();
        else if (seenScan !== undefined && last !== null && last !== seenScan) reload();
        wasScanning = scanning;
        if (last !== null) seenScan = last;
      });
    });
  })();

  /** back after the server was gone: the lists may be old or have failed, so they are read again */
  private readonly reloadAfterReconnect = (() => {
    let wasOffline = false;
    return effect(() => {
      const offline = this.health.offline();
      untracked(() => {
        if (wasOffline && !offline) this.reloadAll();
        wasOffline = offline;
      });
    });
  })();

  /**
   * Everything may be old: all lists become stale and are read when they are shown next; what the URL shows now is read
   * at once — its list, or the open album, artist or playlist (they keep showing the old one until the new one is
   * there) — and the counts of the navigation.
   */
  reloadAll(): void {
    this.loaded.clear();
    this.ensure(...listsShownBy(this.router.url));
    this.album.reload();
    this.artist.reload();
    this.playlist.reload();
    this.counts.reload();
  }

  // ===========================================================================
  // Lists: one way each — ensure reads a list that is not loaded or is stale
  // ===========================================================================

  /** the lists loaded and not stale */
  private readonly loaded = new Set<ListKey>();

  /** the newest read of each list (the random albums of the start page apart): a late answer to an older one is dropped */
  private readonly latest = new Latest<ListKey | 'randomAlbums'>();

  private readonly loaders: Record<ListKey, () => void> = {
    discover: () => this.readDiscover(),
    albums: () => this.readAlbums(),
    genres: () => this.readGenres(),
    years: () => this.readYears(),
    artists: () => this.readArtists(),
    playlists: () => this.readPlaylists(),
    folders: () => this.readFolder()
  };

  /** reads the lists that are not loaded or stale */
  private ensure(...keys: ListKey[]): void {
    for (const key of keys) {
      if (this.loaded.has(key)) continue;
      this.loaded.add(key);
      this.loaders[key]();
    }
  }

  /** a list once more, now: after it failed, a new draw of the start page, or a list that changed */
  reloadList(key: ListKey): void {
    this.loaded.delete(key);
    this.ensure(key);
  }

  /** a playlist was saved or deleted: the list and the count of the navigation are read again */
  playlistsChanged(): void {
    this.reloadList('playlists');
    this.counts.reload();
  }

  ensureDiscover(): void {
    this.ensure('discover');
  }

  ensureAlbums(): void {
    this.ensure('albums', 'genres', 'years');
  }

  ensureArtists(): void {
    this.ensure('artists');
  }

  ensureFolders(): void {
    this.ensure('folders');
  }

  /** Alben und Interpreten im Hintergrund, sobald die erste Ansicht steht: der erste Klick zeigt sie sofort */
  preload(): void {
    setTimeout(() => {
      this.ensureAlbums();
      this.ensureArtists();
    }, 1500);
  }

  /**
   * The album list as its URL names it (/albums?sort=…&genre=…&year=…&type=…): sort and filters at once, read
   * again if anything differs from what is shown, else only if stale (back to the same list keeps it as it is)
   */
  showAlbumList(state: AlbumListQuery): void {
    const same = this.albumSort() === state.sort && (this.activeGenreFilter()?.id ?? null) === state.genre
      && this.activeYearFilter() === state.year && this.albumFilter() === state.type;
    if (!same) {
      this.albumSort.set(state.sort);
      const genre: GenreItem | null = state.genre === null ? null
        : this.genres().find(g => g.id === state.genre) ?? { id: state.genre, name: '', textkey: '' };
      this.activeGenreFilter.set(genre);
      this.activeYearFilter.set(state.year);
      this.albumFilter.set(state.type);
      this.loaded.delete('albums');
    }
    this.ensureAlbums();
  }

  /** the artist list as its URL names it (/artists?role=…) */
  showArtistList(role: ArtistRoleMode): void {
    if (this.artistRole() !== role) {
      this.artistRole.set(role);
      this.loaded.delete('artists');
    }
    this.ensureArtists();
  }

  /** the playlists page: the list is read each time it is shown (playlists are saved without a scan, by any client) */
  showPlaylistList(): void {
    this.reloadList('playlists');
  }

  private readDiscover(): void {
    this.latest.ask('discover', this.api.request<AlbumsAnswer>('', ['albums', 0, 12, 'sort:new', ALBUM_TAGS])).subscribe({
      next: res => this.recentAlbums.set((res?.albums_loop ?? []).map((raw, i) => this.api.mapRawAlbum(raw, i))),
      error: () => this.loaded.delete('discover')
    });
    this.latest.ask('randomAlbums', this.api.request<AlbumsAnswer>('', ['albums', 0, 8, 'sort:random', ALBUM_TAGS])).subscribe({
      next: res => this.randomAlbums.set((res?.albums_loop ?? []).map((raw, i) => this.api.mapRawAlbum(raw, i))),
      error: () => this.loaded.delete('discover')
    });
  }

  private readAlbums(): void {
    this.albumsStatus.set('loading');
    // all of them: the views draw only what can be seen, sorting, filtering and jumping need no request
    const cmd: (string | number)[] = ['albums', 0, ALL, `sort:${this.albumSort()}`, 'tags:ajlywqs'];
    if (this.albumFilter() === 'regular') cmd.push('compilation:0');
    else if (this.albumFilter() === 'compilation') cmd.push('compilation:1');
    const genre = this.activeGenreFilter();
    if (genre) cmd.push(`genre_id:${genre.id}`);
    const year = this.activeYearFilter();
    if (year !== null) cmd.push(`year:${year}`);

    this.latest.ask('albums', this.api.request<AlbumsAnswer>('', cmd)).subscribe({
      next: res => {
        this.albums.set((res?.albums_loop ?? []).map((raw, i) => this.api.mapRawAlbum(raw, i)));
        this.albumsStatus.set('ready');
      },
      error: () => {
        this.albumsStatus.set('error');
        // failed: the list is read again when it is shown next
        this.loaded.delete('albums');
      }
    });
  }

  private readArtists(): void {
    const cmd: (string | number)[] = ['artists', 0, ALL, 'tags:s', ARTIST_ROLE_PARAM[this.artistRole()]];
    this.artistsStatus.set('loading');
    this.latest.ask('artists', this.api.request<ArtistsAnswer>('', cmd)).subscribe({
      next: res => {
        this.artists.set((res?.artists_loop ?? []).map((raw, i) => this.api.mapRawArtist(raw, i)));
        this.artistsStatus.set('ready');
      },
      error: () => {
        this.artistsStatus.set('error');
        this.loaded.delete('artists');
      }
    });
  }

  private readGenres(): void {
    const cmd: (string | number)[] = ['genres', 0, 1000, 'tags:sZ'];
    this.latest.ask('genres', this.api.request<GenresAnswer>('', cmd)).subscribe({
      next: res => this.genres.set((res?.genres_loop ?? []).map((raw, i) => this.api.mapRawGenre(raw, i))),
      error: () => this.loaded.delete('genres')
    });
  }

  private readYears(): void {
    const cmd: (string | number)[] = ['years', 0, 500, 'hasAlbums:1'];
    this.latest.ask('years', this.api.request<{ years_loop?: Array<{ year: number }> }>('', cmd)).subscribe({
      next: res =>
        this.years.set(
          (res?.years_loop ?? [])
            .map(item => Number(item.year ?? 0))
            .filter(y => !Number.isNaN(y))
            .sort((a, b) => b - a)
        ),
      error: () => this.loaded.delete('years')
    });
  }

  private readPlaylists(): void {
    const cmd: (string | number)[] = ['playlists', 0, 500, 'tags:su'];
    this.playlistsStatus.set('loading');
    this.latest.ask('playlists', this.api.request<PlaylistsAnswer>('', cmd)).subscribe({
      next: res => {
        this.playlists.set((res?.playlists_loop ?? []).map((raw, i) => this.api.mapRawPlaylist(raw, i)));
        this.playlistsStatus.set('ready');
      },
      error: () => {
        this.playlistsStatus.set('error');
        this.loaded.delete('playlists');
      }
    });
  }

  /**
   * The jump key of an album for the chosen sort: its letter when sorted by name or artist (# for digits and signs),
   * its decade when sorted by year, none when sorted by date added or edited or at random (the order has no index)
   */
  albumKey(album: AlbumItem): string {
    switch (this.albumSort()) {
      case 'yearalbum':
        return decadeKey(album.year, decade => this.i18n.t('common.decade', { p0: decade }));
      case 'new':
      case 'changed':
      case 'random':
        return '';
      default:
        return letterKey(album.textkey || album.title);
    }
  }

  artistKey(artist: ArtistItem): string {
    return letterKey(artist.textkey || artist.name);
  }

  /** the keys of the jump bar, in the order of the list; empty: no bar */
  readonly albumIndexKeys = computed<string[]>(() => {
    if (['new', 'changed', 'random'].includes(this.albumSort())) return [];
    return keysInOrder(this.albums().map(a => this.albumKey(a)));
  });

  readonly artistIndexKeys = computed<string[]>(() => keysInOrder(this.artists().map(a => this.artistKey(a))));

  deletePlaylist(pl: PlaylistItem): void {
    this.api.request('', ['playlists', 'delete', `playlist_id:${pl.id}`]).subscribe({
      next: () => {
        if (this.playlistId() === pl.id) this.router.navigate(['/playlists']);
        this.playlistsChanged();
        this.toast.show(this.i18n.t('msg.playlist-deleted', { p0: pl.title }));
      },
      error: () => this.toast.show(this.i18n.t('msg.playlist-not-deleted'))
    });
  }

  // ===========================================================================
  // Folders
  // ===========================================================================

  /**
   * A level of mediafolder ('' the top level); breadcrumbIndex: back to that crumb (0 the top level). The entries of
   * the level before go at once: under the new path they would name another folder.
   */
  loadFolder(folderId: string, folderName = '', breadcrumbIndex?: number): void {
    if (breadcrumbIndex !== undefined) {
      this.folderTrail.update(trail => trail.slice(0, breadcrumbIndex));
    } else if (!folderId) {
      this.folderTrail.set([]);
    } else {
      this.folderTrail.update(trail => [...trail, { id: folderId, name: folderName }]);
    }
    this.folderEntries.set([]);
    this.reloadList('folders');
  }

  /** the level of the folders that is open (the last crumb) */
  private readFolder(): void {
    const folderId = this.folderTrail().at(-1)?.id ?? '';
    const cmd: (string | number)[] = ['mediafolder', 0, 1000, 'tags:cdsuot'];
    if (folderId) cmd.push(`folder_id:${folderId}`);

    this.foldersStatus.set('loading');
    this.latest.ask('folders', this.api.request<FolderAnswer>('', cmd)).subscribe({
      next: res => {
        this.folderEntries.set((res?.folder_loop ?? []).map((raw, i) => this.folderEntry(raw, i)));
        this.foldersStatus.set('ready');
      },
      error: () => {
        this.folderEntries.set([]);
        this.foldersStatus.set('error');
        this.loaded.delete('folders');
      }
    });
  }

  private folderEntry(raw: RawFolderEntry, i: number): FolderEntry {
    return mapFolderEntry(raw, i, (k, p) => this.i18n.t(k, p));
  }

  enterFolder(entry: FolderEntry): void {
    if (entry.type === 'folder') this.loadFolder(entry.id, entry.name);
    else if (entry.track) this.playTrack(entry.track, 'load');
    else if (entry.url) this.player.playUrl(entry.url, entry.name);
  }

  navigateBreadcrumb(index: number): void {
    const crumb = this.folderBreadcrumbs()[index];
    if (crumb) this.loadFolder(crumb.id, crumb.name, index);
  }

  // ===========================================================================
  // Playing from the library
  // ===========================================================================

  playAlbum(album: AlbumItem, mode: PlayMode = 'load'): void {
    if (!album) return;
    this.player.playlistControl(mode, `album_id:${album.id}`);
    this.toast.show(
      mode === 'load'
        ? this.i18n.t('msg.playing-album', { p0: album.title })
        : mode === 'insert'
          ? this.i18n.t('msg.album-next', { p0: album.title })
          : this.i18n.t('msg.album-added', { p0: album.title })
    );
  }

  /** role: of the artist's page (shownArtistRole), else the role of the list */
  playArtist(artist: ArtistItem, mode: PlayMode = 'load', role: ArtistRoleMode = this.artistRole()): void {
    this.player.playlistControl(mode, `artist_id:${artist.id}`, ARTIST_ROLE_PARAM[role]);
    this.toast.show(this.i18n.t('msg.playing-artist', { p0: artist.name }));
  }

  /** playIndex: the track's place in its album — the whole album is loaded and plays from there */
  playTrack(track: TrackItem, mode: PlayMode = 'load', playIndex?: number): void {
    if (mode === 'load' && track.albumId > 0 && playIndex !== undefined) {
      this.player.playlistControl('load', `album_id:${track.albumId}`, `play_index:${playIndex}`);
    } else {
      this.player.playlistControl(mode, `track_id:${track.id}`);
    }
    this.toast.show(
      mode === 'load'
        ? this.i18n.t('msg.playing', { p0: track.title })
        : mode === 'insert'
          ? this.i18n.t('msg.track-next', { p0: track.title })
          : this.i18n.t('msg.track-added', { p0: track.title })
    );
  }

  /** playIndex: start at this track of the playlist */
  playPlaylist(pl: PlaylistItem, mode: PlayMode = 'load', playIndex?: number): void {
    if (playIndex !== undefined) {
      this.player.playlistControl(mode, `playlist_id:${pl.id}`, `play_index:${playIndex}`);
      const track = this.playlistTracks()[playIndex];
      this.toast.show(track ? this.i18n.t('msg.playing', { p0: track.title }) : this.i18n.t('msg.playlist-started', { p0: pl.title }));
      return;
    }
    this.player.playlistControl(mode, `playlist_id:${pl.id}`);
    this.toast.show(this.i18n.t('msg.playlist-queued', { p0: pl.title }));
  }

  playFolderEntry(entry: FolderEntry, mode: PlayMode): void {
    if (entry.type === 'folder') {
      this.player.playlistControl(mode, `folder_id:${entry.id}`);
      this.toast.show(this.i18n.t('msg.folder-queued', { p0: entry.name }));
    } else if (entry.track) {
      this.playTrack(entry.track, mode);
    } else if (entry.url) {
      this.player.playUrl(entry.url, entry.name, mode);
    }
  }
}

/**
 * The lists the view of a URL shows: the list pages theirs; an album or artist page none (its resource is read again
 * by itself), a playlist page the playlists (its head with the file comes from there); the start page its albums; the
 * folders their open level.
 */
function listsShownBy(url: string): ListKey[] {
  const [section, id] = urlSegments(url);
  switch (section ?? 'discover') {
    case 'discover':
      return ['discover'];
    case 'albums':
      return id ? [] : ['albums', 'genres', 'years'];
    case 'artists':
      return id ? [] : ['artists'];
    case 'playlists':
      return ['playlists'];
    case 'folders':
      return ['folders'];
    default:
      return [];
  }
}
