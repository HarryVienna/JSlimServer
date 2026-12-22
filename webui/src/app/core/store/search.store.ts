import { Injectable, inject, signal } from '@angular/core';
import { Observable, forkJoin, map, of } from 'rxjs';
import { AlbumsAnswer, ArtistsAnswer, TitlesAnswer } from '../api/lms-raw';
import { num } from '../api/lms-mappers';
import { LmsApiService } from '../api/lms-api.service';
import { AlbumItem, ArtistItem, TrackItem } from '../models/lms.models';
import { ARTIST_ROLE_PARAM } from './library.store';
import { LoadStatus } from '../models/load-status';
import { Latest } from './latest';

/** what the search page shows: all three kinds (null) or all hits of one kind */
export type SearchKind = 'artists' | 'albums' | 'tracks';

/** the hits of one kind: the first ones and how many there are */
export interface SearchHits<T> {
  items: T[];
  count: number;
}

/** a term shorter than this is not searched (one letter finds half the library) */
export const SEARCH_MIN_LENGTH = 2;
/** the hits of each kind on the overview */
export const SEARCH_OVERVIEW = 10;
/** the hits of one kind on its own page ("show all") */
export const SEARCH_ALL = 500;

const NONE = { items: [], count: 0 };

/**
 * The search page (/search?q=…&type=…): artists, albums and tracks whose names match, one query per kind as the
 * lists make them (`artists|albums|titles … search:<term>`). The server matches the names (SearchPatterns, pref
 * searchSubString); a full-text search in the core will make the hits better without a change here. Genres and
 * stations are not searched: genres are a filter of the albums, the radio plugin has a search of its own.
 */
@Injectable({ providedIn: 'root' })
export class SearchStore {
  private api = inject(LmsApiService);

  /** the term and kind of what is shown (or on its way) */
  readonly term = signal<string>('');
  readonly kind = signal<SearchKind | null>(null);
  readonly status = signal<LoadStatus>('ready');

  readonly artists = signal<SearchHits<ArtistItem>>(NONE);
  readonly albums = signal<SearchHits<AlbumItem>>(NONE);
  readonly tracks = signal<SearchHits<TrackItem>>(NONE);

  /** the newest search: the answers of an older one are dropped */
  private readonly latest = new Latest<'search'>();

  /**
   * The search of the URL. The same as shown: nothing (back to the page keeps the hits and their position); a term too
   * short: no hits, no request. The answers of an older search are dropped, so a slow answer never replaces a newer one.
   */
  show(term: string, kind: SearchKind | null): void {
    const words = term.trim();
    if (words === this.term() && kind === this.kind() && this.status() !== 'error') return;
    this.term.set(words);
    this.kind.set(kind);

    if (words.length < SEARCH_MIN_LENGTH) {
      this.latest.drop();
      this.clear();
      this.status.set('ready');
      return;
    }

    const limit = kind ? SEARCH_ALL : SEARCH_OVERVIEW;
    const wants = (k: SearchKind) => kind === null || kind === k;
    this.status.set('loading');
    this.latest.ask('search', forkJoin({
      artists: wants('artists') ? this.findArtists(words, limit) : of(NONE),
      albums: wants('albums') ? this.findAlbums(words, limit) : of(NONE),
      tracks: wants('tracks') ? this.findTracks(words, limit) : of(NONE)
    })).subscribe({
      next: hits => {
        this.artists.set(hits.artists);
        this.albums.set(hits.albums);
        this.tracks.set(hits.tracks);
        this.status.set('ready');
      },
      error: () => {
        this.clear();
        this.status.set('error');
      }
    });
  }

  /** the same search again (after a failure) */
  retry(): void {
    const term = this.term();
    const kind = this.kind();
    this.term.set('');
    this.show(term, kind);
  }

  private clear(): void {
    this.artists.set(NONE);
    this.albums.set(NONE);
    this.tracks.set(NONE);
  }

  /** every role: a composer or conductor is found too (the artist page then shows the albums of all roles) */
  private findArtists(words: string, limit: number): Observable<SearchHits<ArtistItem>> {
    return this.api
      .request<ArtistsAnswer>('', ['artists', 0, limit, `search:${words}`, 'tags:s', ARTIST_ROLE_PARAM.all])
      .pipe(map(res => hits(res?.artists_loop, res?.count, (raw, i) => this.api.mapRawArtist(raw, i))));
  }

  /** with artist, year and cover */
  private findAlbums(words: string, limit: number): Observable<SearchHits<AlbumItem>> {
    return this.api
      .request<AlbumsAnswer>('', ['albums', 0, limit, `search:${words}`, 'tags:ajly'])
      .pipe(map(res => hits(res?.albums_loop, res?.count, (raw, i) => this.api.mapRawAlbum(raw, i))));
  }

  /** with artist, album, duration and cover: ten tracks called "Intro" can be told apart */
  private findTracks(words: string, limit: number): Observable<SearchHits<TrackItem>> {
    return this.api
      .request<TitlesAnswer>('', ['titles', 0, limit, `search:${words}`, 'tags:acdeJKl'])
      .pipe(map(res => hits(res?.titles_loop, res?.count, (raw, i) => this.api.mapRawTrack(raw, i))));
  }
}

function hits<R, T>(loop: R[] | undefined, count: unknown, mapOne: (raw: R, i: number) => T): SearchHits<T> {
  const items = (loop ?? []).map(mapOne);
  return { items, count: Math.max(items.length, num(count as number | string | undefined)) };
}
