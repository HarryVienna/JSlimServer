import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, TestRequest, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Router, convertToParamMap, provideRouter } from '@angular/router';
import { CometdService } from '../cometd.service';
import { ServerStatusAnswer } from '../api/lms-raw';
import { EMPTY_PLAYER } from '../models/lms.models';
import { LibraryStore, albumListOf, artistRoleOf, routeId } from './library.store';
import { PlayerStore } from './player.store';
import { SettingsStore } from './settings.store';
import { SEARCH_ALL, SEARCH_OVERVIEW, SearchStore } from './search.store';
import { FavoritesStore, dropIndex } from './favorites.store';
import { RandomMixStore } from './randommix.store';
import { PluginsStore } from './plugins.store';
import { AlarmsStore } from './alarms.store';
import { ServerHealth } from '../api/server-health.service';
import { ToastService } from '../toast.service';
import { I18nService } from '../i18n/i18n.service';

/**
 * The stores against a server made up in the test (HttpTestingController): what they send to /jsonrpc.js and what
 * they make of the answers. Cometd is a stand-in that does nothing — the pushes are set by hand where a test needs
 * them.
 */
class CometdStandIn {
  readonly handlers = new Map<string, (data: unknown) => void>();
  private onConnected?: () => void | Promise<void>;

  connect(onConnected?: () => void | Promise<void>): Promise<void> {
    this.onConnected = onConnected;
    return Promise.resolve();
  }

  async simulateConnected(): Promise<void> {
    await this.onConnected?.();
  }

  slimSubscribe<T>(channel: string, _playerId: string, _cmd: unknown[], cb: (data: T) => void): Promise<void> {
    this.handlers.set(channel, cb as (data: unknown) => void);
    return Promise.resolve();
  }

  slimUnsubscribe(channel: string): Promise<void> {
    this.handlers.delete(channel);
    return Promise.resolve();
  }
}

/** the command of a JSON-RPC request: [player, [words …]] */
function command(req: TestRequest): unknown[] {
  return (req.request.body as { params: [string, unknown[]] }).params[1];
}

/** the requests whose command starts with these words */
function requests(http: HttpTestingController, ...words: unknown[]): TestRequest[] {
  return http.match(r => r.url === '/jsonrpc.js'
    && words.every((w, i) => (r.body as { params: [string, unknown[]] }).params[1][i] === w));
}

function answer(req: TestRequest, result: unknown): void {
  req.flush({ id: 1, method: 'slim.request', params: ['', command(req)], result });
}

/** the count of the queries for a whole list (LibraryStore ALL) */
const ALL_COUNT = 1_000_000;

/** the answers have reached the resources (their loaders are promises) and the effects have run */
async function settled(): Promise<void> {
  TestBed.tick();
  await new Promise(resolve => setTimeout(resolve, 0));
  TestBed.tick();
}

/** a serverstatus push */
function status(extra: Partial<ServerStatusAnswer>): void {
  TestBed.inject(PlayerStore).serverStatus.set({ 'info total albums': 1, 'info total artists': 1, 'info total songs': 1,
    ...extra } as ServerStatusAnswer);
}

/** a page for any URL: the stores read the URL (what is shown), not the views */
@Component({ template: '' })
class AnyPage {}

describe('the stores against a made-up server', () => {
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([{ path: '**', component: AnyPage }]),
        { provide: CometdService, useClass: CometdStandIn }
      ]
    });
    http = TestBed.inject(HttpTestingController);
  });

  describe('LibraryStore', () => {
    it('the list of its URL: the command has its sort and filters, the answer becomes the albums', async () => {
      vi.stubGlobal('fetch', () => Promise.resolve({ json: () => Promise.resolve({ common: { decade: '{p0}s' } }) }));
      await TestBed.inject(I18nService).use('en');
      const lib = TestBed.inject(LibraryStore);

      lib.showAlbumList({ sort: 'yearalbum', genre: 12, year: null, type: 'compilation' });

      const [req] = requests(http, 'albums');
      const cmd = command(req);
      expect(cmd).toContain('sort:yearalbum');
      expect(cmd).toContain('genre_id:12');
      expect(cmd).toContain('compilation:1');
      answer(req, { albums_loop: [{ id: '1', album: 'Blue', year: '1971' }, { id: 2, album: 'Kind of Blue', year: 1959 }] });

      expect(lib.albums().map(a => a.title)).toEqual(['Blue', 'Kind of Blue']);
      expect(lib.albumIndexKeys()).toEqual(['70s', '50s']);
      vi.unstubAllGlobals();
    });

    it('a playlist file of a folder plays, is added or comes next as asked (playlist play|add|insert)', () => {
      const lib = TestBed.inject(LibraryStore);
      const players = TestBed.inject(PlayerStore);
      players.players.set([{ ...EMPTY_PLAYER, playerid: 'aa:bb' }]);
      players.activePlayerId.set('aa:bb');
      const m3u = { id: '7', name: 'mix.m3u', type: 'playlist', meta: '', url: 'file:///music/mix.m3u' } as const;

      lib.playFolderEntry(m3u, 'load');
      lib.playFolderEntry(m3u, 'add');
      lib.playFolderEntry(m3u, 'insert');

      expect(requests(http, 'playlist').map(command)).toEqual([
        ['playlist', 'play', 'file:///music/mix.m3u', 'mix.m3u'],
        ['playlist', 'add', 'file:///music/mix.m3u', 'mix.m3u'],
        ['playlist', 'insert', 'file:///music/mix.m3u', 'mix.m3u']]);
    });

    it('back to the same list: no request (the list and its position stay); another sort: one', () => {
      const lib = TestBed.inject(LibraryStore);
      lib.showAlbumList({ sort: 'album', genre: null, year: null, type: 'all' });
      answer(requests(http, 'albums')[0], { albums_loop: [{ id: 1, album: 'A' }] });

      lib.showAlbumList({ sort: 'album', genre: null, year: null, type: 'all' });
      expect(requests(http, 'albums')).toHaveLength(0);

      lib.showAlbumList({ sort: 'new', genre: null, year: null, type: 'all' });
      expect(requests(http, 'albums')).toHaveLength(1);
    });

    it('the end of a scan reads what is shown again, once — whoever started the scan', async () => {
      const lib = TestBed.inject(LibraryStore);
      await TestBed.inject(Router).navigateByUrl('/artists');
      lib.showArtistList('albumartist');
      answer(requests(http, 'artists')[0], { artists_loop: [{ id: 1, artist: 'A' }] });

      status({ lastscan: '100' });
      TestBed.tick();
      expect(requests(http, 'artists')).toHaveLength(0);         // the state at the start is no scan

      status({ rescan: 1 });
      TestBed.tick();
      expect(requests(http, 'artists')).toHaveLength(0);         // still scanning

      status({ lastscan: '200' });                                // done: rescan gone and a new end time
      TestBed.tick();
      expect(requests(http, 'artists')).toHaveLength(1);         // the list shown, nothing else
      expect(requests(http, 'albums')).toHaveLength(0);
    });

    it('after a scan the lists not shown are stale: read once when shown, not twice', async () => {
      const lib = TestBed.inject(LibraryStore);
      lib.showAlbumList({ sort: 'album', genre: null, year: null, type: 'all' });
      for (const req of http.match('/jsonrpc.js')) answer(req, {});
      await TestBed.inject(Router).navigateByUrl('/discover');

      lib.reloadAll();
      expect(requests(http, 'albums', 0, ALL_COUNT)).toHaveLength(0);   // the album list is not shown
      for (const req of http.match('/jsonrpc.js')) answer(req, {});

      lib.showAlbumList({ sort: 'album', genre: null, year: null, type: 'all' });
      expect(requests(http, 'albums', 0, ALL_COUNT)).toHaveLength(1);
      expect(requests(http, 'genres')).toHaveLength(1);
      lib.showAlbumList({ sort: 'album', genre: null, year: null, type: 'all' });
      expect(requests(http, 'albums')).toHaveLength(0);
    });

    describe('the album, artist and playlist of a URL', () => {
      it('album A, then B, the answer for A comes last: B stays, the album list is untouched', async () => {
        const lib = TestBed.inject(LibraryStore);
        lib.showAlbumList({ sort: 'album', genre: null, year: null, type: 'all' });
        answer(requests(http, 'albums')[0], { albums_loop: [{ id: 1, album: 'A' }, { id: 2, album: 'B' }] });
        const listBefore = lib.albums();

        lib.showAlbum(1);
        TestBed.tick();
        const forA = [requests(http, 'albums', 0, 1)[0], requests(http, 'titles')[0]];
        expect(command(forA[0])).toContain('album_id:1');
        expect(lib.shownAlbum()?.title).toBe('A');                // the head from the list at once
        expect(lib.albumStatus()).toBe('loading');

        lib.showAlbum(2);
        TestBed.tick();
        expect(lib.shownAlbum()?.title).toBe('B');
        expect(forA.every(r => !r.cancelled)).toBe(true);         // the WebUI never aborts a request
        answer(requests(http, 'albums', 0, 1)[0], { albums_loop: [{ id: 2, album: 'B' }], count: 1 });
        answer(requests(http, 'titles')[0], { titles_loop: [{ id: 20, title: 'b1', album_id: 2 }], count: 1 });
        await settled();
        expect(lib.albumStatus()).toBe('ready');

        answer(forA[0], { albums_loop: [{ id: 1, album: 'A' }], count: 1 });
        answer(forA[1], { titles_loop: [{ id: 10, title: 'a1', album_id: 1 }], count: 1 });
        await settled();

        expect(lib.shownAlbum()?.id).toBe(2);
        expect(lib.albumTracks().map(t => t.title)).toEqual(['b1']);
        expect(lib.albums()).toBe(listBefore);                    // no answer is written into the list
      });

      it('an album the server does not know: not found; an id that is no number: not found without a request', async () => {
        const lib = TestBed.inject(LibraryStore);
        lib.showAlbum(99999);
        TestBed.tick();
        answer(requests(http, 'albums', 0, 1)[0], { count: 0 });
        answer(requests(http, 'titles')[0], { count: 0 });
        await settled();
        expect(lib.albumStatus()).toBe('notFound');
        expect(lib.shownAlbum()).toBeNull();

        lib.showAlbum(routeId('abc'));
        TestBed.tick();
        await settled();
        expect(http.match('/jsonrpc.js')).toHaveLength(0);
        expect(lib.albumStatus()).toBe('notFound');
      });

      it('a failed album: error with its head from the list, read again: shown', async () => {
        const lib = TestBed.inject(LibraryStore);
        lib.showAlbumList({ sort: 'album', genre: null, year: null, type: 'all' });
        answer(requests(http, 'albums')[0], { albums_loop: [{ id: 1, album: 'A' }] });
        lib.showAlbum(1);
        TestBed.tick();
        requests(http, 'albums', 0, 1)[0].flush('boom', { status: 500, statusText: 'Server Error' });
        answer(requests(http, 'titles')[0], { count: 0 });
        await settled();
        expect(lib.albumStatus()).toBe('error');
        expect(lib.shownAlbum()?.title).toBe('A');

        lib.album.reload();
        TestBed.tick();
        answer(requests(http, 'albums', 0, 1)[0], { albums_loop: [{ id: 1, album: 'A' }], count: 1 });
        answer(requests(http, 'titles')[0], { titles_loop: [{ id: 10, title: 'a1' }], count: 1 });
        await settled();
        expect(lib.albumStatus()).toBe('ready');
        expect(lib.albumTracks()).toHaveLength(1);
      });

      it('an artist the server does not know, a failed playlist, a playlist without its name: not found', async () => {
        const lib = TestBed.inject(LibraryStore);
        lib.showArtist(99999, 'composer');
        lib.showPlaylist(5);
        TestBed.tick();
        const [albums] = requests(http, 'albums');
        expect(command(albums)).toContain('role_id:COMPOSER');
        answer(albums, { count: 0 });
        answer(requests(http, 'artists')[0], { count: 0 });
        requests(http, 'playlists', 'tracks')[0].error(new ProgressEvent('error'), { status: 502 });
        await settled();
        expect(lib.artistStatus()).toBe('notFound');
        expect(lib.shownArtist()).toBeNull();
        expect(lib.playlistStatus()).toBe('error');

        lib.playlist.reload();
        TestBed.tick();
        answer(requests(http, 'playlists', 'tracks')[0], { count: 0 });
        await settled();
        expect(lib.playlistStatus()).toBe('notFound');

        lib.showPlaylist(6);
        TestBed.tick();
        answer(requests(http, 'playlists', 'tracks')[0], { __playlistTitle: 'Mix', count: 1, playlisttracks_loop: [{ id: 3, title: 't' }] });
        await settled();
        expect(lib.playlistStatus()).toBe('ready');
        expect(lib.shownPlaylist()?.title).toBe('Mix');
      });

      it('a scan with the album page open: the album is read again and stays shown meanwhile, no list is read', async () => {
        const lib = TestBed.inject(LibraryStore);
        await TestBed.inject(Router).navigateByUrl('/albums/1');
        lib.showAlbum(1);
        TestBed.tick();
        answer(requests(http, 'albums', 0, 1)[0], { albums_loop: [{ id: 1, album: 'A' }], count: 1 });
        answer(requests(http, 'titles')[0], { titles_loop: [{ id: 10, title: 'a1' }], count: 1 });
        await settled();

        lib.reloadAll();
        TestBed.tick();
        expect(lib.albumStatus()).toBe('ready');                  // the old album while the new one is on its way
        expect(lib.albumTracks()).toHaveLength(1);
        expect(requests(http, 'albums', 0, ALL_COUNT)).toHaveLength(0);
        answer(requests(http, 'albums', 0, 1)[0], { albums_loop: [{ id: 1, album: 'A' }], count: 1 });
        answer(requests(http, 'titles')[0], { titles_loop: [{ id: 10, title: 'a1' }, { id: 11, title: 'a2' }], count: 2 });
        await settled();
        expect(lib.albumTracks()).toHaveLength(2);
        expect(requests(http, 'titles')).toHaveLength(0);         // read once

        lib.showAlbum(null);                                      // the page is left: not read again after a scan
        TestBed.tick();
        lib.reloadAll();
        TestBed.tick();
        expect(requests(http, 'titles')).toHaveLength(0);
      });
    });

    describe('the counts of the navigation', () => {
      it('albums from serverstatus, album artists and playlists counted: a genre filter changes none of them', async () => {
        const lib = TestBed.inject(LibraryStore);
        status({ 'info total albums': 1380 });
        lib.ensureCounts();
        TestBed.tick();
        const [artists] = requests(http, 'artists', 0, 1);
        expect(command(artists)).toContain('role_id:ALBUMARTIST');
        answer(artists, { count: 412, artists_loop: [] });
        answer(requests(http, 'playlists', 0, 1)[0], { count: 7 });
        await settled();

        lib.showAlbumList({ sort: 'album', genre: 12, year: null, type: 'all' });
        answer(requests(http, 'albums')[0], { albums_loop: [{ id: 1, album: 'Blue' }] });
        lib.showArtistList('composer');
        answer(requests(http, 'artists')[0], { artists_loop: [{ id: 2, artist: 'Bach' }] });

        expect(lib.albums()).toHaveLength(1);
        expect(lib.albumCount()).toBe(1380);
        expect(lib.artistCount()).toBe(412);
        expect(lib.playlistCount()).toBe(7);
      });
    });
  });

  describe('the lists as a URL names them', () => {
    it('sort, filters and type of the album list; what is none of them counts as not given', () => {
      expect(albumListOf(convertToParamMap({ sort: 'yearalbum', genre: '12', year: '1999', type: 'compilation' })))
        .toEqual({ sort: 'yearalbum', genre: 12, year: 1999, type: 'compilation' });
      expect(albumListOf(convertToParamMap({ sort: 'loud', genre: 'abc', year: '19x9', type: 'live' })))
        .toEqual({ sort: 'album', genre: null, year: null, type: 'all' });
      expect(albumListOf(convertToParamMap({}))).toEqual({ sort: 'album', genre: null, year: null, type: 'all' });
    });

    it('the role of the artist list: one the server knows, else none', () => {
      expect(artistRoleOf('composer')).toBe('composer');
      expect(artistRoleOf('foo')).toBeNull();
      expect(artistRoleOf(null)).toBeNull();
    });
  });

  describe('SearchStore', () => {
    it('one query per kind with the term; the answers become the hits with their counts', () => {
      const search = TestBed.inject(SearchStore);

      search.show(' Miles ', null);

      const [artists] = requests(http, 'artists');
      const [albums] = requests(http, 'albums');
      const [titles] = requests(http, 'titles');
      expect(command(artists)).toEqual(expect.arrayContaining([0, SEARCH_OVERVIEW, 'search:Miles']));
      expect(command(artists).some(w => String(w).startsWith('role_id:') && String(w).includes('COMPOSER'))).toBe(true);
      expect(command(albums)).toContain('search:Miles');
      expect(command(titles)).toContain('search:Miles');
      expect(search.status()).toBe('loading');

      answer(artists, { artists_loop: [{ id: 7, artist: 'Miles Davis' }], count: 1 });
      answer(albums, { albums_loop: [{ id: 3, album: 'Miles Ahead', artist: 'Miles Davis' }], count: '14' });
      answer(titles, { titles_loop: [{ id: 99, title: 'Milestones', artist: 'Miles Davis', album: 'Milestones', duration: 345.6 }], count: 2 });

      expect(search.status()).toBe('ready');
      expect(search.artists().items.map(a => a.name)).toEqual(['Miles Davis']);
      expect(search.albums().count).toBe(14);
      expect(search.tracks().items[0]).toMatchObject({ title: 'Milestones', album: 'Milestones', duration: 345 });
    });

    it('a term shorter than two characters: no request, no hits', () => {
      const search = TestBed.inject(SearchStore);
      search.show('a', null);
      expect(http.match('/jsonrpc.js')).toHaveLength(0);
      expect(search.status()).toBe('ready');
      expect(search.tracks().items).toEqual([]);
    });

    it('"show all" of one kind: only that query, with the bigger page; the same again: no request', () => {
      const search = TestBed.inject(SearchStore);
      search.show('blue', 'tracks');
      expect(requests(http, 'artists')).toHaveLength(0);
      expect(requests(http, 'albums')).toHaveLength(0);
      const [titles] = requests(http, 'titles');
      expect(command(titles)).toEqual(expect.arrayContaining([0, SEARCH_ALL, 'search:blue']));
      answer(titles, { titles_loop: [], count: 0 });

      search.show('blue', 'tracks');
      expect(http.match('/jsonrpc.js')).toHaveLength(0);
    });

    it('a newer search does not cancel the older one (the server would lose its database), its late answer is dropped', () => {
      const search = TestBed.inject(SearchStore);
      search.show('mil', 'artists');
      const [old] = requests(http, 'artists');
      search.show('miles', 'artists');
      const [newer] = requests(http, 'artists');

      expect(old.cancelled).toBe(false);
      answer(newer, { artists_loop: [{ id: 7, artist: 'Miles Davis' }], count: 1 });
      answer(old, { artists_loop: [{ id: 8, artist: 'Mildred Bailey' }], count: 1 });
      expect(search.artists().items.map(a => a.name)).toEqual(['Miles Davis']);
      expect(search.status()).toBe('ready');
    });

    it('the lists of the library carry no search any more', () => {
      const lib = TestBed.inject(LibraryStore);
      lib.showAlbumList({ sort: 'new', genre: null, year: null, type: 'all' });
      lib.ensureArtists();
      lib.showPlaylistList();
      for (const req of http.match('/jsonrpc.js')) {
        expect(command(req).some(w => String(w).startsWith('search:'))).toBe(false);
      }
    });
  });

  describe('RandomMixStore', () => {
    function shown(): RandomMixStore {
      const players = TestBed.inject(PlayerStore);
      players.players.set([{ ...EMPTY_PLAYER, playerid: 'aa:bb' }]);
      players.activePlayerId.set('aa:bb');
      const store = TestBed.inject(RandomMixStore);
      store.show();
      return store;
    }

    it('the mix that goes on and the genres: select all and none are no genres', () => {
      const store = shown();
      answer(requests(http, 'randomplayisactive')[0], { _randomplayisactive: 'album' });
      answer(requests(http, 'randomplaygenrelist')[0], { count: 4, item_loop: [
        { text: 'Select All' }, { text: 'Select None' }, { text: 'Jazz', checkbox: 1 }, { text: 'Rock', checkbox: 0 }
      ] });

      expect(store.active()).toBe('album');
      expect(store.genres()).toEqual([{ name: 'Jazz', included: true }, { name: 'Rock', included: false }]);
    });

    it('no mix: randomplayisactive answers ""', () => {
      const store = shown();
      answer(requests(http, 'randomplayisactive')[0], { _randomplayisactive: '' });
      expect(store.active()).toBeNull();
    });

    it('a mix starts with the LMS mode, a genre switches with randomplaychoosegenre', () => {
      const store = shown();
      answer(requests(http, 'randomplaygenrelist')[0], { item_loop: [{ text: 'Rock', checkbox: 0 }] });

      store.start('contributor');
      const [start] = requests(http, 'randomplay', 'contributors');
      expect(start).toBeDefined();
      answer(start, {});
      expect(store.active()).toBe('contributor');

      store.setGenre(store.genres()[0], true);
      expect(store.genres()[0].included).toBe(true);
      expect(requests(http, 'randomplaychoosegenre', 'Rock', 1).length).toBe(1);
    });
  });

  describe('FavoritesStore', () => {
    const three = { loop_loop: [
      { id: 'abcd1234.0', name: 'FM4', url: 'http://fm4' },
      { id: 'abcd1234.1', name: 'Ö1', url: 'http://oe1' },
      { id: 'abcd1234.2', name: 'Radio Wien', url: 'http://wien' }
    ] };

    it('drag and drop: the new order at once, favorites move from_id: to_id:, then the list again', () => {
      const favs = TestBed.inject(FavoritesStore);
      favs.load();
      answer(requests(http, 'favorites', 'items')[0], three);

      favs.move(0, 2);

      expect(favs.favorites().map(f => f.title)).toEqual(['Ö1', 'Radio Wien', 'FM4']);
      const [move] = requests(http, 'favorites', 'move');
      expect(command(move)).toEqual(['favorites', 'move', 'from_id:0', 'to_id:2']);
      answer(move, {});
      expect(requests(http, 'favorites', 'items')).toHaveLength(1);
    });

    it('the server fails: the old order comes back', () => {
      const favs = TestBed.inject(FavoritesStore);
      favs.load();
      answer(requests(http, 'favorites', 'items')[0], three);

      favs.move(2, 0);
      expect(favs.favorites()[0].title).toBe('Radio Wien');
      requests(http, 'favorites', 'move')[0].flush('boom', { status: 500, statusText: 'Server Error' });

      expect(favs.favorites().map(f => f.title)).toEqual(['FM4', 'Ö1', 'Radio Wien']);
    });

    it('a folder: its entries with item_id, sorting inside it moves by paths', () => {
      const favs = TestBed.inject(FavoritesStore);
      favs.showFolder('2');
      const [items] = requests(http, 'favorites', 'items').filter(r => command(r).includes('item_id:2'));
      expect(command(items)).toContain('want_url:1');
      answer(items, { title: 'Klassik', loop_loop: [
        { id: 'abcd1234.2.0', name: 'Ö1', url: 'http://oe1' },
        { id: 'abcd1234.2.1', name: 'BR-Klassik', url: 'http://brk' }
      ] });
      http.match('/jsonrpc.js').forEach(r => answer(r, { loop_loop: [{ id: 'abcd1234.2', name: 'Klassik', hasitems: 1 }] }));

      expect(favs.favorites().map(f => f.id)).toEqual(['2.0', '2.1']);
      expect(favs.trail()).toEqual([{ id: '2', title: 'Klassik', depth: 1 }]);

      favs.move(1, 0);
      expect(command(requests(http, 'favorites', 'move')[0])).toEqual(['favorites', 'move', 'from_id:2.1', 'to_id:2.0']);
    });

    it('into a folder: to its end, the card leaves the open folder at once', () => {
      const favs = TestBed.inject(FavoritesStore);
      favs.load();
      answer(requests(http, 'favorites', 'items')[0], three);

      favs.moveTo(favs.favorites()[0], '2');

      expect(favs.favorites().map(f => f.title)).toEqual(['Ö1', 'Radio Wien']);
      expect(command(requests(http, 'favorites', 'move')[0])).toEqual(['favorites', 'move', 'from_id:0', 'to_id:2.9999']);
    });

    it('a new folder in the open folder: favorites addlevel at its end', () => {
      const favs = TestBed.inject(FavoritesStore);
      favs.showFolder('1');
      http.match('/jsonrpc.js').forEach(r => answer(r, { loop_loop: [] }));
      favs.openAddFolderModal();
      http.match('/jsonrpc.js').forEach(r => answer(r, { loop_loop: [] }));
      favs.newFavoriteTitle.set('Nachrichten');

      favs.confirmAddFavorite();

      expect(command(requests(http, 'favorites', 'addlevel')[0])).toEqual(['favorites', 'addlevel', 'title:Nachrichten', 'item_id:1.9999']);
    });

    it('the heart: favorites add url: title: type:, again favorites delete url:', async () => {
      const favs = TestBed.inject(FavoritesStore);
      const url = 'db:album.title=Kind%20of%20Blue';

      const saving = favs.toggleFavorite(url, 'Kind of Blue', 'playlist', false);
      const [add] = requests(http, 'favorites', 'add');
      expect(command(add)).toEqual(['favorites', 'add', `url:${url}`, 'title:Kind of Blue', 'type:playlist']);
      answer(add, { count: 1 });
      expect(await saving).toBe(true);

      const removing = favs.toggleFavorite(url, 'Kind of Blue', 'playlist', true);
      const [del] = requests(http, 'favorites', 'delete');
      expect(command(del)).toEqual(['favorites', 'delete', `url:${url}`]);
      answer(del, {});
      expect(await removing).toBe(false);
    });

    it('the insertion mark: before a card further down counts one less (the card leaves its place first)', () => {
      expect(dropIndex(0, 2)).toBe(1);   // A B C, A before C → B A C
      expect(dropIndex(0, 3)).toBe(2);   // A behind the last → B C A
      expect(dropIndex(2, 0)).toBe(0);   // C before A → C A B
      expect(dropIndex(1, 1)).toBe(1);   // before itself: stays
      expect(dropIndex(1, 2)).toBe(1);   // behind itself: stays
    });

    it('dropped at its own place: no request', () => {
      const favs = TestBed.inject(FavoritesStore);
      favs.load();
      answer(requests(http, 'favorites', 'items')[0], three);
      favs.move(1, 1);
      expect(requests(http, 'favorites', 'move')).toHaveLength(0);
    });
  });

  describe('late answers: an answer to an older question never replaces a newer one, also not a failure', () => {
    /** a failure of the server itself (no lost connection) */
    function fail(req: TestRequest): void {
      req.flush('boom', { status: 500, statusText: 'Server Error' });
    }

    /** two players, the first active */
    function twoPlayers(): PlayerStore {
      const players = TestBed.inject(PlayerStore);
      players.players.set([{ ...EMPTY_PLAYER, playerid: 'aa:aa' }, { ...EMPTY_PLAYER, playerid: 'bb:bb' }]);
      players.activePlayerId.set('aa:aa');
      return players;
    }

    /** the player of a request */
    function playerOf(req: TestRequest): string {
      return (req.request.body as { params: [string, unknown[]] }).params[0];
    }

    it('all albums, then a genre: the answer for all comes last, the genre stays', () => {
      const lib = TestBed.inject(LibraryStore);
      lib.showAlbumList({ sort: 'album', genre: null, year: null, type: 'all' });
      lib.showAlbumList({ sort: 'album', genre: 12, year: null, type: 'all' });
      const [all, genre] = requests(http, 'albums');

      answer(genre, { albums_loop: [{ id: 2, album: 'Jazz only' }] });
      answer(all, { albums_loop: [{ id: 1, album: 'Any' }, { id: 2, album: 'Jazz only' }] });
      expect(lib.albums().map(a => a.title)).toEqual(['Jazz only']);

      lib.showAlbumList({ sort: 'album', genre: null, year: null, type: 'all' });
      lib.showAlbumList({ sort: 'album', genre: 12, year: null, type: 'all' });
      const [all2, genre2] = requests(http, 'albums');
      answer(genre2, { albums_loop: [{ id: 2, album: 'Jazz only' }] });
      fail(all2);
      expect(lib.albumsStatus()).toBe('ready');
    });

    it('one role, then another: the answer for the first comes last, the second stays', () => {
      const lib = TestBed.inject(LibraryStore);
      lib.showArtistList('composer');
      lib.showArtistList('conductor');
      const [composers, conductors] = requests(http, 'artists');

      answer(conductors, { artists_loop: [{ id: 2, artist: 'Karajan' }] });
      answer(composers, { artists_loop: [{ id: 1, artist: 'Bach' }] });
      expect(lib.artists().map(a => a.name)).toEqual(['Karajan']);
    });

    it('one folder, then another: the late answer or failure of the first leaves the second', () => {
      const lib = TestBed.inject(LibraryStore);
      lib.loadFolder('1', 'A');
      lib.loadFolder('2', 'B');
      const [first, second] = requests(http, 'mediafolder');

      answer(second, { folder_loop: [{ id: 21, filename: 'b.flac', type: 'track' }] });
      answer(first, { folder_loop: [{ id: 11, filename: 'a.flac', type: 'track' }, { id: 12, filename: 'c', type: 'folder' }] });
      expect(lib.folderEntries().map(e => e.name)).toEqual(['b.flac']);
      expect(lib.foldersStatus()).toBe('ready');

      lib.loadFolder('1', 'A', 0);
      lib.loadFolder('2', 'B');
      const [first2, second2] = requests(http, 'mediafolder');
      answer(second2, { folder_loop: [{ id: 21, filename: 'b.flac', type: 'track' }] });
      fail(first2);
      expect(lib.folderEntries().map(e => e.name)).toEqual(['b.flac']);
      expect(lib.foldersStatus()).toBe('ready');
    });

    it('another folder: the entries of the one before go at once; it fails: the state says so, a retry reads it', () => {
      const lib = TestBed.inject(LibraryStore);
      lib.loadFolder('1', 'A');
      answer(requests(http, 'mediafolder')[0], { folder_loop: [{ id: 11, filename: 'a.flac', type: 'track' }] });

      lib.loadFolder('2', 'B');
      expect(lib.folderEntries()).toEqual([]);
      expect(lib.foldersStatus()).toBe('loading');
      fail(requests(http, 'mediafolder')[0]);
      expect(lib.foldersStatus()).toBe('error');

      lib.reloadList('folders');
      expect(lib.foldersStatus()).toBe('loading');
      answer(requests(http, 'mediafolder')[0], { folder_loop: [] });
      expect(lib.foldersStatus()).toBe('ready');
    });

    it('the playlists fail: the state says so, a retry reads them', () => {
      const lib = TestBed.inject(LibraryStore);
      lib.showPlaylistList();
      fail(requests(http, 'playlists', 0, 500)[0]);
      expect(lib.playlistsStatus()).toBe('error');

      lib.reloadList('playlists');
      expect(lib.playlistsStatus()).toBe('loading');
      answer(requests(http, 'playlists', 0, 500)[0], { playlists_loop: [{ id: 1, playlist: 'Mix' }] });
      expect(lib.playlistsStatus()).toBe('ready');
      expect(lib.playlists().map(p => p.title)).toEqual(['Mix']);
    });

    it('the alarms of the player before the switch come late: dropped; the last player gone: nothing comes back', () => {
      const players = twoPlayers();
      const alarms = TestBed.inject(AlarmsStore);
      alarms.show();
      const old = http.match(r => r.url === '/jsonrpc.js');
      players.activePlayerId.set('bb:bb');
      TestBed.tick();
      const current = http.match(r => r.url === '/jsonrpc.js');
      expect(current.every(req => playerOf(req) === 'bb:bb')).toBe(true);

      for (const req of current) {
        const words = command(req);
        if (words[0] === 'alarms') answer(req, { alarms_loop: [{ id: 'b1', time: 25200, dow: '1,2', enabled: 1 }] });
        else if (words[1] === 'schema') answer(req, { id: 'alarms', scope: 'player', title: 'B', fields: [] });
        else if (words[1] === 'get') answer(req, { values: { volume: 20 } });
        else answer(req, { item_loop: [] });
      }
      for (const req of old) {
        const words = command(req);
        if (words[0] === 'alarms') answer(req, { alarms_loop: [{ id: 'a1', time: 3600, dow: '0', enabled: 1 }] });
        else if (words[1] === 'schema') fail(req);
        else if (words[1] === 'get') answer(req, { values: { volume: 90 } });
        else answer(req, { item_loop: [] });
      }
      expect(alarms.alarms().map(a => a.id)).toEqual(['b1']);
      expect(alarms.settingsForm()?.title).toBe('B');
      expect(alarms.settingsValues()).toEqual({ volume: 20 });

      const pending = (() => {
        alarms.load('bb:bb');
        return http.match(r => r.url === '/jsonrpc.js');
      })();
      players.players.set([]);
      players.activePlayerId.set('');
      TestBed.tick();
      for (const req of pending) {
        if (command(req)[0] === 'alarms') answer(req, { alarms_loop: [{ id: 'b2', time: 0, dow: '0', enabled: 1 }] });
        else answer(req, {});
      }
      expect(alarms.alarms()).toEqual([]);
    });

    it('the settings of the player: the last player gone empties them, its late answer does not come back', () => {
      const players = twoPlayers();
      const settings = TestBed.inject(SettingsStore);
      settings.show();
      const [schema] = requests(http, 'settings', 'schema', 'player');
      const [values] = requests(http, 'settings', 'get', 'player');
      answer(schema, { id: 'player', scope: 'player', title: 'General', fields: [{ key: 'name', type: 'string' }] });
      answer(values, { values: { name: 'Radio' } });
      expect(settings.forms().player?.title).toBe('General');

      players.players.set([]);
      players.activePlayerId.set('');
      TestBed.tick();
      expect(settings.forms().player).toBeNull();
      expect(settings.values().player).toEqual({});

      twoPlayers();
      TestBed.tick();
      const [late] = requests(http, 'settings', 'schema', 'player');
      const [lateValues] = requests(http, 'settings', 'get', 'player');
      players.players.set([]);
      players.activePlayerId.set('');
      TestBed.tick();

      answer(late, { id: 'player', scope: 'player', title: 'Late', fields: [] });
      answer(lateValues, { values: { name: 'Radio' } });
      expect(settings.forms().player).toBeNull();
      expect(settings.values().player).toEqual({});
    });

    it('one plugin, then another: the schema and a failure of the first come late, the second stays', () => {
      TestBed.inject(PlayerStore);
      const plugins = TestBed.inject(PluginsStore);
      plugins.select('first');
      plugins.select('second');
      const [firstSchema, secondSchema] = requests(http, 'pluginsettings', 'schema');
      const [firstValues, secondValues] = requests(http, 'pluginsettings', 'get');

      answer(secondSchema, { id: 'second', active: 1, areas: [], actions: [] });
      answer(secondValues, { server: { on: true } });
      answer(firstSchema, { id: 'first', active: 1, areas: [], actions: [] });
      fail(firstValues);
      expect(plugins.schema()?.id).toBe('second');
      expect(plugins.values()).toEqual({ server: { on: true } });
    });

    it('the same folder of favorites read twice (after a move): the older answer comes last and is dropped', () => {
      const favs = TestBed.inject(FavoritesStore);
      favs.showFolder('');
      favs.load();
      const [older, newer] = requests(http, 'favorites', 'items');

      answer(newer, { loop_loop: [{ id: '0', name: 'FM4', url: 'http://fm4', isaudio: 1 }, { id: '1', name: 'Oe1', url: 'http://oe1', isaudio: 1 }] });
      answer(older, { loop_loop: [{ id: '0', name: 'Oe1', url: 'http://oe1', isaudio: 1 }] });
      expect(favs.favorites().map(f => f.title)).toEqual(['FM4', 'Oe1']);
    });

    it('the mix of the player before the switch comes late: dropped', () => {
      const players = twoPlayers();
      const mix = TestBed.inject(RandomMixStore);
      mix.show();
      const [old] = requests(http, 'randomplayisactive');
      players.activePlayerId.set('bb:bb');
      TestBed.tick();
      const [current] = requests(http, 'randomplayisactive');

      answer(current, { _randomplayisactive: '' });
      answer(old, { _randomplayisactive: 'album' });
      expect(mix.active()).toBeNull();
    });
  });

  describe('the connection', () => {
    it('no answer: the server is gone and the list failed; an answer: back, the lists are read again', () => {
      const lib = TestBed.inject(LibraryStore);
      const health = TestBed.inject(ServerHealth);
      lib.showAlbumList({ sort: 'album', genre: null, year: null, type: 'all' });
      expect(lib.albumsStatus()).toBe('loading');

      requests(http, 'albums')[0].error(new ProgressEvent('error'), { status: 0 });
      expect(health.offline()).toBe(true);
      expect(lib.albumsStatus()).toBe('error');
      TestBed.tick();                                             // the effects see the loss

      health.answered();
      TestBed.tick();
      expect(health.offline()).toBe(false);
      expect(requests(http, 'albums', 0).length).toBeGreaterThan(0);
    });

    it('an error of the server itself (500) is no lost connection', () => {
      TestBed.inject(LibraryStore).showAlbumList({ sort: 'album', genre: null, year: null, type: 'all' });
      requests(http, 'albums')[0].flush('boom', { status: 500, statusText: 'Server Error' });
      expect(TestBed.inject(ServerHealth).offline()).toBe(false);
    });

    it('Cometd lost after it was connected is offline, before its first connection not', () => {
      const health = TestBed.inject(ServerHealth);
      expect(health.offline()).toBe(false);
      health.live(true);
      health.live(false);
      expect(health.offline()).toBe(true);
      health.live(true);
      expect(health.offline()).toBe(false);
    });
  });

  describe('SettingsStore (the pages from the server, settings schema|get|set)', () => {
    const libraryForm = {
      id: 'library', scope: 'server', title: 'Library',
      fields: [
        { key: 'library', type: 'record', label: 'Library', help: 'Folders', fields: [
          { key: 'folders', type: 'list', label: 'Music folders', items: { type: 'path' } }] },
        { key: 'rescan', type: 'record', label: 'Rescan', fields: [
          { key: 'scheduled', type: 'boolean', label: 'Every day' }] }
      ]
    };
    const serverForm = {
      id: 'server', scope: 'server', title: 'Server',
      fields: [
        { key: 'text', type: 'record', label: 'Language', fields: [
          { key: 'language', type: 'string', label: 'Language', options: [{ value: 'DE', label: 'Deutsch (DE)' }, { value: 'EN', label: 'English (EN)' }] }] }
      ]
    };

    it('the pages are the records of the form of the tab, in its order, with their labels; values per page', () => {
      const settings = TestBed.inject(SettingsStore);

      settings.show();
      answer(requests(http, 'settings', 'schema', 'library')[0], libraryForm);
      answer(requests(http, 'settings', 'get', 'library')[0], { values: { library: { folders: ['C:\\music'] } } });
      answer(requests(http, 'settings', 'schema', 'server')[0], serverForm);
      answer(requests(http, 'settings', 'get', 'server')[0], { values: { text: { language: 'EN' } } });

      expect(settings.scopedPages().map(p => [p.id, p.title, p.prefix])).toEqual([['library', 'Library', 'library.'], ['rescan', 'Rescan', 'rescan.']]);
      expect(settings.currentPage()?.id).toBe('library');
      expect(settings.pageValues('library', settings.currentPage()!)).toEqual({ folders: ['C:\\music'] });

      settings.selectSettingsScope('server');
      expect(settings.scopedPages().map(p => p.id)).toEqual(['text']);
      expect(settings.pageValues('server', settings.currentPage()!)).toEqual({ language: 'EN' });
    });

    it('a change goes as <path>:<value> to settings set; taken: the values are read again', async () => {
      const settings = TestBed.inject(SettingsStore);

      const done = settings.setValue('library', 'library.folders', JSON.stringify(['C:\\music', 'm:\\CDs\\']), 'Music folders');
      const [req] = requests(http, 'settings', 'set', 'library');
      expect(command(req)[3]).toBe('library.folders:["C:\\\\music","m:\\\\CDs\\\\"]');
      answer(req, { ok: 1 });
      await done;

      expect(requests(http, 'settings', 'get', 'library')).toHaveLength(1);
      expect(settings.errorsOf('library')).toEqual({});
    });

    it('a refused value: the error of the server at its field, nothing else; the values are read again', async () => {
      const settings = TestBed.inject(SettingsStore);

      const done = settings.setValue('library', 'library.folders', '["Music"]', 'Music folders');
      answer(requests(http, 'settings', 'set', 'library')[0],
        { error: 'invalid', field_errors: { 'library.folders': 'A music folder must be an absolute path' } });
      await done;

      expect(settings.errorsOf('library')).toEqual({ 'library.folders': 'A music folder must be an absolute path' });
      expect(settings.errorsOf('server')).toEqual({});
      expect(requests(http, 'settings', 'get', 'library')).toHaveLength(1);
    });

    it('the language: the WebUI follows it, and the descriptions come again in it', async () => {
      const settings = TestBed.inject(SettingsStore);
      const i18n = TestBed.inject(I18nService);
      let loaded!: () => void;
      const use = vi.spyOn(i18n, 'use').mockImplementation(language => new Promise<void>(resolve => {
        loaded = () => {
          i18n.language.set(language);
          resolve();
        };
      }));

      const done = settings.setValue('server', 'text.language', 'EN', 'Language');
      answer(requests(http, 'settings', 'set', 'server')[0], { ok: 1 });
      await settled();
      expect(use).toHaveBeenCalledWith('en');
      expect(requests(http, 'settings', 'schema', 'server')).toHaveLength(0);   // not before the texts are there

      loaded();
      await done;
      const [schema] = requests(http, 'settings', 'schema', 'server');
      expect(schema.request.headers.get('Accept-Language')).toBe('EN');
    });

    it('the player: its form for the active player; the fields without a record are the first page', () => {
      const settings = TestBed.inject(SettingsStore);
      const players = TestBed.inject(PlayerStore);
      players.players.set([{ ...EMPTY_PLAYER, playerid: 'aa:bb', model: 'boom' }]);
      players.activePlayerId.set('aa:bb');

      settings.loadPlayerSettings('aa:bb');
      const [schema] = requests(http, 'settings', 'schema', 'player');
      expect((schema.request.body as { params: [string, unknown[]] }).params[0]).toBe('aa:bb');
      answer(schema, { id: 'player', scope: 'player', title: 'General', fields: [
        { key: 'name', type: 'string', label: 'Name of the player' },
        { key: 'audio', type: 'record', label: 'Audio', fields: [{ key: 'bass', type: 'integer', min: -23, max: 23 }] }] });
      answer(requests(http, 'settings', 'get', 'player')[0], { values: { name: 'Boom', audio: { bass: 0 } } });

      settings.selectSettingsScope('player');
      expect(settings.scopedPages().map(p => p.id)).toEqual(['general', 'audio']);
      expect(settings.pageValues('player', settings.scopedPages()[0])).toEqual({ name: 'Boom', audio: { bass: 0 } });
      expect(settings.pageValues('player', settings.scopedPages()[1])).toEqual({ bass: 0 });
    });

    it('the settings of all alarms: the form of the server for the active player, no playerpref; errors at the field', async () => {
      const alarms = TestBed.inject(AlarmsStore);
      const players = TestBed.inject(PlayerStore);
      players.players.set([{ ...EMPTY_PLAYER, playerid: 'aa:bb', model: 'boom' }]);
      players.activePlayerId.set('aa:bb');

      alarms.show();
      answer(requests(http, 'settings', 'schema', 'alarms')[0], { id: 'alarms', scope: 'player', title: 'Settings for all alarms',
        fields: [{ key: 'enabled', type: 'boolean', label: 'Alarms on' },
          { key: 'timeout', type: 'duration', unit: 'minutes', min: 1, optional: 1, none: 'never', label: 'Stop after' }] });
      answer(requests(http, 'settings', 'get', 'alarms')[0], { values: { enabled: false, timeout: null } });
      expect(alarms.settingsForm()?.fields.map(f => f.key)).toEqual(['enabled', 'timeout']);
      expect(alarms.allOff()).toBe(true);
      expect(requests(http, 'playerpref')).toHaveLength(0);

      const refused = alarms.setSetting('timeout', 'PT30S');
      answer(requests(http, 'settings', 'set', 'alarms')[0], { error: 'invalid', field_errors: { timeout: 'At least 1' } });
      await refused;
      expect(alarms.settingsErrors()).toEqual({ timeout: 'At least 1' });
      answer(requests(http, 'settings', 'get', 'alarms')[0], { values: { enabled: false, timeout: null } });

      const taken = alarms.setSetting('enabled', '1');
      const [set] = requests(http, 'settings', 'set', 'alarms');
      expect(command(set)[3]).toBe('enabled:1');
      answer(set, { ok: 1 });
      await taken;
      answer(requests(http, 'settings', 'get', 'alarms')[0], { values: { enabled: true, timeout: null } });
      expect(alarms.allOff()).toBe(false);
      // as on the settings pages: the error of a field stays until that field is changed
      expect(alarms.settingsErrors()).toEqual({ timeout: 'At least 1' });
      const never = alarms.setSetting('timeout', '');
      answer(requests(http, 'settings', 'set', 'alarms')[0], { ok: 1 });
      await never;
      expect(alarms.settingsErrors()).toEqual({});
    });

    it('changing an alarm shuffle mode sends alarm update with shufflemode and reloads', () => {
      const alarms = TestBed.inject(AlarmsStore);
      const players = TestBed.inject(PlayerStore);
      players.players.set([{ ...EMPTY_PLAYER, playerid: 'aa:bb', model: 'boom' }]);
      players.activePlayerId.set('aa:bb');

      alarms.show();
      for (const req of http.match(r => r.url === '/jsonrpc.js')) {
        if (command(req)[0] === 'alarms') {
          answer(req, { alarms_loop: [{ id: 'a1', time: 25200, dow: '1,2', enabled: 1, shufflemode: 0 }] });
        } else {
          answer(req, {});
        }
      }
      expect(alarms.alarms()[0].shuffleMode).toBe(0);

      alarms.updateAlarmShuffle(alarms.alarms()[0], 1);
      expect(alarms.alarms()[0].shuffleMode).toBe(1);
      const [update] = requests(http, 'alarm', 'update');
      expect(command(update)).toEqual(['alarm', 'update', 'id:a1', 'shufflemode:1']);
      answer(update, { id: 'a1' });

      const [reloaded] = requests(http, 'alarms');
      answer(reloaded, { alarms_loop: [{ id: 'a1', time: 25200, dow: '1,2', enabled: 1, shufflemode: 1 }] });
      expect(alarms.alarms()[0].shuffleMode).toBe(1);
    });

    describe('the scan', () => {
      const status = (player: PlayerStore, rescan: number) =>
        player.serverStatus.set({ 'info total albums': 1, 'info total artists': 1, 'info total songs': 1,
          rescan } as ServerStatusAnswer);

      beforeEach(() => vi.useFakeTimers());
      afterEach(() => vi.useRealTimers());

      it('runs as the server says, whoever started it; the progress is polled only meanwhile, the end is told', () => {
        const settings = TestBed.inject(SettingsStore);
        const player = TestBed.inject(PlayerStore);
        const shown = vi.spyOn(TestBed.inject(ToastService), 'show');
        TestBed.tick();
        expect(settings.scannerRunning()).toBe(false);
        expect(requests(http, 'rescanprogress')).toHaveLength(0);

        status(player, 1);                                        // a scan of someone else (push)
        TestBed.tick();
        expect(settings.scannerRunning()).toBe(true);
        answer(requests(http, 'rescanprogress')[0], { rescan: 1, steps: 'directory', directory: 42 });
        expect(settings.scannerProgress()).toBe(42);
        vi.advanceTimersByTime(1500);
        answer(requests(http, 'rescanprogress')[0], { rescan: 1, steps: 'directory', directory: 60 });
        expect(settings.scannerProgress()).toBe(60);

        status(player, 0);                                        // done (push)
        TestBed.tick();
        expect(settings.scannerRunning()).toBe(false);
        expect(shown).toHaveBeenCalledWith(TestBed.inject(I18nService).t('msg.scan-done'));
        vi.advanceTimersByTime(6000);
        expect(requests(http, 'rescanprogress')).toHaveLength(0);
      });

      it('the server gone during a scan: no more polling until it is back', () => {
        TestBed.inject(SettingsStore);
        const player = TestBed.inject(PlayerStore);
        const health = TestBed.inject(ServerHealth);
        status(player, 1);
        TestBed.tick();
        requests(http, 'rescanprogress')[0].error(new ProgressEvent('error'), { status: 0 });
        expect(health.offline()).toBe(true);
        TestBed.tick();
        vi.advanceTimersByTime(6000);
        expect(requests(http, 'rescanprogress')).toHaveLength(0);
        requests(http, 'serverstatus').forEach(r => answer(r, {}));   // the probe of ServerHealth answers
        TestBed.tick();
        expect(health.offline()).toBe(false);
        expect(requests(http, 'rescanprogress')).toHaveLength(1);
      });

      it('started here: running at once; a scan over before its push ends with the next poll', () => {
        const settings = TestBed.inject(SettingsStore);
        settings.triggerRescan('changes');
        answer(requests(http, 'rescan')[0], {});
        TestBed.tick();
        expect(settings.scannerRunning()).toBe(true);
        answer(requests(http, 'rescanprogress')[0], { rescan: 0 });
        TestBed.tick();
        expect(settings.scannerRunning()).toBe(false);
      });
    });
  });

  describe('FavoritesStore.playFavorite', () => {
    it('the server plays it; refused: a message, no playing of the URL instead', () => {
      const favs = TestBed.inject(FavoritesStore);
      const players = TestBed.inject(PlayerStore);
      const shown = vi.spyOn(TestBed.inject(ToastService), 'show');
      players.players.set([{ ...EMPTY_PLAYER, playerid: 'aa:bb' }]);
      players.activePlayerId.set('aa:bb');

      favs.playFavorite({ id: '3', title: 'FM4', url: 'http://fm4' } as Parameters<FavoritesStore['playFavorite']>[0]);
      const [req] = requests(http, 'favorites', 'playlist', 'play');
      expect(command(req)).toEqual(['favorites', 'playlist', 'play', 'item_id:3']);
      req.flush('boom', { status: 500, statusText: 'Server Error' });

      expect(requests(http, 'playlist', 'play')).toHaveLength(0);
      expect(shown).toHaveBeenCalledWith(TestBed.inject(I18nService).t('msg.not-played'));
    });
  });

  describe('PluginsStore: a change of a setting', () => {
    it('refused without errors at fields, or no answer: the error stands at the field; taken: it goes', async () => {
      const players = TestBed.inject(PlayerStore);
      players.players.set([{ ...EMPTY_PLAYER, playerid: 'aa:bb' }]);
      players.activePlayerId.set('aa:bb');
      const plugins = TestBed.inject(PluginsStore);
      plugins.select('lastfm');
      http.match(r => r.url === '/jsonrpc.js');

      const refused = plugins.setValue('server', 'user', 'x');
      answer(requests(http, 'pluginsettings', 'set')[0], { error: 'not a user' });
      await refused;
      expect(plugins.errorsOf('server')).toEqual({ user: 'not a user' });

      const lost = plugins.setValue('server', 'user', 'y');
      requests(http, 'pluginsettings', 'set')[0].flush('boom', { status: 500, statusText: 'Server Error' });
      await lost;
      expect(plugins.errorsOf('server')).toEqual({ user: TestBed.inject(I18nService).t('msg.no-answer') });

      const taken = plugins.setValue('server', 'user', 'z');
      answer(requests(http, 'pluginsettings', 'set')[0], { ok: 1 });
      await taken;
      expect(plugins.errorsOf('server')).toEqual({});
    });
  });

  describe('PluginsStore: restarting the server', () => {
    it('offers the restart only when the server says it can, and asks for it with restartserver', () => {
      const plugins = TestBed.inject(PluginsStore);
      const [list] = requests(http, 'plugins');
      answer(list, { count: 0, can_restart: 0 });
      expect(plugins.canRestart()).toBe(false);

      plugins.setEnabled({ id: 'demo', name: 'Demo' } as Parameters<PluginsStore['setEnabled']>[0], true);
      answer(requests(http, 'pluginenable')[0], {});
      answer(requests(http, 'plugins')[0], { count: 0, can_restart: 1 });
      expect(plugins.canRestart()).toBe(true);

      plugins.restartServer();
      const [restart] = requests(http, 'restartserver');
      expect(command(restart)).toEqual(['restartserver']);
    });
  });

  describe('PlayerStore: status updates', () => {
    it('resets omitted duration, sleep timer, elapsed time and track index on status pushes', async () => {
      const cometd = TestBed.inject(CometdService) as unknown as CometdStandIn;
      const store = TestBed.inject(PlayerStore);
      await cometd.simulateConnected();
      const onServerStatus = cometd.handlers.get('serverstatus')!;
      onServerStatus({
        players_loop: [{ playerid: 'aa:bb', name: 'Radio', modelname: 'Radio', model: 'baby', connected: 1, power: 1 }]
      });
      const onPlayerStatus = cometd.handlers.get('playerstatus/aabb')!;

      onPlayerStatus({
        mode: 'play',
        time: 45,
        duration: 240,
        will_sleep_in: 900,
        playlist_cur_index: 2,
        playlist_tracks: 3
      });
      expect(store.players()[0]).toMatchObject({
        elapsed: 45,
        duration: 240,
        sleepRemaining: 900,
        currentTrackIndex: 2
      });

      // Switching to a live stream without duration and with no active sleep timer
      onPlayerStatus({
        mode: 'play',
        time: 12,
        playlist_cur_index: 0,
        playlist_tracks: 1
      });
      expect(store.players()[0]).toMatchObject({
        elapsed: 12,
        duration: 0,
        sleepRemaining: 0,
        currentTrackIndex: 0
      });

      // Clearing the queue / stopping omits time and playlist_cur_index
      onPlayerStatus({
        mode: 'stop',
        playlist_tracks: 0
      });
      expect(store.players()[0]).toMatchObject({
        elapsed: 0,
        duration: 0,
        sleepRemaining: 0,
        currentTrackIndex: 0
      });
    });

    it('hides disconnected players (connected: 0), switches active player, and re-subscribes on reconnect', async () => {
      const cometd = TestBed.inject(CometdService) as unknown as CometdStandIn;
      const store = TestBed.inject(PlayerStore);
      await cometd.simulateConnected();
      const onServerStatus = cometd.handlers.get('serverstatus')!;

      onServerStatus({
        players_loop: [
          { playerid: 'aa:bb', name: 'Radio', modelname: 'Radio', model: 'baby', connected: 1, power: 1 },
          { playerid: 'cc:dd', name: 'Boom', modelname: 'Boom', model: 'boom', connected: 1, power: 1 }
        ]
      });
      expect(store.players().map(p => p.playerid)).toEqual(['aa:bb', 'cc:dd']);
      expect(store.activePlayerId()).toBe('aa:bb');
      expect(cometd.handlers.has('playerstatus/aabb')).toBe(true);

      // Radio loses power -> serverstatus pushes connected: 0 while keeping it for 5 min
      onServerStatus({
        players_loop: [
          { playerid: 'aa:bb', name: 'Radio', modelname: 'Radio', model: 'baby', connected: 0, power: 1 },
          { playerid: 'cc:dd', name: 'Boom', modelname: 'Boom', model: 'boom', connected: 1, power: 1 }
        ]
      });
      expect(store.players().map(p => p.playerid)).toEqual(['cc:dd']);
      expect(store.activePlayerId()).toBe('cc:dd');
      expect(cometd.handlers.has('playerstatus/aabb')).toBe(false);

      // Radio reconnects -> reappears and re-subscribes cleanly
      onServerStatus({
        players_loop: [
          { playerid: 'aa:bb', name: 'Radio', modelname: 'Radio', model: 'baby', connected: 1, power: 1 },
          { playerid: 'cc:dd', name: 'Boom', modelname: 'Boom', model: 'boom', connected: 1, power: 1 }
        ]
      });
      expect(store.players().map(p => p.playerid)).toEqual(['aa:bb', 'cc:dd']);
      expect(cometd.handlers.has('playerstatus/aabb')).toBe(true);

      // Boom disconnects via playerstatus push before serverstatus arrives -> hidden at once too
      cometd.handlers.get('playerstatus/ccdd')!({ player_connected: 0 });
      expect(store.players().map(p => p.playerid)).toEqual(['aa:bb']);
      expect(cometd.handlers.has('playerstatus/ccdd')).toBe(false);
    });
  });
});
